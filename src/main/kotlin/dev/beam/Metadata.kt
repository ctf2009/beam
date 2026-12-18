package dev.beam

import dev.beam.matching.*

/** Stremio identity is independent of the metadata service used to resolve it. */
data class MetadataKey(val imdbId: String, val type: String)
data class VideoRequest(val key: MetadataKey, val videoId: String) {
    companion object {
        fun parse(type: String, videoId: String): VideoRequest? {
            val pattern = when (type) {
                "movie" -> Regex("tt[0-9]{7,10}")
                "series" -> Regex("tt[0-9]{7,10}:(0|[1-9][0-9]{0,5}):(0|[1-9][0-9]{0,5})")
                else -> return null
            }
            if (!pattern.matches(videoId)) return null
            return VideoRequest(MetadataKey(videoId.substringBefore(':'), type), videoId)
        }
    }
}

data class TitleMetadata(val imdbId: String, val type: String, val title: String,
    val startYear: Int?, val endYear: Int?, val source: String, val sourceId: String)
data class EpisodeMetadata(val videoId: String, val seriesImdbId: String,
    val season: Int, val episode: Int, val title: String?, val releasedAt: String?, val tvdbId:Long? = null)
/** A transient transport model. The stored parent has no episode collection. */
data class MetadataSnapshot(val title: TitleMetadata, val episodes: List<EpisodeMetadata>)
enum class MetadataFailure { NOT_FOUND, UNAVAILABLE, RATE_LIMITED, INVALID_RESPONSE, MISCONFIGURED }
sealed interface MetadataFetch {
    data class Found(val snapshot: MetadataSnapshot): MetadataFetch
    data class Failed(val reason: MetadataFailure): MetadataFetch
}
interface MetadataAdapter {
    val source: String
    fun fetch(key: MetadataKey): MetadataFetch
}
data class CachedTitle(val title: TitleMetadata, val fetchedAt: Long, val expiresAt: Long)
enum class ResolutionStatus { FOUND, EPISODE_NOT_FOUND, NOT_FOUND, UNAVAILABLE, RATE_LIMITED, INVALID_RESPONSE, MISCONFIGURED }
data class MetadataResolution(val status: ResolutionStatus, val title: TitleMetadata? = null,
    val episode: EpisodeMetadata? = null, val cacheHit: Boolean = false,
    val seasonEpisodes: List<EpisodeMetadata> = emptyList())
