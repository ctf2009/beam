package dev.beam.matching

import dev.beam.*
import org.springframework.stereotype.Component
import java.text.Normalizer
import java.util.Locale

/** Absolute numbering is only accepted with a source-corroborated episode mapping. */
@Component
class AnimeFileValidation(private val technical:BasicMovieValidator) {
    private data class Label(val first:Int,val last:Int,val tail:String)
    private val paired=Regex("(?i)(?<![a-z0-9])(?:s[0-9]+[ ._-]*e[0-9]+|[0-9]{1,2}x[0-9]+)(?![0-9])")
    private val extras=Regex("(?i)(?:^|[^a-z0-9])(?:sample|trailer|extras?|featurette)(?:$|[^a-z0-9])")
    private fun words(value:String)=Normalizer.normalize(value,Normalizer.Form.NFKD)
        .replace(Regex("\\p{M}+"),"").lowercase(Locale.ROOT)
        .replace(Regex("['`’]"),"").replace(Regex("[^\\p{L}\\p{N}]+")," ").trim()
    private fun label(content:MediaContent,raw:String):Label? {
        if(raw.length !in 1..2048 || raw.any(Char::isISOControl) || '/' in raw || '\\' in raw || paired.containsMatchIn(raw))return null
        var name=raw.replace(Regex("(?i)\\.(mkv|mp4|m4v|webm)$"),"")
        name=name.replace(Regex("^\\[[^\\[\\]]{1,80}][ ._-]*"),"")
        val mapping=content.animeMappings.singleOrNull { it.videoId==content.episode?.videoId }?:return null
        val names=(listOf(content.title.title)+mapping.aliases).map(::words).distinct().filter(String::isNotEmpty)
        // The episode marker must directly follow the complete series name, not a checksum or resolution.
        val marker=Regex("(?i)(?<![a-z0-9])(?:ep(?:isode)?[ ._-]*|e)?([0-9]{1,6})(?:v[1-9][0-9]?)?(?![a-z0-9])")
        val found=marker.findAll(name).firstOrNull { words(name.substring(0,it.range.first)) in names }?:return null
        val first=found.groupValues[1].toIntOrNull()?.takeIf { it in 1..999999 }?:return null
        var tail=name.substring(found.range.last+1)
        val range=Regex("^[ ._]*-[ ._]*([0-9]{1,6})(?![0-9])").find(tail)
        val last=range?.groupValues?.get(1)?.toIntOrNull()?:first
        if(last<first || last-first>199)return null
        if(range!=null)tail=tail.substring(range.range.last+1)
        // No combined-file markers, arbitrary episode titles, or second ranges in this grammar.
        val clean=tail.trimStart(' ','.','_','-','[','(')
        if(clean.isNotEmpty() && !Regex("(?i)^(?:[0-9]{3,4}[pi]|[0-9]{3,4}x[0-9]{3,4}|[0-9]{1,2}bit|web|bluray|blu[ ._-]ray|b[dr]rip|hdtv|[xh][ ._-]?26[45]|hevc|av1|aac|flac|opus|dual|multi|batch|complete)(?![a-z0-9])").containsMatchIn(clean))return null
        if(extras.containsMatchIn(tail))return null
        val remainder=tail.replace(Regex("\\[[^\\[\\]]*]"),"")
        if(Regex("(?i)(?<![a-z0-9])(?:ep(?:isode)?[ ._-]*|e)?[0-9]{1,6}(?![a-z0-9])").containsMatchIn(remainder))return null
        return Label(first,last,tail)
    }
    private fun mapping(content:MediaContent)=content.animeMappings.singleOrNull { it.videoId==content.episode?.videoId }
    fun accepts(content:MediaContent,candidate:ReleaseCandidate):Boolean {
        val target=mapping(content)?:return false
        val release=label(content,candidate.rawTitle)?:return false
        if(target.absoluteNumber !in release.first..release.last)return false
        if(release.first!=release.last) {
            // Support only bounded packs entirely covered by this verified season, never inferred siblings.
            val numbers=content.animeMappings.map { it.absoluteNumber }.toSet()
            if(!(release.first..release.last).all { it in numbers })return false
        }
        return true
    }
    fun select(content:MediaContent,candidate:ReleaseCandidate,files:List<FileDescriptor>):List<MatchedFile> {
        if(!accepts(content,candidate) || files.size !in 1..2000)return emptyList()
        val hash=candidate.infoHash?.takeIf { it.matches(Regex("[a-f0-9]{40}")) }?:return emptyList()
        val release=label(content,candidate.rawTitle)?:return emptyList()
        val pack=release.first!=release.last
        val releaseFacts=technical.technicalFacts(release.tail)?:return emptyList()
        val episodes=(content.seasonEpisodes+listOfNotNull(content.episode)).distinctBy { it.videoId }.associateBy { it.videoId }
        val mapped=content.animeMappings.groupBy { it.absoluteNumber }
        val matched=files.mapNotNull { file ->
            if(file.size<=0 || file.path.length>4096 || file.path.any(Char::isISOControl))return@mapNotNull null
            val parts=file.path.replace('\\','/').split('/')
            if(parts.size>64 || parts.any { it.isBlank() || it=="." || it==".." || extras.containsMatchIn(it) })return@mapNotNull null
            if(parts.last().substringAfterLast('.').lowercase(Locale.ROOT) !in setOf("mkv","mp4","m4v","webm"))return@mapNotNull null
            // Named files are required, even inside a pack; bare integers inherit no identity.
            val parsed=label(content,parts.last())?:return@mapNotNull null
            if(parsed.first!=parsed.last || parsed.first !in release.first..release.last)return@mapNotNull null
            if(parts.dropLast(1).any { directory ->
                paired.containsMatchIn(directory) || (directory.any(Char::isDigit) &&
                    label(content,directory)?.let { parsed.first !in it.first..it.last } != false)
            })return@mapNotNull null
            val verified=mapped[parsed.first]?.singleOrNull()?:return@mapNotNull null
            val episode=episodes[verified.videoId]?:return@mapNotNull null
            val facts=technical.technicalFacts(parsed.tail)?:return@mapNotNull null
            if(facts.resolution!="UNKNOWN" && releaseFacts.resolution!="UNKNOWN" && facts.resolution!=releaseFacts.resolution ||
                facts.source!="UNKNOWN" && releaseFacts.source!="UNKNOWN" && facts.source!=releaseFacts.source ||
                facts.codec!=null && releaseFacts.codec!=null && facts.codec!=releaseFacts.codec)return@mapNotNull null
            val merged=MediaFacts(facts.resolution.takeUnless { it=="UNKNOWN" }?:releaseFacts.resolution,
                facts.source.takeUnless { it=="UNKNOWN" }?:releaseFacts.source,facts.codec?:releaseFacts.codec,
                sourceDetail=facts.sourceDetail?:releaseFacts.sourceDetail)
            MatchedFile(content.copy(episode=episode),ValidatedMedia(hash,candidate.rawTitle,file.path,file.size,merged,candidate.evidence),file,pack)
        }
        return matched.groupBy { it.content.episode!!.videoId }.values.mapNotNull { it.singleOrNull() }
    }
}
