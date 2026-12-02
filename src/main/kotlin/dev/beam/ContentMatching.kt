package dev.beam

import org.springframework.stereotype.Component

data class MediaContent(val title:TitleMetadata,val episode:EpisodeMetadata? = null) {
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

/** Different matching policies for movies and single episodes, independent of provider APIs. */
interface ContentMatcher {
    val type:String
    val cacheVersion:String
    fun supports(request:VideoRequest):Boolean
    fun accepts(content:MediaContent,candidate:ReleaseCandidate):Boolean
    fun select(content:MediaContent,candidate:ReleaseCandidate,files:List<ProviderFile>):Pair<ValidatedMedia,ProviderFile>?
}
@Component
class MovieContentMatcher(private val validator:MovieValidator):ContentMatcher {
    override val type="movie"
    override val cacheVersion="movie-v4"
    override fun supports(request:VideoRequest)=request.key.type==type
    override fun accepts(content:MediaContent,candidate:ReleaseCandidate)=validator.release(content.title,candidate.rawTitle)!=null
    override fun select(content:MediaContent,candidate:ReleaseCandidate,files:List<ProviderFile>)=
        validator.select(content.title,candidate,files)
}
@Component
class SingleEpisodeContentMatcher(private val validator:SingleEpisodeValidation):ContentMatcher {
    override val type="series"
    override val cacheVersion="single-episode-v1"
    override fun supports(request:VideoRequest)=episodeTarget(request)!=null
    private fun target(content:MediaContent)=EpisodeTarget(content.episode!!.season,content.episode.episode)
    override fun accepts(content:MediaContent,candidate:ReleaseCandidate)=
        validator.release(content.title,target(content),candidate.rawTitle)!=null
    override fun select(content:MediaContent,candidate:ReleaseCandidate,files:List<ProviderFile>)=
        validator.select(content.title,target(content),candidate,files)
}
@Component
class ContentMatchers(matchers:List<ContentMatcher>) {
    private val byType=matchers.associateBy { it.type }
    init { require(byType.size==matchers.size) { "Duplicate content matcher" } }
    fun forRequest(request:VideoRequest):ContentMatcher?=byType[request.key.type]?.takeIf { it.supports(request) }
}
