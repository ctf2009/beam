package dev.beam

import org.springframework.stereotype.Component
import org.springframework.beans.factory.annotation.Value

/** Operational policy, not a required step in the StreamProvider interface. */
@Component
class PremiumizeCachePolicy(@Value("\${beam.premiumize.link-cache-ttl-seconds:3600}") val linkCacheTtlSeconds:Long=3600) {
    init { require(linkCacheTtlSeconds in 1..31536000) }
}

/** Provider-owned typed cache access. Shared values cannot contain private playback URLs. */
@Component
class ProviderCaches(private val cache:ContentCache) {
    fun session(providerId:String,request:PlaybackRequest,discoveryRevision:String,validationVersion:String,
        linkTtlSeconds:Long):ProviderCacheSession {
        require(providerId==request.configuration.providerId)
        require(providerId.matches(Regex("[a-z][a-z0-9-]{0,39}")))
        require(linkTtlSeconds in 1..31536000)
        // Retain deployed Premiumize keys/versions and encryption AAD. Other providers get separate namespaces.
        val scope=if(providerId=="premiumize") "" else "$providerId:"
        val config=request.configuration
        val identity="${request.video.key.type}:${request.video.videoId}"
        val sharedVersion="$validationVersion:$discoveryRevision"
        return ProviderCacheSession(cache,"beam:torrent:$scope$identity",
            "beam:user-torrent:$scope${config.ownerId}:${config.id}:$identity",sharedVersion,
            "streams-v3:$sharedVersion:${config.revision}:$linkTtlSeconds",linkTtlSeconds)
    }
}
class ProviderCacheSession internal constructor(private val cache:ContentCache,private val torrentKey:String,
    private val userKey:String,private val sharedVersion:String,private val privateVersion:String,private val ttl:Long) {
    fun streams():List<PlayableStream>?=cache.get(userKey,StreamEntry::class.java,privateVersion,true)?.streams
    fun content():TorrentEntry?=cache.get(torrentKey,TorrentEntry::class.java,sharedVersion)
    fun saveContent(content:MediaContent,files:List<ValidatedMedia>) {
        if(files.isNotEmpty())cache.put(torrentKey,TorrentEntry(content.title,files,content.episode),86400,sharedVersion)
    }
    fun saveStreams(streams:List<PlayableStream>) {
        if(streams.isNotEmpty())cache.put(userKey,StreamEntry(streams),ttl,privateVersion,true)
    }
}
