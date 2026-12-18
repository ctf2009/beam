package dev.beam.matching

import dev.beam.*


data class MediaContent(val title:TitleMetadata,val episode:EpisodeMetadata? = null,
    val seasonEpisodes:List<EpisodeMetadata> = emptyList(),
    val animeMappings:List<VerifiedAnimeEpisode> = emptyList()) {
    fun matches(request:VideoRequest):Boolean {
        if(title.imdbId!=request.key.imdbId || title.type!=request.key.type)return false
        if(request.key.type=="movie")return episode==null
        val target=episodeTarget(request)?:return false
        return episode?.videoId==request.videoId && episode.seriesImdbId==title.imdbId &&
            episode.season==target.season && episode.episode==target.episode
    }
}
internal fun episodeTarget(request:VideoRequest):EpisodeTarget? {
    if(request.key.type!="series")return null
    val parts=request.videoId.split(':')
    val season=parts.getOrNull(1)?.toIntOrNull()?:return null
    val episode=parts.getOrNull(2)?.toIntOrNull()?:return null
    return if(season in 0..9999 && episode in 1..9999)EpisodeTarget(season,episode) else null
}

enum class MatchRejection { INVALID_INFOHASH, DIFFERENT_IMDB_ID, PREDATES_SERIES, RELEASE_NOT_MATCHED, FILE_NOT_SELECTED, INVALID_FILE_COUNT, DUPLICATE_FILE_PATH, INVALID_FILE_SIZE, NON_VIDEO }
data class ReleaseDecision(val rejection:MatchRejection?=null) { val accepted:Boolean get()=rejection==null }
data class FileRejection(val fileIndex:Int,val reason:MatchRejection)
class MatchReport(val matchedFiles:List<MatchedFile>,val releaseRejection:MatchRejection?,val rejectedFiles:List<FileRejection>,val inventoryRejection:MatchRejection?=null)

class MatchedFile(val content:MediaContent,val media:ValidatedMedia,val file:FileDescriptor,val packDerived:Boolean=false)

