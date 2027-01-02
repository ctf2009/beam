package dev.beam

import io.opentelemetry.context.Context
import kotlinx.coroutines.*
import java.util.concurrent.Semaphore
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import tools.jackson.databind.json.JsonMapper
import java.net.URI
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

data class SearchIndexer(val id:Int,val name:String)

/** Public configuration only; credentials are never retained in the directory snapshot. */
@Component
class ProwlarrIndexerDirectory(private val http:ProwlarrHttp) {
    private data class Snapshot(val revision:Long,val expires:Long,val indexers:List<SearchIndexer>)
    @Volatile private var snapshot:Snapshot?=null
    fun list(connection:ProwlarrConnection,revision:Long):List<SearchIndexer> {
        snapshot?.takeIf { it.revision==revision && it.expires>System.currentTimeMillis() }?.let { return it.indexers }
        val response=http.get(URI.create(connection.settings.baseUrl+"/api/v1/indexer"),connection.key)
        check(response.status==200) { "Indexer directory unavailable" }
        val root=JsonMapper.builder().build().readTree(response.bytes)
        check(root.isArray && root.size()<=256) { "Invalid indexer directory" }
        val indexers=root.filter { it.path("enable").asBoolean(false) && it.path("protocol").asText()=="torrent" }.map {
            val id=it.path("id");val name=it.path("name").asText("")
            check(id.isIntegralNumber && id.canConvertToInt() && id.asInt()>0 && name.length in 1..200 && name.none(Char::isISOControl))
            SearchIndexer(id.asInt(),name)
        }
        check(indexers.size<=64 && indexers.map { it.id }.distinct().size==indexers.size)
        snapshot=Snapshot(revision,System.currentTimeMillis()+60000,indexers)
        return indexers
    }
}

/** A stalled indexer cannot discard results already delivered by another indexer. */
@Component
class IndependentIndexerSearch(private val configuration:ProwlarrConfiguration,
    private val directory:ProwlarrIndexerDirectory,private val source:ProwlarrSearchSource,
    private val cache:ContentCache,
    @Value("\${beam.discovery.indexer-budget-ms:8000}") private val budgetMs:Long=8000,
    @Value("\${beam.discovery.indexer-concurrency:4}") concurrency:Int=4):SearchSource {
    init { require(budgetMs in 100..20000);require(concurrency in 1..8) }
    // Shared across users and query variants, including directory HTTP requests.
    private val slots=Semaphore(concurrency,true)
    override fun search(query:DiscoveryQuery):DiscoveryResult {
        val connection=configuration.connection()?:return DiscoveryResult("NOT_CONFIGURED",complete=false)
        if(!connection.settings.enabled)return DiscoveryResult("DISABLED",complete=false)
        val revision=configuration.revision()
        val generation=cache.generation()
        val context=Context.current()
        val completed=ConcurrentHashMap<Int,DiscoveryResult>()
        var selected=listOf<SearchIndexer>()
        val began=System.nanoTime()
        val remaining=context.get(DiscoveryDeadline.KEY)?.let { (it-began)/1000000-250 }?:budgetMs
        if(remaining<=0)return DiscoveryResult("TIMEOUT",complete=false)
        val finished=try { runBlocking {
            withTimeoutOrNull(minOf(budgetMs,remaining)) {
                selected=runInterruptible(Dispatchers.IO) {
                    slots.acquire()
                    try { context.makeCurrent().use { directory.list(connection,revision) } }
                    finally { slots.release() }
                }
                supervisorScope {
                    selected.map { indexer -> launch {
                        val waiting=System.nanoTime()
                        try {
                            var queueMs=0.0
                            val result=runInterruptible(Dispatchers.IO) { context.makeCurrent().use {
                                searchIndexer(query,indexer,revision,generation,{ operation ->
                                    val queued=System.nanoTime()
                                    slots.acquire()
                                    queueMs+=(System.nanoTime()-queued)/1000000.0
                                    try { operation() } finally { slots.release() }
                                }) { progress ->
                                    completed[indexer.id]=progress.copy(attempts=progress.attempts.map {
                                        it.copy(indexerId=indexer.id,indexerName=indexer.name,queueMs=queueMs)
                                    })
                                }
                            } }
                            completed[indexer.id]=result.copy(attempts=result.attempts.map {
                                it.copy(indexerId=indexer.id,indexerName=indexer.name,queueMs=queueMs)
                            })
                        } catch(error:CancellationException) { throw error }
                        catch(_:Exception) {
                            val failed=failure(query,indexer,"UNAVAILABLE",waiting)
                            completed.compute(indexer.id) { _,previous -> previous?.copy(complete=false,
                                attempts=previous.attempts+failed.attempts)?:failed }
                        }
                    } }.joinAll()
                }
                true
            }?:false
        } } catch(interrupted:InterruptedException) { Thread.currentThread().interrupt();throw interrupted }
        catch(_:Exception) { return DiscoveryResult("UNAVAILABLE",complete=false) }
        if(configuration.revision()!=revision)return DiscoveryResult("CONFIGURATION_CHANGED",complete=false)
        if(selected.isEmpty())return DiscoveryResult(if(finished)"EMPTY_UNCONFIRMED" else "TIMEOUT",complete=finished)
        val results=selected.map { indexer ->
            val result=completed[indexer.id]?:return@map failure(query,indexer,"TIMEOUT",began)
            if(!finished && !result.complete && result.attempts.all { it.outcome in setOf("CANDIDATES","EMPTY_UNCONFIRMED") })
                result.copy(attempts=result.attempts+failure(query,indexer,"TIMEOUT",began).attempts)
            else result
        }
        val candidates=(0 until 100).flatMap { n->results.mapNotNull { it.candidates.getOrNull(n) } }
            .distinctBy { it.infoHash to it.rawTitle }
        val complete=finished && results.all { it.complete }
        context.get(SearchObservation.KEY)?.count("INCOMPLETE_DISCOVERY",if(complete)0 else 1)
        return DiscoveryResult(if(candidates.isNotEmpty())"CANDIDATES" else
            results.firstOrNull { !it.complete }?.status?:"EMPTY_UNCONFIRMED",
            candidates.take(100),truncated=candidates.size>100 || results.any { it.truncated },
            complete=complete,attempts=results.flatMap { it.attempts })
    }

    private fun searchIndexer(query:DiscoveryQuery,indexer:SearchIndexer,revision:Long,generation:Long,
        searchHttp:SearchHttpAdmission,
        onProgress:(DiscoveryResult)->Unit):DiscoveryResult {
        val key="beam:indexer:prowlarr:individual:${indexer.id}:"+
            URLEncoder.encode(listOf(query.type,query.imdbId,query.title,query.year,query.season,query.episode,query.absoluteEpisode).joinToString("|"),Charsets.UTF_8)
        val version="independent-v2:$revision"
        cache.get(key,DiscoveryResult::class.java,version)?.let { hit ->
            return hit.copy(attempts=hit.attempts.map { it.copy(cacheHit=true) })
        }
        val result=source.search(query,indexer.id,searchHttp,onProgress)
        if(result.complete && result.status=="CANDIDATES" && !Thread.currentThread().isInterrupted)
            cache.commit(generation,{ configuration.revision()==revision }) { cache.put(key,result,21600,version) }
        return result
    }

    private fun failure(query:DiscoveryQuery,indexer:SearchIndexer,status:String,started:Long):DiscoveryResult {
        val plan=ProwlarrGenericQueryStrategy().plan(query)
        return DiscoveryResult(status,complete=false,attempts=listOf(DiscoveryAttempt(plan.query,plan.category,
            "INDEXER_SEARCH",status,0,(System.nanoTime()-started)/1000000.0,indexerId=indexer.id,indexerName=indexer.name)))
    }
}
