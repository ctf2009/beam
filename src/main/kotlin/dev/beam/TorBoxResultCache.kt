package dev.beam

import dev.beam.matching.*
import org.springframework.stereotype.Component

@Component
class TorBoxTime { fun now():Long=System.currentTimeMillis() }

/** Private provenance and link lifetime. Deliberately no generated toString containing bearer URLs. */
class TorBoxSavedFile(val content:MediaContent,val media:ValidatedMedia,val torrentId:Long,val fileId:Long,
    val url:String,val resolvedAt:Long,val expiresAt:Long,val packDerived:Boolean=false) {
    fun identity()="${media.infoHash}:$fileId:${content.episode?.videoId?:content.title.imdbId}"
    fun resolved()=ProviderFile(media.path,media.size,url)
}
data class TorBoxPending(val candidate:ReleaseCandidate,val attempts:Int=0,val retryAt:Long=0,val reason:String="UNSTARTED",
    val completedFileIds:List<Long> = emptyList())
class TorBoxSavedResult(val content:MediaContent,val files:List<TorBoxSavedFile>,val pending:List<TorBoxPending>,
    val candidates:List<ReleaseCandidate>,val settledHashes:List<String>,val discoveryComplete:Boolean,
    val discoveryRetryAt:Long,val discoveryAttempts:Int,val reason:String,val createdAt:Long,val startedAt:Long) {
    val complete:Boolean get()=pending.isEmpty() && discoveryComplete
}

/** Only TorBox uses this envelope; existing Premiumize payload/version and encryption AAD stay unchanged. */
@Component
class TorBoxResultCache(private val cache:ContentCache,private val policy:TorBoxCachePolicy) {
    fun generation()=cache.generation()
    private fun key(request:PlaybackRequest)="beam:user-torrent:torbox:${request.configuration.ownerId}:${request.configuration.id}:${request.video.key.type}:${request.video.videoId}"
    private fun version(request:PlaybackRequest,discovery:String,matching:String)=
        "torbox-results-v1:$matching:$discovery:${request.configuration.revision}:${policy.linkCacheTtlSeconds}"
    fun get(request:PlaybackRequest,discovery:String,matching:String)=
        cache.get(key(request),TorBoxSavedResult::class.java,version(request,discovery,matching),true)
    fun invalidate(request:PlaybackRequest)=cache.remove(key(request))
    fun commit(generation:Long,valid:()->Boolean,action:()->Unit)=cache.commit(generation,valid,action)
    fun save(request:PlaybackRequest,discovery:String,matching:String,value:TorBoxSavedResult,now:Long):Boolean {
        val live=value.files.filter { it.expiresAt>now }
        if(live.isEmpty() || value.candidates.size>100 || value.pending.size>100 || live.size>100)return false
        val old=get(request,discovery,matching)
        if(old!=null && (old.startedAt>value.startedAt || (old.complete && !value.complete && old.files.all { it.expiresAt>now })))return false
        val ttl=((live.maxOf { it.expiresAt }-now+999)/1000).coerceIn(1,31536000)
        return cache.put(key(request),value,ttl,version(request,discovery,matching),true,now)
    }
}
