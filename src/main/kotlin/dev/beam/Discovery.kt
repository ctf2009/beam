package dev.beam

import dev.beam.matching.*

import org.springframework.stereotype.Service

enum class SearchMode { GENERIC, STRUCTURED }
data class DiscoveryQuery(val type: String, val imdbId: String, val title: String,
    val year: Int?, val season: Int? = null, val episode: Int? = null, val absoluteEpisode:Int? = null)
data class SearchPlan(val type: String, val query: String, val category: Int,
    val mode: SearchMode, val reason: String? = null)
/** Upstream assertions, not proof of a match. Never inferred from the search request. */
data class ReleaseEvidence(val imdbId:String? = null,val publishedAt:String? = null)
data class ReleaseCandidate(val source: String, val indexerId: Int?, val rawTitle: String,
    val packageSizeBytes: Long?, val infoHash: String?,val evidence:ReleaseEvidence? = null)
data class DiscoveryAttempt(val query:String,val category:Int?,val strategy:String,val outcome:String,
    val candidates:Int,val durationMs:Double,val cacheHit:Boolean=false,
    val indexerId:Int?=null,val indexerName:String?=null,val queueMs:Double=0.0)

data class DiscoveryResult(val status: String, val candidates: List<ReleaseCandidate> = emptyList(),
    val mode: SearchMode? = null, val reason: String? = null, val truncated: Boolean = false,
    val complete: Boolean = true, val attempts:List<DiscoveryAttempt> = emptyList())
interface SearchSource { fun search(query: DiscoveryQuery): DiscoveryResult }
interface ProwlarrQueryStrategy { fun plan(query: DiscoveryQuery): SearchPlan }

/** Preserve the original search; only add a second spelling for word-internal apostrophes. */
fun discoveryVariants(query: DiscoveryQuery): List<DiscoveryQuery> {
    if(query.type!="movie")return listOf(query)
    val normalized=query.title.replace(Regex("(?<=\\p{L})['’ʼ](?=\\p{L})"), "")
    return if(normalized==query.title)listOf(query) else listOf(query,query.copy(title=normalized))
}

class ProwlarrGenericQueryStrategy: ProwlarrQueryStrategy {
    override fun plan(query: DiscoveryQuery): SearchPlan {
        if(query.absoluteEpisode!=null)return SearchPlan("search","${query.title} ${query.absoluteEpisode}",5000,SearchMode.GENERIC,"ABSOLUTE_EPISODE")
        val suffix = query.season?.let { " S${it.toString().padStart(2,'0')}" +
            (query.episode?.let { ep -> "E${ep.toString().padStart(2,'0')}" } ?: "") } ?: ""
        val year=if(query.type=="movie") query.year?.let { " $it" }?:"" else ""
        return SearchPlan("search",query.title+year+suffix,if(query.type=="series") 5000 else 2000,SearchMode.GENERIC)
    }
}
class ProwlarrStructuredQueryStrategy: ProwlarrQueryStrategy {
    override fun plan(query: DiscoveryQuery): SearchPlan {
        if(query.absoluteEpisode!=null)return ProwlarrGenericQueryStrategy().plan(query)
        // Prowlarr's TV formatter drops season zero. Brace-bearing titles can inject directives.
        if(query.season==0 || query.title.any { it=='{' || it=='}' })
            return ProwlarrGenericQueryStrategy().plan(query).copy(reason=if(query.season==0) "SEASON_ZERO" else "RESERVED_TITLE_SYNTAX")
        val suffix=query.season?.let { " {season:$it}"+(query.episode?.let { ep -> "{episode:$ep}" } ?: "") } ?: ""
        return SearchPlan(if(query.type=="series") "tvsearch" else "movie",query.title+suffix,
            if(query.type=="series") 5000 else 2000,SearchMode.STRUCTURED)
    }
}

@Service
class DiscoveryService(private val source: SearchSource) {
    fun search(query:DiscoveryQuery)=source.search(query)
    fun discover(request: VideoRequest, metadata: MetadataResolution): DiscoveryResult {
        if(metadata.status!=ResolutionStatus.FOUND || metadata.title==null)
            return DiscoveryResult("METADATA_UNAVAILABLE")
        val title=metadata.title
        if(request.key.type=="series" && metadata.episode==null) return DiscoveryResult("METADATA_UNAVAILABLE")
        return source.search(DiscoveryQuery(title.type,title.imdbId,title.title,title.startYear,
            metadata.episode?.season,metadata.episode?.episode))
    }
}
