package dev.beam.matching

import dev.beam.*

import org.springframework.stereotype.Component
import java.text.Normalizer
import java.util.Locale

data class MediaFacts(val resolution: String = "UNKNOWN", val source: String = "UNKNOWN",
    val codec: String? = null, val releaseGroup: String? = null, val sourceDetail: String? = null)
data class ValidatedMedia(val infoHash: String, val releaseTitle: String, val path: String,
    val size: Long, val facts: MediaFacts,val evidence:ReleaseEvidence? = null)
interface MovieValidator {
    fun release(title: TitleMetadata, name: String): MediaFacts?
    fun select(title: TitleMetadata, candidate: ReleaseCandidate, files: List<FileDescriptor>): Pair<ValidatedMedia,FileDescriptor>?
}

/** Deliberately conservative first adapter: exact normalized title and year, no fuzzy guesses. */
@Component
class BasicMovieValidator: MovieValidator {
    private val extras = Regex("(?i)(?:^|[^a-z0-9])(?:samples?|extras?|featurettes?|trailers?)(?:$|[^a-z0-9])")
    private val episode = Regex("(?i)(?:^|[^a-z0-9])(?:s\\d{1,4}(?:e\\d{1,4})?|\\d{1,4}x\\d{1,4})(?:$|[^a-z0-9])")
    private fun words(value: String) = Normalizer.normalize(value,Normalizer.Form.NFKC)
        .replace(Regex("(?<=\\p{L})['’ʼ](?=\\p{L})"), "")
        .lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}]+")," ").trim()
    private fun suffix(title: TitleMetadata, name: String, requireYear: Boolean): String? {
        val expected = words(title.title)
        val normalized = words(name)
        if(expected.isEmpty() || (normalized != expected && !normalized.startsWith("$expected "))) return null
        var rest = normalized.removePrefix(expected).trim()
        val year = Regex("^(?:18|19|20|21)[0-9]{2}(?: |$)").find(rest)?.value?.trim()
        if(year != null) {
            if(title.startYear == null || year.toInt() != title.startYear) return null
            rest = rest.removePrefix(year).trim()
        } else if(requireYear) return null
        // A sequel or a different title sharing a prefix cannot masquerade as a technical suffix.
        if(rest.isNotEmpty() && !Regex("^(?:2160p|1080p|720p|480p|4k|bluray|blu ray|brrip|bdrip|web|webrip|webdl|hdtv|pdtv|tvrip|telerip|dvdrip|dvd|cam|hdcam|telesync|hdts|ts|telecine|hdtc|tc|screener|dvdscr|scr|workprint|wp|x264|h264|x265|h265|hevc|av1|remux|proper|repack|extended|unrated|directors|theatrical|multi|dual)(?: |$)").containsMatchIn(rest)) return null
        return rest.takeUnless { extras.containsMatchIn(it) || episode.containsMatchIn(it) }
    }
    fun technicalFacts(name: String): MediaFacts? = facts(words(name))
    private fun facts(suffix: String): MediaFacts? {
        fun matches(pattern: String) = Regex("(?:^| )(?:$pattern)(?: |$)").containsMatchIn(suffix)
        val resolutions = listOf("2160p" to "2160p|4k|3840x2160","1080p" to "1080p|1920x1080",
            "720p" to "720p|1280x720","480p" to "480p|848x480|854x480|640x480")
            .filter { matches(it.second) }.map { it.first }
        val sources = listOf("CAM" to "cam|hdcam","TELESYNC" to "telesync|hdts|ts","TELECINE" to "telecine|hdtc|tc",
            "SCREENER" to "screener|dvdscr|scr","WORKPRINT" to "workprint|wp","TV" to "hdtv|pdtv|tvrip|telerip",
            "WEB" to "web|web dl|webdl|webrip","DISC" to "bluray|blu ray|brrip|bdrip|dvdrip|dvd").filter { matches(it.second) }.map { it.first }
        val codecs = listOf("H.264" to "x264|h264|h 264|avc","H.265" to "x265|h265|h 265|hevc","AV1" to "av1").filter { matches(it.second) }.map { it.first }
        if(resolutions.size>1 || sources.size>1 || codecs.size>1) return null
        val detail=listOf("BluRay" to "bluray|blu ray","BDRip" to "bdrip|brrip","WEB-DL" to "web dl|webdl",
            "WEBRip" to "webrip","HDTV" to "hdtv","TVRip" to "tvrip|telerip|pdtv","DVDRip" to "dvdrip").firstOrNull { matches(it.second) }?.first
        return MediaFacts(resolutions.firstOrNull()?:"UNKNOWN",sources.firstOrNull()?:"UNKNOWN",codecs.firstOrNull(),sourceDetail=detail)
    }
    override fun release(title: TitleMetadata, name: String): MediaFacts? {
        if(name.length !in 1..2048 || name.any { it.isISOControl() }) return null
        val parsed=suffix(title,name,true)?.let(::facts)?:return null
        val group=Regex("-([A-Za-z0-9]{2,30})$").find(name)?.groupValues?.get(1)
            ?.takeUnless { it.uppercase() in setOf("DL","RIP","WEB","DTS","AAC","AV1","X264","X265") }
        return parsed.copy(releaseGroup=group)
    }
    override fun select(title: TitleMetadata, candidate: ReleaseCandidate, files: List<FileDescriptor>): Pair<ValidatedMedia,FileDescriptor>? {
        val hash = candidate.infoHash?.takeIf { it.matches(Regex("[a-f0-9]{40}")) } ?: return null
        val release = release(title,candidate.rawTitle) ?: return null
        if(files.size !in 1..2000 || files.map { it.path }.distinct().size != files.size) return null
        val matches = files.mapNotNull { file ->
            val parts = file.path.replace('\\','/').split('/')
            if(file.size<=0 || file.path.length>4096 || parts.size>64 || parts.any { it.isBlank() || it=="." || it==".." } || file.path.any { it.isISOControl() }) return@mapNotNull null
            if(parts.dropLast(1).any { extras.containsMatchIn(it) && words(it)!=words(title.title) }) return@mapNotNull null
            val name=parts.last()
            if(name.substringAfterLast('.').lowercase(Locale.ROOT) !in setOf("mkv","mp4","m4v","webm")) return@mapNotNull null
            val parsed=suffix(title,name.substringBeforeLast('.'),false)?.let(::facts) ?: return@mapNotNull null
            if(parsed.resolution!="UNKNOWN" && release.resolution!="UNKNOWN" && parsed.resolution!=release.resolution ||
                parsed.source!="UNKNOWN" && release.source!="UNKNOWN" && parsed.source!=release.source ||
                parsed.codec!=null && release.codec!=null && parsed.codec!=release.codec) return@mapNotNull null
            val merged=MediaFacts(parsed.resolution.takeUnless { it=="UNKNOWN" }?:release.resolution,
                parsed.source.takeUnless { it=="UNKNOWN" }?:release.source,parsed.codec?:release.codec,release.releaseGroup,parsed.sourceDetail?:release.sourceDetail)
            ValidatedMedia(hash,candidate.rawTitle,file.path,file.size,merged) to file
        }
        if(matches.isNotEmpty())return matches.singleOrNull()
        return abbreviatedFile(title,candidate,files,hash,release)
    }

    private fun abbreviatedFile(title:TitleMetadata,candidate:ReleaseCandidate,files:List<FileDescriptor>,
        hash:String,release:MediaFacts):Pair<ValidatedMedia,FileDescriptor>? {
        // Count videos before identity/size checks: a second unknown video is still ambiguous.
        val videos=files.filter { file ->
            val parts=file.path.replace('\\','/').split('/')
            parts.last().substringAfterLast('.').lowercase(Locale.ROOT) in setOf("mkv","mp4","m4v","webm") &&
                parts.none { extras.containsMatchIn(it) && words(it)!=words(title.title) }
        }
        val file=videos.singleOrNull()?:return null
        val parts=file.path.replace('\\','/').split('/')
        if(file.size<=0 || file.path.length>4096 || parts.size !in 2..64 ||
            parts.any { it.isBlank() || it=="." || it==".." } || file.path.any { it.isISOControl() })return null
        // Require the immediate containing folder, not a remote ancestor, to establish identity.
        val folder=release(title,parts[parts.lastIndex-1])?:return null
        fun conflict(a:MediaFacts,b:MediaFacts)=
            a.resolution!="UNKNOWN" && b.resolution!="UNKNOWN" && a.resolution!=b.resolution ||
            a.source!="UNKNOWN" && b.source!="UNKNOWN" && a.source!=b.source ||
            a.codec!=null && b.codec!=null && a.codec!=b.codec
        if(conflict(folder,release))return null
        val basename=words(parts.last().substringBeforeLast('.'))
        if(episode.containsMatchIn(basename))return null
        val initials=words(title.title).split(' ').joinToString("") { it.take(1) }
        val group=release.releaseGroup?.lowercase(Locale.ROOT)
        val tokens=basename.split(' ')
        // Unknown words are not presumed to be abbreviations of this movie.
        val technical=setOf("2160","1080","720","480","2160p","1080p","720p","480p","4k",
            "x264","h264","x265","h265","hevc","av1","bluray","brrip","bdrip","web","webdl","webrip")
        if(initials.length<2 || initials !in tokens || tokens.any { token ->
                token!=initials && token !in technical &&
                    !(group!=null && token.length>=3 && group.startsWith(token))
            })return null
        val parsed=facts(tokens.filter { it!=initials && it in technical }.joinToString(" ") {
            if(it in setOf("2160","1080","720","480")) it+"p" else it
        })?:return null
        if(conflict(parsed,release) || conflict(parsed,folder))return null
        val merged=MediaFacts(parsed.resolution.takeUnless { it=="UNKNOWN" }
            ?:folder.resolution.takeUnless { it=="UNKNOWN" }?:release.resolution,
            parsed.source.takeUnless { it=="UNKNOWN" }?:folder.source.takeUnless { it=="UNKNOWN" }?:release.source,
            parsed.codec?:folder.codec?:release.codec,release.releaseGroup,
            parsed.sourceDetail?:folder.sourceDetail?:release.sourceDetail)
        return ValidatedMedia(hash,candidate.rawTitle,file.path,file.size,merged) to file
    }
}
