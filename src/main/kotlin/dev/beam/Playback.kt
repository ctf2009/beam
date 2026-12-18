package dev.beam

import dev.beam.matching.*

import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Service
import org.springframework.stereotype.Component

/** No generated string representation may reveal a credential or a playable URL. */
class ProviderCredential(private val loader:()->String) {
    internal fun reveal():String = loader()
    override fun toString()="[provider credential]"
}
data class StreamPreferences(val maxFileSizeBytes:Long?,val excludedSources:Set<String>,
    val excludedResolutions:Set<String>,val maxStreamsPerResolution:Int,
    val fastResults:Boolean=false,val targetStreams:Int=3)
class PlaybackConfiguration(val id:String,val ownerId:String,val providerId:String,val revision:Long,
    val name:String,val preferences:StreamPreferences,val credential:ProviderCredential)

interface PlaybackConfigurations {
    fun playbackConfiguration(id:String,ownerId:String):PlaybackConfiguration
    fun isCurrent(configuration:PlaybackConfiguration):Boolean
}
class PlaybackRequest(val video:VideoRequest,val configuration:PlaybackConfiguration)

enum class StreamStatus {
    FOUND, NOT_FOUND, METADATA_UNAVAILABLE, UNAVAILABLE, INVALID_RESPONSE, INVALID_QUERY,
    NOT_CONFIGURED, DISABLED, BUSY, TIMEOUT, RATE_LIMITED, INVALID_CREDENTIALS, MISCONFIGURED,
    EMPTY_UNCONFIRMED, CONFIGURATION_CHANGED;
    companion object {
        fun fromUpstream(value:String)=entries.find { it.name==value }?:UNAVAILABLE
    }
}
class PlayableStream(val name:String,val description:String,val url:String,val behaviorHints:Map<String,Any>)
class StreamEntry(val streams:List<PlayableStream>,val packDerived:Boolean=false,val createdAt:Long?=null)
class StreamResult(val status:StreamStatus,val streams:List<PlayableStream> = emptyList(),val cacheHit:Boolean=false,val packDerived:Boolean=false)
data class TorrentEntry(val title:TitleMetadata,val candidates:List<ValidatedMedia>,val episode:EpisodeMetadata? = null,
    val seasonEpisodes:List<EpisodeMetadata> = emptyList(), val animeMappings:List<VerifiedAnimeEpisode> = emptyList())

/** Beam outcomes, not remote endpoints. Implementations own all upstream steps and content caching.
 * Only verified cached content may be returned; no implementation may start an uncached download.
 * An error/unknown availability is never evidence of availability. Partial valid results are allowed,
 * but implementations must not persist an incomplete upstream result as a complete cache entry.
 */
interface StreamProvider {
    val id:String
    val displayName:String get()=id.replaceFirstChar { it.uppercase() }
    fun checkConnection(credential:ProviderCredential):ConnectionResult
    fun resolve(request:PlaybackRequest):StreamResult
}

@Component
class StreamProviders(providers:List<StreamProvider>) {
    private val byId=providers.associateBy { it.id }
    init {
        require(byId.size==providers.size) { "Duplicate stream provider ID" }
        require(byId.keys.all { it.matches(Regex("[a-z][a-z0-9-]{0,39}")) })
    }
    fun ids():Set<String> = byId.keys
    fun find(id:String):StreamProvider? = byId[id]
    fun descriptions():List<Map<String,String>> = byId.values.map { mapOf("id" to it.id,"name" to it.displayName) }
}

/** Authenticated application caller. It knows neither cache keys nor provider HTTP sequences. */
@Service
class PlaybackService(private val providers:StreamProviders,private val configurations:PlaybackConfigurations,
    @Value("\${beam.movies.enabled:true}") val enabled:Boolean,
    @Value("\${beam.series.enabled:true}") val seriesEnabled:Boolean) {
    fun streams(video:VideoRequest,configuration:PlaybackConfiguration):StreamResult {
        if(video.key.type=="movie" && !enabled || video.key.type=="series" && !seriesEnabled)
            return StreamResult(StreamStatus.DISABLED)
        if(!configurations.isCurrent(configuration))return StreamResult(StreamStatus.CONFIGURATION_CHANGED)
        val provider=providers.find(configuration.providerId)?:return StreamResult(StreamStatus.NOT_CONFIGURED)
        val result=provider.resolve(PlaybackRequest(video,configuration))
        return if(configurations.isCurrent(configuration))result else StreamResult(StreamStatus.CONFIGURATION_CHANGED)
    }
}
