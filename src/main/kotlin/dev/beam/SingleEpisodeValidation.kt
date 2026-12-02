package dev.beam

import org.springframework.stereotype.Component
import java.text.Normalizer
import java.util.Locale

/** Single-episode releases only. Pack selection and abbreviated filenames are deliberately excluded. */
@Component
class SingleEpisodeValidation(private val parser:FilenameParser,private val validator:EpisodeValidator,
    private val movie:BasicMovieValidator) {
    private val marker=Regex("(?i)(?<![a-z0-9])(?:s[0-9]{1,4}[ ._-]*e[0-9]{1,4}|[0-9]{1,4}x[0-9]{1,4})(?![0-9])")
    private val extras=Regex("(?i)(?:^|[^a-z0-9])(?:samples?|extras?|featurettes?|trailers?)(?:$|[^a-z0-9])")
    private val packs=Regex("(?i)(?:^|[^a-z0-9])(?:complete|pack|collection|season[ ._-]*[0-9]+)(?:$|[^a-z0-9])")
    private fun words(value:String)=Normalizer.normalize(value,Normalizer.Form.NFKC)
        .replace(Regex("(?<=\\p{L})['’ʼ](?=\\p{L})"),"")
        .lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}]+")," ").trim()
    private fun suffix(title:TitleMetadata,target:EpisodeTarget,name:String):String? {
        if(name.length !in 1..2048 || name.any { it.isISOControl() } || '/' in name || '\\' in name)return null
        val match=marker.find(name)?:return null
        val prefix=words(name.substring(0,match.range.first))
        val expected=words(title.title)
        if(prefix!=expected && (title.startYear==null || prefix!="$expected ${title.startYear}"))return null
        if(validator.validate(target,parser.parse("$name.mkv")).status!=EpisodeMatchStatus.MATCH)return null
        val tail=name.substring(match.range.last+1)
        if(extras.containsMatchIn(tail) || packs.containsMatchIn(tail))return null
        return tail
    }
    fun release(title:TitleMetadata,target:EpisodeTarget,name:String):MediaFacts? =
        suffix(title,target,name)?.let(movie::technicalFacts)

    fun select(title:TitleMetadata,target:EpisodeTarget,candidate:ReleaseCandidate,files:List<ProviderFile>):Pair<ValidatedMedia,ProviderFile>? {
        val hash=candidate.infoHash?.takeIf { it.matches(Regex("[a-f0-9]{40}")) }?:return null
        val release=release(title,target,candidate.rawTitle)?:return null
        if(files.size !in 1..2000 || files.map { it.path }.distinct().size!=files.size)return null
        val videos=files.filter { file ->
            file.path.substringAfterLast('.').lowercase(Locale.ROOT) in setOf("mkv","mp4","m4v","webm") &&
                file.path.replace('\\','/').split('/').none { extras.containsMatchIn(it) && words(it)!=words(title.title) }
        }
        val file=videos.singleOrNull()?:return null
        if(file.size<=0 || validator.validate(target,parser.parse(file.path)).status!=EpisodeMatchStatus.MATCH)return null
        val parts=file.path.replace('\\','/').split('/')
        // A misleading episode label must not turn a pack folder into a single-episode result.
        if(parts.dropLast(1).any { packs.containsMatchIn(it) })return null
        if(parts.dropLast(1).any { marker.containsMatchIn(it) &&
                validator.validate(target,parser.parse("$it.mkv")).status!=EpisodeMatchStatus.MATCH })return null
        val facts=suffix(title,target,parts.last().substringBeforeLast('.'))?.let(movie::technicalFacts)?:return null
        if(facts.resolution!="UNKNOWN" && release.resolution!="UNKNOWN" && facts.resolution!=release.resolution ||
            facts.source!="UNKNOWN" && release.source!="UNKNOWN" && facts.source!=release.source ||
            facts.codec!=null && release.codec!=null && facts.codec!=release.codec)return null
        val merged=MediaFacts(facts.resolution.takeUnless { it=="UNKNOWN" }?:release.resolution,
            facts.source.takeUnless { it=="UNKNOWN" }?:release.source,facts.codec?:release.codec,
            sourceDetail=facts.sourceDetail?:release.sourceDetail)
        return ValidatedMedia(hash,candidate.rawTitle,file.path,file.size,merged) to file
    }
}
