package dev.beam

import dev.beam.matching.*

import jakarta.servlet.http.HttpServletRequest
import org.springframework.stereotype.Component
import org.springframework.web.bind.annotation.*
import tools.jackson.databind.json.JsonMapper
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.Semaphore

data class ProwlarrInput(val baseUrl: String, val apiKey: String? = null,
    val enabled: Boolean = false, val mode: SearchMode = SearchMode.GENERIC)
data class ProwlarrSettings(val baseUrl: String, val credentialConfigured: Boolean,
    val enabled: Boolean, val mode: SearchMode)
// Not a data class: never produce a generated toString containing the credential.
class ProwlarrConnection(val settings: ProwlarrSettings, val key: String)

@Component
class ProwlarrConfiguration(private val store: Store, private val secrets: Secrets) {
    init { store.jdbc.execute("""CREATE TABLE IF NOT EXISTS prowlarr_connection(
        id INTEGER PRIMARY KEY CHECK(id=1),base_url TEXT NOT NULL,secret TEXT NOT NULL,
        enabled INTEGER NOT NULL,mode TEXT NOT NULL)""")
        if(store.jdbc.queryForList("PRAGMA table_info(prowlarr_connection)").none { it["name"]=="revision" })
            store.jdbc.execute("ALTER TABLE prowlarr_connection ADD COLUMN revision INTEGER NOT NULL DEFAULT 1")
    }
    fun revision():Long = store.jdbc.queryForList("SELECT revision FROM prowlarr_connection WHERE id=1").firstOrNull()?.get("revision").let { (it as? Number)?.toLong()?:0 }
    fun settings(): ProwlarrSettings = connection()?.settings ?: ProwlarrSettings("",false,false,SearchMode.GENERIC)
    fun connection(): ProwlarrConnection? = store.jdbc.queryForList("SELECT * FROM prowlarr_connection WHERE id=1").firstOrNull()?.let {
        ProwlarrConnection(ProwlarrSettings(it["base_url"].toString(),true,(it["enabled"] as Number).toInt()!=0,
            SearchMode.valueOf(it["mode"].toString())),secrets.decrypt(it["secret"].toString(),"prowlarr:1"))
    }
    fun save(input: ProwlarrInput, actor: String): ProwlarrSettings {
        val uri=runCatching { URI(input.baseUrl.trim().trimEnd('/')) }.getOrNull()
            ?: reject(400,"INVALID_PROWLARR_URL")
        if(uri.scheme !in setOf("http","https") || uri.host.isNullOrBlank() || uri.userInfo!=null ||
            uri.rawQuery!=null || uri.rawFragment!=null || uri.port !in -1..65535 ||
            uri.rawPath.contains("%") || uri.path.split('/').any { it==".." || it=="." }) reject(400,"INVALID_PROWLARR_URL")
        if(input.apiKey!=null && (input.apiKey.length !in 1..4096 || input.apiKey.any { it.code !in 33..126 }))
            reject(400,"INVALID_PROWLARR_KEY")
        return store.atomic {
            val key=input.apiKey ?: connection()?.key ?: reject(400,"PROWLARR_KEY_REQUIRED")
            store.jdbc.update("""INSERT INTO prowlarr_connection(id,base_url,secret,enabled,mode) VALUES(1,?,?,?,?)
                ON CONFLICT(id) DO UPDATE SET base_url=excluded.base_url,secret=excluded.secret,enabled=excluded.enabled,mode=excluded.mode,revision=prowlarr_connection.revision+1""",
                uri.toString(),secrets.encrypt(key,"prowlarr:1"),if(input.enabled) 1 else 0,input.mode.name)
            store.audit(actor,"prowlarr","PROWLARR_UPDATED")
            settings()
        }
    }
}

fun interface ProwlarrHttp { fun get(uri: URI, key: String): MetadataHttpResponse }
@Component
class ProwlarrHttpClient(private val telemetry: BeamTelemetry?): ProwlarrHttp {
    private val client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
        .followRedirects(HttpClient.Redirect.NEVER).build()
    override fun get(uri: URI, key: String): MetadataHttpResponse {
        return telemetry?.measure(TraceStage.PROWLARR) { step ->
            send(uri,key).also { step.httpStatus(it.status);if(it.status!=200)step.outcome("UNAVAILABLE") }
        } ?: send(uri,key)
    }
    private fun send(uri: URI, key: String): MetadataHttpResponse {
        val request=HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(30)).header("Accept","application/json")
            .header("X-Api-Key",key).GET().build()
        val response=client.send(request,HttpResponse.BodyHandler { LimitedBody(4*1024*1024) })
        return MetadataHttpResponse(response.statusCode(),response.body())
    }
}

fun interface SearchHttpAdmission {
    fun execute(request: () -> MetadataHttpResponse): MetadataHttpResponse
}

@Component
class ProwlarrSearchSource(private val config: ProwlarrConfiguration, private val http: ProwlarrHttp,
    private val torrentLinks:TorrentLinkResolver?=null) {
    private val mapper=JsonMapper.builder().build()
    private val slots=Semaphore(2)
    fun search(query: DiscoveryQuery, indexerId:Int?=null,
        searchHttp:SearchHttpAdmission=SearchHttpAdmission { it() },onProgress:(DiscoveryResult)->Unit={}): DiscoveryResult {
        val variants=discoveryVariants(query)
        val results=mutableListOf<DiscoveryResult>()
        for(variant in variants) {
            results.add(observedSearch(variant,indexerId=indexerId,searchHttp=searchHttp) { partial ->
                onProgress(partial.copy(candidates=interleave(results+partial).take(100),
                    attempts=results.flatMap { it.attempts }+partial.attempts))
            })
            if(results.any { it.candidates.isNotEmpty() })onProgress(DiscoveryResult("CANDIDATES",
                interleave(results).take(100),
                complete=false,attempts=results.flatMap { it.attempts }))
        }
        // Exactly one recovery request, only when every normal variant returned an empty array.
        if(query.type=="movie" && results.all { it.status=="EMPTY_UNCONFIRMED" }) {
            val fallback=observedSearch(query,categoryFree=true,indexerId=indexerId,searchHttp=searchHttp,onProgress=onProgress)
            return fallback.copy(attempts=results.flatMap { it.attempts }+fallback.attempts)
        }
        if(results.size==1)return results.single()
        // Interleave before the combined cap so a full first response cannot exclude the variant.
        val merged=interleave(results)
        val successful=results.firstOrNull { it.status=="CANDIDATES" }
        return (successful?:results.first()).copy(
            candidates=merged.take(100),truncated=merged.size>100 || results.any { it.truncated },
            complete=results.all { it.complete && (it.status=="CANDIDATES" || it.status=="EMPTY_UNCONFIRMED") },
            attempts=results.flatMap { it.attempts })
    }
    private fun interleave(results:List<DiscoveryResult>)=(0 until 100)
        .flatMap { index -> results.mapNotNull { it.candidates.getOrNull(index) } }
        .distinctBy { it.infoHash to it.rawTitle }
    private fun observedSearch(query:DiscoveryQuery,categoryFree:Boolean=false,indexerId:Int?=null,
        searchHttp:SearchHttpAdmission,
        onProgress:(DiscoveryResult)->Unit={}):DiscoveryResult {
        val started=System.nanoTime()
        val plan=(if(config.connection()?.settings?.mode==SearchMode.STRUCTURED) ProwlarrStructuredQueryStrategy()
            else ProwlarrGenericQueryStrategy()).plan(query)
        val result=searchSingle(query,categoryFree,indexerId,searchHttp) { partial ->
            onProgress(partial.copy(complete=false,attempts=listOf(DiscoveryAttempt(plan.query,
                if(categoryFree)null else plan.category,"TORRENT_IDENTITY",partial.status,partial.candidates.size,
                (System.nanoTime()-started)/1000000.0,indexerId=indexerId))))
        }
        val attempt=DiscoveryAttempt(plan.query.take(600),if(categoryFree)null else plan.category,
            if(categoryFree)"CATEGORY_FALLBACK" else plan.reason?:plan.mode.name,result.status,result.candidates.size,
            (System.nanoTime()-started)/1000000.0,indexerId=indexerId)
        return result.copy(complete=result.complete && result.status in setOf("CANDIDATES","EMPTY_UNCONFIRMED"),attempts=listOf(attempt))
    }
    private fun searchSingle(query: DiscoveryQuery,categoryFree:Boolean,indexerId:Int?,
        searchHttp:SearchHttpAdmission,
        onProgress:(DiscoveryResult)->Unit): DiscoveryResult {
        val connection=config.connection() ?: return DiscoveryResult("NOT_CONFIGURED")
        if(!connection.settings.enabled) return DiscoveryResult("DISABLED")
        if(query.title.isBlank() || query.title.length>512 || query.title.any { it.isISOControl() })
            return DiscoveryResult("INVALID_QUERY")
        if(indexerId==null && !slots.tryAcquire()) return DiscoveryResult("BUSY")
        val plan=(if(connection.settings.mode==SearchMode.STRUCTURED) ProwlarrStructuredQueryStrategy()
            else ProwlarrGenericQueryStrategy()).plan(query)
        try {
            val encoded=URLEncoder.encode(plan.query,Charsets.UTF_8)
            val category=if(categoryFree)"" else "&categories=${plan.category}"
            val selected=indexerId?.let { "&indexerIds=$it" }?:""
            val uri=URI.create(connection.settings.baseUrl+"/api/v1/search?query=$encoded&type=${plan.type}$category$selected&limit=100")
            val response=searchHttp.execute { http.get(uri,connection.key) }
            if(response.status!=200) return DiscoveryResult(status(response.status),mode=plan.mode,reason=plan.reason)
            val root=runCatching { mapper.readTree(response.bytes) }.getOrNull()
                ?: return DiscoveryResult("INVALID_RESPONSE",mode=plan.mode)
            if(!root.isArray) return DiscoveryResult("INVALID_RESPONSE",mode=plan.mode)
            val candidates=mutableListOf<ReleaseCandidate>()
            val pending=mutableListOf<Pair<Int,String>>()
            for(row in root) {
                if(candidates.size==100) break
                val name=row.path("title")
                if(!name.isString || name.asText().isBlank() || name.asText().length>2048)
                    return DiscoveryResult("INVALID_RESPONSE",mode=plan.mode)
                val size=row.path("size").takeIf { it.isIntegralNumber && it.canConvertToLong() }?.asLong()?.takeIf { it>=0 }
                val hash=TorrentIdentity.hash(row.path("infoHash").asText(""),row.path("magnetUrl").asText(""))
                val indexer=row.path("indexerId").takeIf { it.isIntegralNumber && it.canConvertToInt() }?.asInt()
                val rawId=row.path("imdbId").asText("").removePrefix("tt")
                val imdb=rawId.takeIf { it.matches(Regex("[0-9]{1,10}")) && it.toLong()>0 }
                    ?.let { "tt"+it.toLong().toString().padStart(7,'0') }
                val published=row.path("publishDate").takeIf { it.isString }?.asText()
                    ?.takeIf { it.length<=40 }?.let { runCatching { java.time.OffsetDateTime.parse(it).toInstant().toString() }.getOrNull() }
                val evidence=if(imdb!=null || published!=null)ReleaseEvidence(imdb,published) else null
                candidates.add(ReleaseCandidate("prowlarr",indexer,name.asText(),size,hash,evidence))
                val link=row.path("downloadUrl").asText("")
                if(hash==null && torrentLinks!=null && TorrentLinkResolver.reference(connection.settings.baseUrl,indexer,link)!=null)
                    pending.add(candidates.lastIndex to link)
            }
            if(candidates.any { it.infoHash!=null })onProgress(DiscoveryResult("CANDIDATES",candidates.toList(),complete=false))
            var unresolved=pending.size>20
            torrentLinks?.resolveBatch(connection,pending.take(20).map { (position,link) ->
                TorrentIdentityRequest(position,candidates[position].indexerId,link)
            }) { position,hash ->
                val candidate=candidates[position]
                if(hash==null)unresolved=true
                else {
                    candidates[position]=candidate.copy(infoHash=hash)
                    onProgress(DiscoveryResult("CANDIDATES",candidates.toList(),complete=false))
                }
            }
            // Empty aggregate results do not prove that every selected indexer succeeded.
            return DiscoveryResult(if(candidates.isEmpty()) "EMPTY_UNCONFIRMED" else "CANDIDATES",candidates,plan.mode,plan.reason,root.size()>100,complete=!unresolved)
        } catch (_: java.net.http.HttpTimeoutException) { return DiscoveryResult("TIMEOUT",mode=plan.mode) }
        catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            if(indexerId!=null)throw interrupted
            return DiscoveryResult("UNAVAILABLE",mode=plan.mode)
        }
        catch (_: Exception) { return DiscoveryResult("UNAVAILABLE",mode=plan.mode) }
        finally { if(indexerId==null)slots.release() }
    }
    fun verify(): Map<String,String> {
        val connection=config.connection() ?: return mapOf("status" to "NOT_CONFIGURED")
        if(!slots.tryAcquire()) return mapOf("status" to "BUSY")
        try {
            val response=http.get(URI.create(connection.settings.baseUrl+"/api/v1/system/status"),connection.key)
            val result=if(response.status==200) {
                if(mapper.readTree(response.bytes).path("version").isString) "CONNECTED" else "INVALID_RESPONSE"
            } else status(response.status)
            return mapOf("status" to result)
        } catch (_: InterruptedException) { Thread.currentThread().interrupt(); return mapOf("status" to "UNAVAILABLE") }
        catch (_: Exception) { return mapOf("status" to "UNAVAILABLE") }
        finally { slots.release() }
    }
    private fun status(code: Int)=when(code) { 401,403 -> "INVALID_CREDENTIALS";429 -> "RATE_LIMITED";else -> "UNAVAILABLE" }
}

@RestController
@RequestMapping("/api/admin/prowlarr")
class ProwlarrController(private val auth: AuthController, private val config: ProwlarrConfiguration,
    private val source: ProwlarrSearchSource) {
    @GetMapping fun get(req: HttpServletRequest): ProwlarrSettings { auth.account(req,"ADMIN");return config.settings() }
    @PutMapping fun save(@RequestBody input: ProwlarrInput,req: HttpServletRequest): ProwlarrSettings =
        config.save(input,auth.account(req,"ADMIN",true).id)
    @PostMapping("/verify") fun verify(req: HttpServletRequest): Map<String,String> { auth.account(req,"ADMIN",true);return source.verify() }
}
