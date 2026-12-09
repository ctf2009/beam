package dev.beam.matching

import dev.beam.*

import org.springframework.stereotype.Component
import java.text.Normalizer
import java.util.Locale

/** Explicit single-season packs only. Every file is independently matched to known metadata. */
@Component
class SeasonPackValidation(private val singles:SingleEpisodeValidation,private val parser:FilenameParser,
    private val validator:EpisodeValidator,private val technical:BasicMovieValidator) {
    private val seasonMarker=Regex("(?i)(?<![a-z0-9])(?:s|season[ ._-]*)([0-9]{1,4})(?![a-z0-9])")
    private val shortEpisode=Regex("(?i)^(?:s[0-9]{1,4}[ ._-]*e[0-9]{1,4}|[0-9]{1,4}x[0-9]{1,4})(?![0-9])")
    private val extras=Regex("(?i)(?:^|[^a-z0-9])(?:samples?|extras?|featurettes?|trailers?)(?:$|[^a-z0-9])")
    private fun words(s:String)=Normalizer.normalize(s,Normalizer.Form.NFKC)
        .replace(Regex("(?<=\\p{L})['\u2019\u02bc](?=\\p{L})"),"")
        .lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}]+")," ").trim()

    fun release(title:TitleMetadata,season:Int,name:String):MediaFacts? {
        if(name.length !in 1..2048 || name.any { it.isISOControl() } || '/' in name || '\\' in name)return null
        val markers=seasonMarker.findAll(name).toList()
        if(markers.size!=1)return null
        val marker=markers.single()
        if(marker.groupValues[1].toInt()!=season)return null
        val prefix=words(name.substring(0,marker.range.first))
        val expected=words(title.title)
        if(prefix!=expected && (title.startYear==null || prefix!="$expected ${title.startYear}"))return null
        val tail=name.substring(marker.range.last+1)
        // Do not reinterpret ranges, multiple seasons, episode releases or arbitrary suffixes as packs.
        val rest=words(tail).replace(Regex("^(?:(?:complete|pack|collection) +)*"),"")
        if(rest.isNotEmpty() && rest !in setOf("complete","pack","collection") &&
            !Regex("^(?:2160p|1080p|720p|480p|4k|web|webdl|webrip|bluray|blu ray|bdrip|brrip|hdtv|dvdrip|remux|x264|x265|h264|h265|hevc|av1)(?: |$)").containsMatchIn(rest))return null
        if(extras.containsMatchIn(tail) || Regex("(?i)(?:^|[^a-z0-9])(?:s[0-9]+|e[0-9]+|season|episodes?)(?:[^a-z0-9]|$)").containsMatchIn(tail))return null
        return technical.technicalFacts(tail)
    }

    fun select(expectedContent:MediaContent,torrentCandidate:ReleaseCandidate,torrentFiles:List<FileDescriptor>):List<MatchedFile> {
        val requested=expectedContent.episode?:return emptyList()
        val title=expectedContent.title
        if(singles.conflict(title,torrentCandidate)!=null)return emptyList()
        val hash=torrentCandidate.infoHash?.takeIf { it.matches(Regex("[a-f0-9]{40}")) }?:return emptyList()
        val release=release(title,requested.season,torrentCandidate.rawTitle)?:return emptyList()
        if(torrentFiles.size !in 1..2000 || torrentFiles.map { it.path }.distinct().size!=torrentFiles.size)return emptyList()
        val episodes=(listOf(requested)+expectedContent.seasonEpisodes).filter {
            it.seriesImdbId==title.imdbId && it.season==requested.season && it.episode in 1..9999 &&
                it.videoId=="${title.imdbId}:${it.season}:${it.episode}"
        }.distinctBy { it.videoId }.take(200).associateBy { it.episode }
        val matches=torrentFiles.mapNotNull { file ->
            if(file.size<=0 || file.path.substringAfterLast('.').lowercase(Locale.ROOT) !in setOf("mkv","mp4","m4v","webm"))return@mapNotNull null
            val parts=file.path.replace('\\','/').split('/')
            if(parts.any { extras.containsMatchIn(it) && words(it)!=words(title.title) })return@mapNotNull null
            val parsed=parser.parse(file.path)
            if(parsed.problem!=null)return@mapNotNull null
            val number=parsed.evidence.mapNotNull { it.episode }.distinct().singleOrNull()?:return@mapNotNull null
            val episode=episodes[number]?:return@mapNotNull null
            if(validator.validate(EpisodeTarget(episode.season,episode.episode),parsed).status!=EpisodeMatchStatus.MATCH)return@mapNotNull null
            // Any numbered parent must be this season, and any named pack parent must be this series.
            if(parts.dropLast(1).any { directory ->
                val marker=seasonMarker.find(directory)
                val parent=parser.parse("$directory.mkv")
                val hasEpisode=parent.evidence.any { it.episode!=null }
                (hasEpisode && (validator.validate(EpisodeTarget(episode.season,episode.episode),parent).status!=EpisodeMatchStatus.MATCH ||
                    singles.release(title,EpisodeTarget(episode.season,episode.episode),
                        if(shortEpisode.containsMatchIn(directory)) "${title.title}.$directory" else directory,episode.title)==null)) ||
                    (marker!=null && (marker.groupValues[1].toInt()!=requested.season ||
                        (words(directory.substring(0,marker.range.first)).isNotEmpty() && release(title,requested.season,directory)==null)))
            })return@mapNotNull null
            val basename=parts.last().substringBeforeLast('.')
            // Short S01E02/1x02 names inherit series identity from the validated pack release.
            val name=if(shortEpisode.containsMatchIn(basename)) "${title.title}.$basename" else basename
            val facts=singles.release(title,EpisodeTarget(episode.season,episode.episode),name,episode.title)?:return@mapNotNull null
            if(facts.resolution!="UNKNOWN" && release.resolution!="UNKNOWN" && facts.resolution!=release.resolution ||
                facts.source!="UNKNOWN" && release.source!="UNKNOWN" && facts.source!=release.source ||
                facts.codec!=null && release.codec!=null && facts.codec!=release.codec)return@mapNotNull null
            val merged=MediaFacts(facts.resolution.takeUnless { it=="UNKNOWN" }?:release.resolution,
                facts.source.takeUnless { it=="UNKNOWN" }?:release.source,facts.codec?:release.codec,
                sourceDetail=facts.sourceDetail?:release.sourceDetail)
            MatchedFile(expectedContent.copy(episode=episode),ValidatedMedia(hash,torrentCandidate.rawTitle,file.path,file.size,merged,torrentCandidate.evidence),file,true)
        }
        // Multiple main torrentFiles for one episode inside one torrent remain ambiguous in this first grammar.
        return matches.groupBy { it.content.episode!!.videoId }.values.mapNotNull { it.singleOrNull() }
    }
}
