package dev.beam

import dev.beam.matching.*

import org.springframework.stereotype.Component
import java.util.concurrent.TimeUnit
import java.util.concurrent.Semaphore
import java.util.concurrent.Executors
import io.opentelemetry.context.Context

private class CandidateResult(val providerSucceeded:Boolean,val selected:List<MatchedFile> = emptyList())

/** All Premiumize-specific workflow decisions live here, behind the Beam StreamProvider contract. */
@Component
class PremiumizeStreamProvider(private val api:PremiumizeApi,private val discovery:CandidateDiscovery,
    private val caches:ProviderCaches,private val matchers:ContentMatchers,private val policy:PremiumizeCachePolicy,
    private val configurations:PlaybackConfigurations,private val presentation:StreamPresentation,
    private val telemetry:BeamTelemetry):StreamProvider {
    override val id="premiumize"
    private val execution=ProviderExecution(4,telemetry)
    private val slots=Semaphore(4)
    private val workers=Executors.newVirtualThreadPerTaskExecutor()
    @jakarta.annotation.PreDestroy fun close() { execution.close();workers.shutdownNow() }
    override fun checkConnection(credential:ProviderCredential)=api.checkConnection(credential.reveal())

    override fun resolve(request:PlaybackRequest):StreamResult {
        if(request.configuration.providerId!=id)return StreamResult(StreamStatus.INVALID_QUERY)
        val revision=discovery.revision()
        return execution.resolve(ProviderRequestIdentity.of(request,revision)) { resolveRequest(request,revision) }
    }
    private fun resolveRequest(request:PlaybackRequest,revision:String):StreamResult {
        val video=request.video
        val matcher=matchers.forRequest(video)?:return StreamResult(StreamStatus.NOT_FOUND)
        val cache=caches.session(id,request,revision,matcher.cacheVersion,policy.linkCacheTtlSeconds)
        val existing=cache.streamEntry()
        telemetry.observeCache("user-torrent",existing!=null)
        if(existing!=null)return StreamResult(StreamStatus.FOUND,existing.streams,true,existing.packDerived)
        val shared=cache.content()
        telemetry.observeCache("torrent",shared!=null)
        val found=if(shared!=null) ContentCandidates("CANDIDATES",MediaContent(shared.title,shared.episode,shared.seasonEpisodes,shared.animeMappings),
            shared.candidates.map { ReleaseCandidate("torrent-cache",null,it.releaseTitle,null,it.infoHash,it.evidence) })
            else discovery.discover(video)
        if(found.status!="CANDIDATES")return StreamResult(StreamStatus.fromUpstream(found.status))
        val content=found.content?.takeIf { it.matches(video) }?:return StreamResult(StreamStatus.METADATA_UNAVAILABLE)
        telemetry.observeTitle(content.title.title)
        val eligible=eligible(content,found.candidates,matcher)
        if(eligible.isEmpty())return StreamResult(if(found.complete)StreamStatus.NOT_FOUND else StreamStatus.UNAVAILABLE)
        val secret=request.configuration.credential.reveal()
        val availability=telemetry.measure(TraceStage.PROVIDER_CACHE) { step ->
            api.cached(secret,eligible.map { it.infoHash!! }).also { step.outcome(it.status);step.candidates(it.hashes.size) }
        }
        if(availability.status!="OK")return StreamResult(StreamStatus.fromUpstream(availability.status))
        val cached=eligible.filter { it.infoHash in availability.hashes }.take(20)
        telemetry.contentCount(video.key.type,MovieCount.PROVIDER_CACHED,eligible.count { it.infoHash in availability.hashes })
        telemetry.contentCount(video.key.type,MovieCount.FILES_REQUESTED,cached.size)
        val results=resolveFiles(secret,content,cached,matcher)
        val validated=results.flatMap { it?.selected?:emptyList() }
        val complete=found.complete && results.all { it?.providerSucceeded==true }
        telemetry.contentCount(video.key.type,MovieCount.FILE_REJECTED,results.count { it?.providerSucceeded==true && it.selected.isEmpty() })
        telemetry.contentCount(video.key.type,MovieCount.PROVIDER_FAILED,results.count { it?.providerSucceeded!=true })
        telemetry.contentCount(video.key.type,MovieCount.VALIDATED_FILES,validated.size)
        if(Thread.currentThread().isInterrupted || !configurations.isCurrent(request.configuration) || discovery.revision()!=revision)
            return StreamResult(StreamStatus.CONFIGURATION_CHANGED)
        val grouped=validated.groupBy { it.content.episode?.videoId?:it.content.title.imdbId }
        var streams=emptyList<PlayableStream>()
        for((videoId,matches) in grouped) {
            val episodeContent=matches.first().content
            val pairs=matches.map { it.media to (it.file as ProviderFile) }
            val presented=presentation.present(episodeContent,request.configuration.preferences,pairs)
            if(videoId==video.videoId)streams=presented
            if(complete) {
                val target=VideoRequest.parse(video.key.type,videoId)?:continue
                val episodeCache=caches.session(id,PlaybackRequest(target,request.configuration),revision,matcher.cacheVersion,policy.linkCacheTtlSeconds)
                episodeCache.saveContentIfAbsent(episodeContent,pairs.map { it.first })
                val saved=episodeCache.saveStreamsIfAbsent(presented,matches.any { it.packDerived })
                if(saved && episodeContent.episode!=null)telemetry.contentCount(video.key.type,MovieCount.EPISODES_PREPARED,1)
            }
        }
        // Distinguish upstream failure from a successful search with no valid files.
        val status=when {
            streams.isNotEmpty()->StreamStatus.FOUND
            !found.complete || results.any { it?.providerSucceeded!=true }->StreamStatus.UNAVAILABLE
            else->StreamStatus.NOT_FOUND
        }
        return StreamResult(status,streams,packDerived=grouped[video.videoId]?.any { it.packDerived }==true)
    }
    private fun eligible(content:MediaContent,candidates:List<ReleaseCandidate>,matcher:ContentMatcher):List<ReleaseCandidate> {
        val withHash=candidates.filter { it.infoHash!=null }
        val valid=withHash.filter { matcher.releaseDecision(content,it).accepted }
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
            context.makeCurrent().use {
                val acquired=telemetry.measure(TraceStage.PROVIDER_WAIT) { step ->
                    slots.tryAcquire(20,TimeUnit.SECONDS).also { step.outcome(if(it) "OK" else "TIMEOUT") }
                }
                if(!acquired)return@submit CandidateResult(false)
                try {
                    telemetry.measure(TraceStage.PROVIDER_FILES) { step ->
                        val files=api.files(secret,candidate.infoHash!!)
                        step.outcome(files.status)
                        val selected=if(files.status=="OK")matcher.matchFiles(content,candidate,files.files).also(telemetry::matchingReport).matchedFiles else emptyList()
                        if(files.status=="OK")step.fileValidation(selected.isNotEmpty())
                        CandidateResult(files.status=="OK",selected)
                    }
                } finally { slots.release() }
            }
        } }
        val deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(30)
        return try { futures.map { future ->
            try { future.get((deadline-System.nanoTime()).coerceAtLeast(1),TimeUnit.NANOSECONDS) }
            catch(error:InterruptedException) { Thread.currentThread().interrupt();throw error }
            catch(_:Exception) { null }
        } } finally { futures.filter { !it.isDone }.forEach { it.cancel(true) } }
    }
}
