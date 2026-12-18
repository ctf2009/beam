package dev.beam.matching

import dev.beam.*
import org.springframework.stereotype.Component

/** Different matching policies for movies and single episodes, independent of provider APIs. */
interface ContentMatcher {
    val type:String
    val cacheVersion:String
    fun releaseDecision(expectedContent:MediaContent,torrentCandidate:ReleaseCandidate):ReleaseDecision {
        if(torrentCandidate.infoHash?.matches(Regex("[a-f0-9]{40}"))!=true)return ReleaseDecision(MatchRejection.INVALID_INFOHASH)
        return ReleaseDecision(if(accepts(expectedContent,torrentCandidate))null else MatchRejection.RELEASE_NOT_MATCHED)
    }
    fun matchFiles(expectedContent:MediaContent,torrentCandidate:ReleaseCandidate,torrentFiles:List<FileDescriptor>):MatchReport {
        val decision=releaseDecision(expectedContent,torrentCandidate)
        if(!decision.accepted)return MatchReport(emptyList(),decision.rejection,emptyList())
        if(torrentFiles.size !in 1..2000)return MatchReport(emptyList(),null,emptyList(),MatchRejection.INVALID_FILE_COUNT)
        if(torrentFiles.map { it.path }.distinct().size!=torrentFiles.size)
            return MatchReport(emptyList(),null,emptyList(),MatchRejection.DUPLICATE_FILE_PATH)
        val matched=selectAll(expectedContent,torrentCandidate,torrentFiles)
        return MatchReport(matched,null,torrentFiles.mapIndexedNotNull { index,file ->
            if(matched.any { it.file===file })null else FileRejection(index,when {
                file.size<=0 -> MatchRejection.INVALID_FILE_SIZE
                file.path.substringAfterLast('.').lowercase(java.util.Locale.ROOT) !in setOf("mkv","mp4","m4v","webm") -> MatchRejection.NON_VIDEO
                else -> MatchRejection.FILE_NOT_SELECTED
            })
        })
    }
    fun supports(request:VideoRequest):Boolean
    fun accepts(expectedContent:MediaContent,torrentCandidate:ReleaseCandidate):Boolean
    fun select(expectedContent:MediaContent,torrentCandidate:ReleaseCandidate,torrentFiles:List<FileDescriptor>):Pair<ValidatedMedia,FileDescriptor>?
    fun selectAll(expectedContent:MediaContent,torrentCandidate:ReleaseCandidate,torrentFiles:List<FileDescriptor>):List<MatchedFile> =
        select(expectedContent,torrentCandidate,torrentFiles)?.let { listOf(MatchedFile(expectedContent,it.first,it.second)) }?:emptyList()
}
@Component
class MovieContentMatcher(private val validator:MovieValidator):ContentMatcher {
    override val type="movie"
    override val cacheVersion="movie-v4"
    override fun supports(request:VideoRequest)=request.key.type==type
    override fun accepts(expectedContent:MediaContent,torrentCandidate:ReleaseCandidate)=validator.release(expectedContent.title,torrentCandidate.rawTitle)!=null
    override fun select(expectedContent:MediaContent,torrentCandidate:ReleaseCandidate,torrentFiles:List<FileDescriptor>)=
        validator.select(expectedContent.title,torrentCandidate,torrentFiles)
}
@Component
class SingleEpisodeContentMatcher(private val validator:SingleEpisodeValidation,private val packs:SeasonPackValidation,private val anime:AnimeFileValidation=AnimeFileValidation(BasicMovieValidator())):ContentMatcher {
    override val type="series"
    override val cacheVersion="series-anime-v2"
    override fun supports(request:VideoRequest)=episodeTarget(request)!=null
    override fun releaseDecision(expectedContent:MediaContent,torrentCandidate:ReleaseCandidate):ReleaseDecision {
        val conflict=validator.conflict(expectedContent.title,torrentCandidate)
        if(conflict!=null)return ReleaseDecision(MatchRejection.valueOf(conflict.name))
        return super.releaseDecision(expectedContent,torrentCandidate)
    }
    private fun target(expectedContent:MediaContent)=EpisodeTarget(expectedContent.episode!!.season,expectedContent.episode.episode)
    override fun accepts(expectedContent:MediaContent,torrentCandidate:ReleaseCandidate)=
        validator.conflict(expectedContent.title,torrentCandidate)==null &&
            (validator.release(expectedContent.title,target(expectedContent),torrentCandidate.rawTitle,expectedContent.episode?.title)!=null ||
                packs.release(expectedContent.title,target(expectedContent).season,torrentCandidate.rawTitle)!=null || anime.accepts(expectedContent,torrentCandidate))
    override fun select(expectedContent:MediaContent,torrentCandidate:ReleaseCandidate,torrentFiles:List<FileDescriptor>)=
        validator.select(expectedContent.title,target(expectedContent),torrentCandidate,torrentFiles,expectedContent.episode?.title)
    override fun selectAll(expectedContent:MediaContent,torrentCandidate:ReleaseCandidate,torrentFiles:List<FileDescriptor>):List<MatchedFile> =
        if(packs.release(expectedContent.title,target(expectedContent).season,torrentCandidate.rawTitle)!=null) packs.select(expectedContent,torrentCandidate,torrentFiles)
        else if(anime.accepts(expectedContent,torrentCandidate))anime.select(expectedContent,torrentCandidate,torrentFiles)
        else super.selectAll(expectedContent,torrentCandidate,torrentFiles)
}
@Component
class ContentMatchers(matchers:List<ContentMatcher>) {
    private val byType=matchers.associateBy { it.type }
    init { require(byType.size==matchers.size) { "Duplicate expectedContent matcher" } }
    fun forRequest(request:VideoRequest):ContentMatcher?=byType[request.key.type]?.takeIf { it.supports(request) }
}
