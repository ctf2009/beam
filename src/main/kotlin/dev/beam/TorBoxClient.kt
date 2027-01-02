package dev.beam

import dev.beam.matching.*

import org.springframework.stereotype.Component
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.Instant
import java.security.MessageDigest
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

class TorBoxFailure(val status:String):RuntimeException(status)
class TorBoxFile(val id:Long,path:String,size:Long):FileDescriptor(path,size)
class TorBoxTorrent(val id:Long,val hash:String,val files:List<TorBoxFile>)
fun interface TorBoxAccountLookup { fun find(hash:String):TorBoxTorrent? }
interface TorBoxApi {
    fun checkConnection(secret:String):ConnectionResult
    fun cached(secret:String,hashes:List<String>):Set<String>
    fun findExisting(secret:String,hash:String):TorBoxTorrent?
    fun accountLookup(secret:String,hashes:Set<String>):TorBoxAccountLookup = TorBoxAccountLookup { findExisting(secret,it) }
    fun attachCached(secret:String,hash:String):Long
    fun inventory(secret:String,id:Long,hash:String):TorBoxTorrent
    fun links(secret:String,id:Long,fileIds:List<Long>):Map<Long,String>
}
interface TorBoxHttp { fun send(request:HttpRequest):MetadataHttpResponse }
@Component
class TorBoxHttpClient:TorBoxHttp {
    private val client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build()
    override fun send(request:HttpRequest):MetadataHttpResponse {
        val response=client.send(request,HttpResponse.BodyHandler { LimitedBody(4*1024*1024) })
        return MetadataHttpResponse(response.statusCode(),response.body(),retryAfter=response.headers().firstValue("Retry-After").orElse(null))
    }
}

/** Private account/endpoint budgeting; no credentials or token-bearing URLs are logged or persisted. */
@Component
class TorBoxRateBudget {
    internal var now:()->Long = System::currentTimeMillis
    private class Window(var start:Long,var count:Int=0,var blockedUntil:Long=0)
    private val windows=mutableMapOf<String,Window>()
    private fun key(secret:String,operation:String)=MessageDigest.getInstance("SHA-256")
        .digest(secret.toByteArray()).joinToString("") { "%02x".format(it) }+":"+operation
    @Synchronized fun acquire(secret:String,operation:String) {
        val now=now()
        windows.entries.removeIf { now-it.value.start>600000 && it.value.blockedUntil<now }
        val k=key(secret,operation)
        if(k !in windows && windows.size>=512)throw TorBoxFailure("BUSY")
        val window=windows.getOrPut(k) { Window(now) }
        if(now<window.blockedUntil){observe("TORBOX_LOCAL_THROTTLED");throw TorBoxFailure("RATE_LIMITED")}
        if(now-window.start>=60000){window.start=now;window.count=0}
        if(++window.count>240){observe("TORBOX_LOCAL_THROTTLED");throw TorBoxFailure("RATE_LIMITED")}
    }
    @Synchronized fun throttle(secret:String,operation:String,retryAfter:String?=null) {
        val seconds=retryAfter?.trim()?.takeIf { it.matches(Regex("[0-9]+")) }?.let { it.toLongOrNull() ?: Long.MAX_VALUE } ?: 60L
        val now=now()
        val millis=if(seconds>Long.MAX_VALUE/1000)Long.MAX_VALUE else seconds*1000
        val until=if(millis>Long.MAX_VALUE-now)Long.MAX_VALUE else now+millis
        windows[key(secret,operation)]?.let { it.blockedUntil=maxOf(it.blockedUntil,until) }
        observe("TORBOX_UPSTREAM_THROTTLED")
    }
    private fun observe(name:String) { io.opentelemetry.context.Context.current().get(SearchObservation.KEY)?.count(name,1) }
}

@Component
class TorBoxClient(private val http:TorBoxHttp,private val budget:TorBoxRateBudget,private val operations:TorBoxOperations):TorBoxApi {
    private val json=JsonMapper.builder().build()
    private val hashPattern=Regex("[a-f0-9]{40}")
    private fun hash(value:String)=value.lowercase(java.util.Locale.ROOT).also { if(!hashPattern.matches(it))invalid() }
    private fun invalid():Nothing=throw TorBoxFailure("INVALID_RESPONSE")
    private fun nonnegative(node:JsonNode):Long {
        if(!node.isIntegralNumber || !node.canConvertToLong() || node.asLong()<0)invalid()
        return node.asLong()
    }
    private fun text(node:JsonNode):String=if(node.isString)node.asText() else invalid()
    private fun request(secret:String,path:String,body:String?=null,contentType:String="application/json",query:String="",token:Boolean=false):JsonNode = operations.http(secret) {
        budget.acquire(secret,path)
        val parameters=listOfNotNull(query.takeIf { it.isNotEmpty() },if(token)"token="+URLEncoder.encode(secret,Charsets.UTF_8) else null).joinToString("&")
        val uri=URI("https://api.torbox.app/v1/api/$path"+(if(parameters.isEmpty()) "" else "?$parameters"))
        val builder=HttpRequest.newBuilder(uri).timeout(ProviderDeadline.httpTimeout()).header("Accept","application/json")
        if(!token)builder.header("Authorization","Bearer $secret")
        if(body==null)builder.GET() else builder.header("Content-Type",contentType).POST(HttpRequest.BodyPublishers.ofString(body))
        io.opentelemetry.context.Context.current().get(SearchObservation.KEY)?.count("TORBOX_HTTP_CALLS",1)
        val response=try { http.send(builder.build()) }
        catch(e:InterruptedException){Thread.currentThread().interrupt();throw TorBoxFailure("TIMEOUT")}
        catch(_:java.net.http.HttpTimeoutException){throw TorBoxFailure("TIMEOUT")}
        catch(_:Exception){throw TorBoxFailure("UNAVAILABLE")}
        if(response.status==429){budget.throttle(secret,path,response.retryAfter);throw TorBoxFailure("RATE_LIMITED")}
        if(response.status!=200)throw TorBoxFailure(when(response.status){401->"INVALID_CREDENTIALS";403->"MISCONFIGURED";404->"NOT_FOUND";409->"CONFLICT";else->"UNAVAILABLE"})
        if(response.bytes.size>4*1024*1024)invalid()
        val root=try { json.readTree(response.bytes) } catch(_:Exception){invalid()}
        if(!root.path("success").isBoolean || !root.path("success").asBoolean())invalid()
        root.path("data")
    }
    override fun checkConnection(secret:String):ConnectionResult=try {
        val data=request(secret,"user/me")
        nonnegative(data.path("id"))
        val expiry=runCatching { Instant.parse(data.path("premium_expires_at").asText()) }.getOrNull()
        ConnectionResult("CONNECTED",data.path("plan").asInt()>0 && expiry!=null && expiry.isAfter(Instant.now()))
    }catch(e:TorBoxFailure){ConnectionResult(e.status)}

    override fun cached(secret:String,hashes:List<String>):Set<String> {
        require(hashes.size in 1..100 && hashes.all { hashPattern.matches(it) })
        val data=request(secret,"torrents/checkcached",json.writeValueAsString(mapOf("hashes" to hashes)),query="format=list&list_files=false")
        if(!data.isArray || data.size()>100)invalid()
        return data.toList().map { hash(text(it.path("hash"))).also { h -> if(h !in hashes)invalid() } }.toSet()
    }
    override fun findExisting(secret:String,hash:String)=accountLookup(secret,setOf(hash)).find(hash)

    /** Request-owned cursor: no credential, account list or absence result enters a shared cache. */
    override fun accountLookup(secret:String,hashes:Set<String>):TorBoxAccountLookup {
        require(hashes.size<=20 && hashes.all { hashPattern.matches(it) })
        return object:TorBoxAccountLookup {
            private val lock=java.util.concurrent.locks.ReentrantLock(true)
            private val matches=java.util.concurrent.ConcurrentHashMap<String,Result<TorBoxTorrent>>()
            private val seenIds=mutableSetOf<Long>()
            private var page=0
            private var complete=false
            private var failure:String?=null
            override fun find(hash:String):TorBoxTorrent? {
                require(hash in hashes)
                while(true) {
                    ProviderDeadline.remainingNanos()
                    // A validated match must not wait behind another candidate's slow page.
                    matches[hash]?.let { return it.getOrThrow() }
                    try { lock.lockInterruptibly() }
                    catch(_:InterruptedException){Thread.currentThread().interrupt();throw TorBoxFailure("TIMEOUT")}
                    try {
                        ProviderDeadline.remainingNanos()
                        matches[hash]?.let { return it.getOrThrow() }
                        failure?.let { throw TorBoxFailure(it) }
                        if(complete)return null
                        try { readPage() }
                        catch(error:TorBoxFailure){failure=error.status}
                    } finally { lock.unlock() }
                    // Yield the fair cursor lock after every page; waiters can consume matches.
                }
            }

            private fun readPage() {
                // Never infer absence from a truncated or failed traversal.
                if(page>=50)throw TorBoxFailure("UNAVAILABLE")
                val data=request(secret,"torrents/mylist",query="offset=${page*200}&limit=200&bypass_cache=true")
                if(!data.isArray || data.size()>200)invalid()
                io.opentelemetry.context.Context.current().get(SearchObservation.KEY)?.count("TORBOX_ACCOUNT_PAGES",1)
                for(row in data) {
                    if(!row.isObject)invalid()
                    val id=nonnegative(row.path("id"))
                    if(!seenIds.add(id))throw TorBoxFailure("UNAVAILABLE")
                    val rowHash=row.path("hash").asText().lowercase(java.util.Locale.ROOT)
                    if(rowHash in hashes && !matches.containsKey(rowHash))matches[rowHash]=try {
                        Result.success(parseInventory(row,id,rowHash))
                    } catch(error:TorBoxFailure) { Result.failure(error) }
                }
                page++
                complete=data.size()<200
            }
        }
    }
    override fun attachCached(secret:String,hash:String):Long {
        require(hashPattern.matches(hash))
        val boundary="beam-torbox-"+java.util.UUID.randomUUID()
        val fields=linkedMapOf("magnet" to "magnet:?xt=urn:btih:$hash","add_only_if_cached" to "true","allow_zip" to "false","seed" to "3")
        val body=fields.entries.joinToString("") { (k,v)->"--$boundary\r\nContent-Disposition: form-data; name=\"$k\"\r\n\r\n$v\r\n" }+"--$boundary--\r\n"
        val data=request(secret,"torrents/createtorrent",body,"multipart/form-data; boundary=$boundary")
        if(data.has("queued_id") || !data.path("hash").asText().equals(hash,true))invalid()
        return nonnegative(data.path("torrent_id"))
    }
    override fun inventory(secret:String,id:Long,hash:String):TorBoxTorrent {
        require(id>=0)
        val data=request(secret,"torrents/mylist",query="id=$id&bypass_cache=true")
        return parseInventory(data,id,hash)
    }
    private fun parseInventory(data:JsonNode,id:Long,hash:String):TorBoxTorrent {
        if(!data.isObject || nonnegative(data.path("id"))!=id || !data.path("hash").asText().equals(hash,true))invalid()
        if(!data.path("download_present").isBoolean || !data.path("download_present").asBoolean() || !data.path("download_finished").isBoolean || !data.path("download_finished").asBoolean() || !data.path("cached").isBoolean || !data.path("cached").asBoolean() || data.path("airlocked").asBoolean())throw TorBoxFailure("UNAVAILABLE")
        val rows=data.path("files")
        if(!rows.isArray || rows.size() !in 1..2000)invalid()
        val files=rows.filter { !it.path("zipped").asBoolean() && !it.path("infected").asBoolean() }.map {
            val path=text(it.path("name"));if(path.length !in 1..4096)invalid()
            TorBoxFile(nonnegative(it.path("id")),path,nonnegative(it.path("size")))
        }
        if(files.map { it.id }.distinct().size!=files.size)invalid()
        return TorBoxTorrent(id,hash,files)
    }
    override fun links(secret:String,id:Long,fileIds:List<Long>):Map<Long,String> {
        require(id>=0 && fileIds.size in 1..100 && fileIds.all { it>=0 } && fileIds.distinct().size==fileIds.size)
        val data=request(secret,"torrents/requestdl/batch",json.writeValueAsString(mapOf("file_ids" to fileIds)),query="torrent_id=$id",token=true)
        if(!data.isArray || data.size()>fileIds.size)invalid()
        val result=mutableMapOf<Long,String>();val seen=mutableSetOf<Long>()
        for(row in data) {
            val fileId=nonnegative(row.path("file_id"))
            if(fileId !in fileIds || !seen.add(fileId))invalid()
            if(!row.path("success").isBoolean)invalid()
            if(!row.path("success").asBoolean())continue
            val link=text(row.path("url"));val uri=runCatching { URI(link) }.getOrNull()
            if(link.length>16384 || uri?.scheme!="https" || uri.host.isNullOrBlank() || uri.userInfo!=null || uri.host.equals("api.torbox.app",true))invalid()
            result[fileId]=link
        }
        return result
    }
}
