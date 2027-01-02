package dev.beam

import org.springframework.stereotype.Component
import java.net.URI
import java.net.URLDecoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.MessageDigest
import java.time.Duration
import java.util.concurrent.Semaphore
import java.util.concurrent.Executors
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Future
import java.util.concurrent.ExecutionException
import io.opentelemetry.context.Context

class TorrentIdentityRequest(val candidateIndex:Int,val indexerId:Int?,val downloadUrl:String)

fun interface TorrentLinkHttp { fun get(uri:URI,key:String):MetadataHttpResponse }

@Component
class TorrentLinkHttpClient:TorrentLinkHttp {
    private val client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3))
        .followRedirects(HttpClient.Redirect.NEVER).build()
    override fun get(uri:URI,key:String):MetadataHttpResponse {
        // Two paced Prowlarr requests can consume four seconds before network overhead.
        // The discovery owner still enforces its overall deadline and interrupts this call.
        val request=HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(6))
            .header("X-Api-Key",key).GET().build()
        val response=client.send(request,HttpResponse.BodyHandler { LimitedBody(4*1024*1024) })
        return MetadataHttpResponse(response.statusCode(),response.body(),response.headers().firstValue("location").orElse(null))
    }
}

@Component
class TorrentLinkResolver(private val http:TorrentLinkHttp,private val cache:ContentCache,
    private val configuration:ProwlarrConfiguration) {
    private val slots=Semaphore(2,true)
    /** Only the owning thread publishes progress; workers never mutate candidate lists. */
    fun resolveBatch(connection:ProwlarrConnection,requests:List<TorrentIdentityRequest>,
        onResolved:(Int,String?)->Unit) {
        require(requests.size<=20)
        val context=Context.current()
        Executors.newVirtualThreadPerTaskExecutor().use { workers ->
            val completions=ExecutorCompletionService<Pair<Int,String?>>(workers)
            val pending=mutableSetOf<Future<Pair<Int,String?>>>()
            var next=0
            fun submit() {
                val request=requests[next++]
                pending.add(completions.submit {
                    context.makeCurrent().use {
                        request.candidateIndex to resolve(connection,request.indexerId,request.downloadUrl)
                    }
                })
            }
            repeat(minOf(2,requests.size)) { submit() }
            try {
                while(pending.isNotEmpty()) {
                    if(Thread.currentThread().isInterrupted)throw InterruptedException()
                    val future=completions.take()
                    pending.remove(future)
                    val result=try { future.get() } catch(error:ExecutionException) {
                        if(error.cause is InterruptedException)throw InterruptedException()
                        throw error
                    }
                    onResolved(result.first,result.second)
                    if(next<requests.size)submit()
                }
            } catch(interrupted:InterruptedException) {
                Thread.currentThread().interrupt()
                throw interrupted
            } finally { pending.forEach { it.cancel(true) } }
        }
    }
    fun resolve(connection:ProwlarrConnection,indexerId:Int?,downloadUrl:String):String? {
        val uri=reference(connection.settings.baseUrl,indexerId,downloadUrl)?:return null
        val revision=configuration.revision()
        val version="torrent-identity-v1:$revision"
        val key="beam:indexer:prowlarr:identity:"+digest("SHA-256",uri.toASCIIString().toByteArray())
        cache.get(key,String::class.java,version)?.let { return it }
        val generation=cache.generation()
        slots.acquire()
        try {
            cache.get(key,String::class.java,version)?.let { return it }
            val response=http.get(uri,connection.key)
            val hash=when(response.status) {
                301,302,303,307,308 -> TorrentIdentity.hash("",response.location?:"")
                200 -> TorrentMetainfo.hash(response.bytes)
                else -> null
            }?:return null
            if(Thread.currentThread().isInterrupted)throw InterruptedException()
            if(configuration.revision()!=revision)return null
            cache.commit(generation,{configuration.revision()==revision}) { cache.put(key,hash,21600,version) }
            return hash
        } catch(interrupted:InterruptedException) { Thread.currentThread().interrupt();throw interrupted }
        catch(_:Exception) { return null }
        finally { slots.release() }
    }

    companion object {
        /** Accept only Prowlarr's own candidate-specific download endpoint. */
        fun reference(baseUrl:String,indexerId:Int?,value:String):URI?=runCatching {
            if(indexerId==null || indexerId<=0 || value.length !in 1..16384)return null
            val base=URI(baseUrl);val uri=base.resolve(value)
            fun port(u:URI)=if(u.port!=-1)u.port else if(u.scheme=="https")443 else 80
            if(uri.scheme!=base.scheme || !uri.host.equals(base.host,true) || port(uri)!=port(base) ||
                uri.userInfo!=null || uri.fragment!=null)return null
            if(uri.rawPath!=base.rawPath.trimEnd('/')+"/$indexerId/download")return null
            val query=uri.rawQuery?.split('&')?.filterNot {
                URLDecoder.decode(it.substringBefore('='),Charsets.UTF_8).equals("apikey",true)
            }?.joinToString("&")?.takeIf { it.isNotEmpty() }?:return null
            URI.create("${base.scheme}://${base.rawAuthority}${uri.rawPath}?$query")
        }.getOrNull()
    }
}

private fun digest(algorithm:String,bytes:ByteArray)=MessageDigest.getInstance(algorithm).digest(bytes)
    .joinToString("") { "%02x".format(it.toInt() and 255) }

/** Hash the original info bytes; re-encoding would change torrent identity. */
object TorrentMetainfo {
    fun hash(bytes:ByteArray):String?=runCatching {
        if(bytes.size !in 1..4*1024*1024)return null
        val parser=Parser(bytes)
        val range=parser.info()?:return null
        val info=bytes.copyOfRange(range.first,range.last+1)
        if(!Parser(info).hasV1Pieces())return null
        digest("SHA-1",info)
    }.getOrNull()

    private class Parser(val bytes:ByteArray) {
        var pos=0
        fun peek():Char { require(pos<bytes.size);return bytes[pos].toInt().toChar() }
        fun string():ByteArray {
            val start=pos
            while(peek().isDigit())pos++
            require(pos>start && pos-start<=8 && peek()==':')
            val number=bytes.copyOfRange(start,pos).toString(Charsets.US_ASCII)
            require(number=="0" || !number.startsWith('0'))
            val length=number.toInt();pos++;require(length<=bytes.size-pos)
            return bytes.copyOfRange(pos,pos+length).also { pos+=length }
        }
        fun value(depth:Int=0) {
            require(depth<=64)
            when(peek()) {
                'd' -> { pos++;val keys=HashSet<String>();while(peek()!='e') {
                    val key=string().toString(Charsets.ISO_8859_1);require(keys.add(key));value(depth+1)
                };pos++ }
                'l' -> { pos++;while(peek()!='e')value(depth+1);pos++ }
                'i' -> { pos++;val start=pos;while(peek()!='e')pos++
                    require(bytes.copyOfRange(start,pos).toString(Charsets.US_ASCII).matches(Regex("0|-?[1-9][0-9]*")));pos++ }
                else -> string()
            }
        }
        fun info():IntRange? {
            require(peek()=='d');pos++;var found:IntRange?=null
            val keys=HashSet<String>()
            while(peek()!='e') {
                val key=string().toString(Charsets.ISO_8859_1);require(keys.add(key))
                val start=pos
                if(key=="info")require(peek()=='d')
                value()
                if(key=="info")found=start until pos
            }
            pos++;require(pos==bytes.size)
            return found
        }
        fun hasV1Pieces():Boolean {
            require(peek()=='d');pos++;var pieces=false
            while(peek()!='e') {
                val key=string().toString(Charsets.ISO_8859_1)
                if(key=="pieces") { val data=string();pieces=data.isNotEmpty() && data.size%20==0 }
                else value()
            }
            return pieces
        }
    }
}
