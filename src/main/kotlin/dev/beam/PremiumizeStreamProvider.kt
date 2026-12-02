package dev.beam

import org.springframework.stereotype.Component
import java.util.concurrent.TimeUnit
import java.util.concurrent.Semaphore
import java.util.concurrent.Executors
import java.util.concurrent.locks.ReentrantLock
import io.opentelemetry.context.Context

private class CandidateResult(val providerSucceeded:Boolean,val selected:Pair<ValidatedMedia,ProviderFile>? = null)

/** All Premiumize-specific workflow decisions live here, behind the Beam StreamProvider contract. */
@Component
class PremiumizeStreamProvider(private val api:PremiumizeApi,private val discovery:CandidateDiscovery,
    private val caches:ProviderCaches,private val matchers:ContentMatchers,private val policy:PremiumizeCachePolicy,
    private val configurations:PlaybackConfigurations,private val presentation:StreamPresentation,
    private val telemetry:BeamTelemetry):StreamProvider {
    override val id="premiumize"
    private val locks=Array(32) { ReentrantLock() }
    private val slots=Semaphore(4)
    private val workers=Executors.newVirtualThreadPerTaskExecutor()
    @jakarta.annotation.PreDestroy fun close() { workers.shutdownNow() }
    override fun checkConnection(credential:ProviderCredential)=api.checkConnection(credential.reveal())

    override fun resolve(request:PlaybackRequest):StreamResult {
        if(request.configuration.providerId!=id)return StreamResult(StreamStatus.INVALID_QUERY)
        val lock=locks[(request.configuration.id.hashCode() and Int.MAX_VALUE)%locks.size]
        if(!lock.tryLock())return StreamResult(StreamStatus.BUSY)
        try { return resolveLocked(request) } finally { lock.unlock() }
    }
    private fun resolveLocked(request:PlaybackRequest):StreamResult {
        val video=request.video
        val matcher=matchers.forRequest(video)?:return StreamResult(StreamStatus.NOT_FOUND)
        val revision=discovery.revision()
        val cache=caches.session(id,request,revision,matcher.cacheVersion,policy.linkCacheTtlSeconds)
        val existing=cache.streams()
        if(existing!=null)return StreamResult(StreamStatus.FOUND,existing,true)
        val shared=cache.content()
        val found=if(shared!=null) ContentCandidates("CANDIDATES",MediaContent(shared.title,shared.episode),
            shared.candidates.map { ReleaseCandidate("torrent-cache",null,it.releaseTitle,null,it.infoHash) })
            else discovery.discover(video)
        if(found.status!="CANDIDATES")return StreamResult(StreamStatus.fromUpstream(found.status))
        val content=found.content?.takeIf { it.matches(video) }?:return StreamResult(StreamStatus.METADATA_UNAVAILABLE)
        val eligible=eligible(content,found.candidates,matcher)
        if(eligible.isEmpty())return StreamResult(StreamStatus.NOT_FOUND)
        val secret=request.configuration.credential.reveal()
        val availability=telemetry.measure(TraceStage.PROVIDER_CACHE) { step ->
            api.cached(secret,eligible.map { it.infoHash!! }).also { step.outcome(it.status);step.candidates(it.hashes.size) }
        }
        if(availability.status!="OK")return StreamResult(StreamStatus.fromUpstream(availability.status))
        val cached=eligible.filter { it.infoHash in availability.hashes }.take(20)
        telemetry.contentCount(video.key.type,MovieCount.PROVIDER_CACHED,eligible.count { it.infoHash in availability.hashes })
        telemetry.contentCount(video.key.type,MovieCount.FILES_REQUESTED,cached.size)
        val results=resolveFiles(secret,content,cached,matcher)
        val validated=results.mapNotNull { it?.selected }
        val complete=found.complete && results.all { it?.providerSucceeded==true }
        telemetry.contentCount(video.key.type,MovieCount.FILE_REJECTED,results.count { it?.providerSucceeded==true && it.selected==null })
        telemetry.contentCount(video.key.type,MovieCount.PROVIDER_FAILED,results.count { it?.providerSucceeded!=true })
        telemetry.contentCount(video.key.type,MovieCount.VALIDATED_FILES,validated.size)
        if(!configurations.isCurrent(request.configuration) || discovery.revision()!=revision)
            return StreamResult(StreamStatus.CONFIGURATION_CHANGED)
        if(shared==null && complete)cache.saveContent(content,validated.map { it.first })
        val streams=presentation.present(content,request.configuration.preferences,validated)
        if(complete)cache.saveStreams(streams)
        // Distinguish upstream failure from a successful search with no valid files.
        val status=when {
            streams.isNotEmpty()->StreamStatus.FOUND
            results.any { it?.providerSucceeded!=true }->StreamStatus.UNAVAILABLE
            else->StreamStatus.NOT_FOUND
        }
        return StreamResult(status,streams)
    }
    private fun eligible(content:MediaContent,candidates:List<ReleaseCandidate>,matcher:ContentMatcher):List<ReleaseCandidate> {
        val withHash=candidates.filter { it.infoHash!=null }
        val valid=withHash.filter { matcher.accepts(content,it) }
        val eligible=valid.distinctBy { it.infoHash }.take(100)
        telemetry.contentCount(content.title.type,MovieCount.CANDIDATES,candidates.size)
        telemetry.contentCount(content.title.type,MovieCount.MISSING_HASH,candidates.size-withHash.size)
        telemetry.contentCount(content.title.type,MovieCount.RELEASE_REJECTED,withHash.size-valid.size)
        telemetry.contentCount(content.title.type,MovieCount.ELIGIBLE_HASHES,eligible.size)
        return eligible
    }
    private fun resolveFiles(secret:String,content:MediaContent,candidates:List<ReleaseCandidate>,matcher:ContentMatcher):List<CandidateResult?> {
        val context=Context.current()
        val futures=candidates.map { candidate -> workers.submit<CandidateResult> {
            if(!slots.tryAcquire(20,TimeUnit.SECONDS))return@submit CandidateResult(false)
            try { context.makeCurrent().use {
                telemetry.measure(TraceStage.PROVIDER_FILES) { step ->
                    val files=api.files(secret,candidate.infoHash!!)
                    step.outcome(files.status)
                    val selected=if(files.status=="OK")matcher.select(content,candidate,files.files) else null
                    if(files.status=="OK")step.fileValidation(selected!=null)
                    CandidateResult(files.status=="OK",selected)
                }
            } } finally { slots.release() }
        } }
        val deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(30)
        return try { futures.map { future ->
            try { future.get((deadline-System.nanoTime()).coerceAtLeast(1),TimeUnit.NANOSECONDS) }
            catch(error:InterruptedException) { Thread.currentThread().interrupt();throw error }
            catch(_:Exception) { null }
        } } finally { futures.filter { !it.isDone }.forEach { it.cancel(true) } }
    }
}
