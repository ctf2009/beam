package dev.beam

import dev.beam.matching.*

import org.springframework.stereotype.Component
import java.util.Locale

/** Beam's user preferences and display contract, independent of how files were resolved. */
@Component
class StreamPresentation(private val telemetry:BeamTelemetry) {
    private fun known(value:String?):String?=value?.takeIf { it.isNotBlank() && !it.equals("UNKNOWN",ignoreCase=true) }

    fun present(content:MediaContent,preferences:StreamPreferences,files:List<Pair<ValidatedMedia,ProviderFile>>):List<PlayableStream> {
        return format(content,select(content.title.type,preferences,files))
    }
    fun <T:FileDescriptor> select(type:String,preferences:StreamPreferences,files:List<Pair<ValidatedMedia,T>>,observe:Boolean=true):List<Pair<ValidatedMedia,T>> {
        val filtered=files.filter { (file,_) ->
            (preferences.maxFileSizeBytes==null || file.size<=preferences.maxFileSizeBytes) &&
                file.facts.source !in preferences.excludedSources && file.facts.resolution !in preferences.excludedResolutions
        }
        if(observe)telemetry.contentCount(type,MovieCount.PREFERENCE_FILTERED,files.size-filtered.size)
        val selected=filtered.sortedWith(compareBy<Pair<ValidatedMedia,T>> {
            listOf("2160p","1080p","720p","480p","UNKNOWN").indexOf(it.first.facts.resolution)
        }.thenBy { it.first.size }.thenBy { it.first.infoHash })
            .distinctBy { (file,_) -> listOf(file.path.replace('\\','/').substringAfterLast('/').lowercase(Locale.ROOT)
                .replace(Regex("[^\\p{L}\\p{N}]+")," ").trim(),file.size,file.facts.resolution,file.facts.codec) }
            .groupBy { it.first.facts.resolution }.values.flatMap { it.take(preferences.maxStreamsPerResolution) }

        if(observe)telemetry.contentCount(type,MovieCount.DUPLICATE_OR_CAPPED,filtered.size-selected.size)
        return selected
    }
    fun format(content:MediaContent,files:List<Pair<ValidatedMedia,ProviderFile>>):List<PlayableStream> {
        return files.map { (file,resolved) ->
                val facts=file.facts
                val filename=file.path.substringAfterLast('/').substringAfterLast('\\')
                val episode=content.episode
                val episodeNumber=episode?.let { "S${it.season.toString().padStart(2,'0')}E${it.episode.toString().padStart(2,'0')}" }
                val displayTitle=if(episode==null) content.title.title else known(episode.title)?:"Episode"
                val heading=listOfNotNull(displayTitle,known(facts.resolution)).joinToString(" | ")
                val details=listOfNotNull(episodeNumber,known(facts.sourceDetail)?:known(facts.source),known(facts.codec),
                    "${String.format(Locale.ROOT,"%.2f",file.size/1e9)} GB").joinToString(" \u00b7 ")
                PlayableStream(heading,listOf(details,filename).joinToString("\n"),
                    resolved.link,mapOf("notWebReady" to true,"filename" to filename,"videoSize" to file.size))
            }
    }
}
