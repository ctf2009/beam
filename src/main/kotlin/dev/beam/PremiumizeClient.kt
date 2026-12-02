package dev.beam
import org.springframework.stereotype.Component
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import tools.jackson.databind.json.JsonMapper

data class ConnectionResult(val status:String,val premiumActive:Boolean=false)
/** Premiumize-specific internal transport contract; not Beam's provider interface. */
interface PremiumizeApi {
    fun checkConnection(secret:String):ConnectionResult
    fun cached(secret:String,hashes:List<String>):CacheAvailability
    fun files(secret:String,hash:String):ProviderFiles
}

data class CacheAvailability(val status:String,val hashes:Set<String> = emptySet())
// Deliberately no generated toString: provider links are private bearer-like values.
class ProviderFile(val path:String,val size:Long,val link:String)
class ProviderFiles(val status:String,val files:List<ProviderFile> = emptyList())
@Component
class PremiumizeClient:PremiumizeApi {
    private val client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build()
    private val mapper=JsonMapper.builder().build()
    private fun post(secret:String,path:String,form:String):MetadataHttpResponse {
        val request=HttpRequest.newBuilder(URI.create("https://www.premiumize.me/api/"+path))
            .timeout(Duration.ofSeconds(10)).header("Authorization","Bearer "+secret)
            .header("Content-Type","application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString(form)).build()
        val response=client.send(request,HttpResponse.BodyHandler { LimitedBody(4*1024*1024) })
        return MetadataHttpResponse(response.statusCode(),response.body())
    }
    private fun encoded(value:String)=java.net.URLEncoder.encode(value,Charsets.UTF_8)
    override fun cached(secret:String,hashes:List<String>):CacheAvailability {
        if(hashes.isEmpty())return CacheAvailability("OK")
        if(hashes.size>100 || hashes.any { !it.matches(Regex("[a-f0-9]{40}")) })return CacheAvailability("INVALID_QUERY")
        return try { parseCached(post(secret,"cache/check",hashes.joinToString("&") { "items[]="+encoded("magnet:?xt=urn:btih:$it") }),hashes) }
        catch(_:InterruptedException){Thread.currentThread().interrupt();CacheAvailability("UNAVAILABLE")}
        catch(_:Exception){CacheAvailability("UNAVAILABLE")}
    }
    internal fun parseCached(response:MetadataHttpResponse,hashes:List<String>):CacheAvailability {
        if(response.status!=200)return CacheAvailability("UNAVAILABLE")
        return runCatching {
            val root=mapper.readTree(response.bytes)
            val values=root.path("response")
            if(root.path("status").asText()!="success" || !values.isArray || values.size()!=hashes.size || values.any { !it.isBoolean })
                CacheAvailability("INVALID_RESPONSE")
            else CacheAvailability("OK",hashes.filterIndexed { i,_ -> values[i].asBoolean() }.toSet())
        }.getOrElse { CacheAvailability("INVALID_RESPONSE") }
    }
    override fun files(secret:String,hash:String):ProviderFiles {
        if(!hash.matches(Regex("[a-f0-9]{40}")))return ProviderFiles("INVALID_QUERY")
        return try { parseFiles(post(secret,"transfer/directdl","src="+encoded("magnet:?xt=urn:btih:$hash"))) }
        catch(_:InterruptedException){Thread.currentThread().interrupt();ProviderFiles("UNAVAILABLE")}
        catch(_:Exception){ProviderFiles("UNAVAILABLE")}
    }
    internal fun parseFiles(response:MetadataHttpResponse):ProviderFiles {
        if(response.status!=200)return ProviderFiles("UNAVAILABLE")
        return runCatching {
            val root=mapper.readTree(response.bytes)
            val rows=root.path("content")
            if(root.path("status").asText()!="success" || !rows.isArray || rows.size() !in 1..2000) return@runCatching ProviderFiles("INVALID_RESPONSE")
            val files=rows.toList().map { row ->
                val path=row.path("path").takeIf { it.isString }?.asText() ?: return@runCatching ProviderFiles("INVALID_RESPONSE")
                val size=row.path("size").let { if(it.isIntegralNumber && it.canConvertToLong()) it.asLong() else if(it.isString) it.asText().toLongOrNull() else null }
                    ?: return@runCatching ProviderFiles("INVALID_RESPONSE")
                val link=row.path("link").takeIf { it.isString }?.asText() ?: return@runCatching ProviderFiles("INVALID_RESPONSE")
                val uri=runCatching { URI(link) }.getOrNull()
                if(path.length !in 1..4096 || size<0 || link.length>16384 || uri?.scheme!="https" || uri.host.isNullOrBlank() || uri.userInfo!=null)
                    return@runCatching ProviderFiles("INVALID_RESPONSE")
                ProviderFile(path,size,link)
            }
            ProviderFiles("OK",files)
        }.getOrElse { ProviderFiles("INVALID_RESPONSE") }
    }
    override fun checkConnection(secret:String):ConnectionResult{
        return try{
            val request=HttpRequest.newBuilder(URI.create("https://www.premiumize.me/api/account/info"))
                .timeout(Duration.ofSeconds(10)).header("Authorization","Bearer "+secret).GET().build()
            val response=client.send(request,HttpResponse.BodyHandlers.ofInputStream())
            val bytes=response.body().use{it.readNBytes(65537)}
            parseAccountResponse(response.statusCode(),bytes)
        }catch(_:Exception){ConnectionResult("UNAVAILABLE")}
    }
    internal fun parseAccountResponse(status:Int,bytes:ByteArray):ConnectionResult {
        if(bytes.size>65536 || status!=200)return ConnectionResult("UNAVAILABLE")
        return try {
            val body=mapper.readTree(bytes)
            if(body.path("status").asText()!="success"){
                val code=body.path("code").asText()
                ConnectionResult(if(code in setOf("authentication_failed","permission_denied"))"INVALID_CREDENTIALS" else "UNAVAILABLE")
            }else ConnectionResult("CONNECTED",body.path("premium_until").asLong(0)>System.currentTimeMillis()/1000)
        }catch(_:Exception){ConnectionResult("UNAVAILABLE")}
    }
}
