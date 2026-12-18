package dev.beam

import dev.beam.matching.*

import org.springframework.stereotype.Component
import java.net.URLEncoder
import java.util.Locale

data class ContentCandidates(val status:String,val content:MediaContent? = null,
    val candidates:List<ReleaseCandidate> = emptyList(),val complete:Boolean = true)

/** Metadata and indexer orchestration are lazy: providers call this only when content caches miss. */
interface CandidateDiscovery {
    fun revision():String
    fun discover(request:VideoRequest):ContentCandidates
}

@Component
class ProwlarrCandidateDiscovery(private val metadata:MetadataResolver,private val search:DiscoveryService,
    private val configuration:ProwlarrConfiguration,private val cache:ContentCache,
    private val matchers:ContentMatchers,private val telemetry:BeamTelemetry,private val execution:DiscoveryExecution,private val anime:AnimeMappingResolver?=null):CandidateDiscovery {
    override fun revision()="discovery-v3:"+configuration.revision().toString()
    override fun discover(request:VideoRequest):ContentCandidates {
        val matcher=matchers.forRequest(request)?:return ContentCandidates("NOT_FOUND")
        val revision=revision()
        val resolved=telemetry.measure(TraceStage.METADATA) { step ->
            metadata.resolve(request).also { step.outcome(it.status.name);step.cacheHit(it.cacheHit);telemetry.cacheResult(it.cacheHit) }
        }
        val title=resolved.title?:return ContentCandidates("METADATA_UNAVAILABLE")
        val metadataContent=MediaContent(title,resolved.episode,resolved.seasonEpisodes)
        val content=if(resolved.status==ResolutionStatus.FOUND)anime?.enrich(metadataContent)?:metadataContent else metadataContent
        if(resolved.status!=ResolutionStatus.FOUND || !content.matches(request))return ContentCandidates("METADATA_UNAVAILABLE")
        val query=DiscoveryQuery(request.key.type,title.imdbId,title.title,title.startYear,resolved.episode?.season,resolved.episode?.episode)
        val absolute=content.animeMappings.singleOrNull { it.videoId==request.videoId }?.absoluteNumber
        val queries=if(query.type=="series") listOf(query,query.copy(episode=null))+
            listOfNotNull(absolute?.let { query.copy(absoluteEpisode=it) }) else listOf(query)
        val results=execution.execute(queries) { q ->
            val plan=(if(configuration.settings().mode==SearchMode.STRUCTURED) ProwlarrStructuredQueryStrategy()
                else ProwlarrGenericQueryStrategy()).plan(q)
            val encoded=URLEncoder.encode(plan.query.lowercase(Locale.ROOT),Charsets.UTF_8).replace("+","%20")
            val key="beam:indexer:prowlarr:${request.key.type}:$encoded:${plan.category}:100"
            val version="${matcher.cacheVersion}:$revision"
            telemetry.measure(TraceStage.DISCOVERY) { step ->
                val existing=cache.get(key,DiscoveryResult::class.java,version)
                step.cacheHit(existing!=null)
                telemetry.observeCache("indexer",existing!=null)
                (existing?:execution.sharedSearch("$version:$key") {
                    cache.get(key,DiscoveryResult::class.java,version) ?: search.search(q)
                }.also {
                    if(it.status=="CANDIDATES" && it.complete && it.candidates.isNotEmpty() && revision()==revision)
                        cache.put(key,it,21600,version)
                }).also {
                    io.opentelemetry.context.Context.current().get(SearchObservation.KEY)?.discovery?.addAll(
                        it.attempts.map { attempt -> attempt.copy(cacheHit=existing!=null || attempt.cacheHit) })
                    step.outcome(it.status);step.candidates(it.candidates.size);step.mode(it.mode)
                }
            }
        }
        val candidates=results.flatMap { it.candidates }.distinctBy { it.infoHash to it.rawTitle }
        val found=if(candidates.isNotEmpty()) DiscoveryResult("CANDIDATES",candidates,
            complete=results.all { it.complete && it.status in setOf("CANDIDATES","EMPTY_UNCONFIRMED") })
            else results.firstOrNull { it.status!="EMPTY_UNCONFIRMED" }?:results.first()
        if(revision()!=revision)return ContentCandidates("CONFIGURATION_CHANGED")
        return ContentCandidates(found.status,content,found.candidates,found.complete)
    }
}
