package dev.beam

import org.springframework.stereotype.Component
import java.util.Locale

/** Beam's user preferences and display contract, independent of how files were resolved. */
@Component
class StreamPresentation(private val telemetry:BeamTelemetry) {
    fun present(content:MediaContent,preferences:StreamPreferences,files:List<Pair<ValidatedMedia,ProviderFile>>):List<PlayableStream> {
        val filtered=files.filter { (file,_) ->
            (preferences.maxFileSizeBytes==null || file.size<=preferences.maxFileSizeBytes) &&
                file.facts.source !in preferences.excludedSources && file.facts.resolution !in preferences.excludedResolutions
        }
        telemetry.contentCount(content.title.type,MovieCount.PREFERENCE_FILTERED,files.size-filtered.size)
        val streams=filtered.sortedWith(compareBy<Pair<ValidatedMedia,ProviderFile>> {
            listOf("2160p","1080p","720p","480p","UNKNOWN").indexOf(it.first.facts.resolution)
        }.thenBy { it.first.size }.thenBy { it.first.infoHash })
            .distinctBy { (file,_) -> listOf(file.path.replace('\\','/').substringAfterLast('/').lowercase(Locale.ROOT)
                .replace(Regex("[^\\p{L}\\p{N}]+")," ").trim(),file.size,file.facts.resolution,file.facts.codec) }
            .groupBy { it.first.facts.resolution }.values.flatMap { it.take(preferences.maxStreamsPerResolution) }
            .map { (file,resolved) ->
                val facts=file.facts
                val episode=content.episode
                val label=if(episode==null) "${content.title.title} (${content.title.startYear})" else
                    "${content.title.title} · S${episode.season.toString().padStart(2,'0')}E${episode.episode.toString().padStart(2,'0')}"+
                        (episode.title?.let { "\n$it" }?:"")
                PlayableStream("beam | ${facts.resolution}","$label\n${facts.sourceDetail?:facts.source} · ${facts.codec?:"Unknown codec"} · ${String.format(Locale.ROOT,"%.2f",file.size/1e9)} GB",
                    resolved.link,mapOf("notWebReady" to true,"filename" to file.path.substringAfterLast('/').substringAfterLast('\\'),"videoSize" to file.size))
            }
        telemetry.contentCount(content.title.type,MovieCount.DUPLICATE_OR_CAPPED,filtered.size-streams.size)
        telemetry.contentCount(content.title.type,MovieCount.RETURNED,streams.size)
        return streams
    }
}
