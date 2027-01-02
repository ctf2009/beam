package dev.beam

import dev.beam.matching.*

import org.springframework.stereotype.Component
import java.util.concurrent.TimeUnit
import java.util.concurrent.Semaphore
import java.util.concurrent.Executors
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Future
import io.opentelemetry.context.Context

private class CandidateResult(val providerSucceeded:Boolean,val selected:List<MatchedFile> = emptyList())
private class CandidateBatch(val results:List<CandidateResult?>,val targetReached:Boolean)

/** All Premiumize-specific workflow decisions live here, behind the Beam StreamProvider contract. */
@Component
class PremiumizeStreamProvider(private val api:PremiumizeApi,private val discovery:CandidateDiscovery,
    private val caches:ProviderCaches,private val matchers:ContentMatchers,private val policy:PremiumizeCachePolicy,
    private val configurations:PlaybackConfigurations,private val presentation:StreamPresentation,
    private val telemetry:BeamTelemetry):StreamProvider {
    override val id="premiumize"
    private val execution=ProviderExecution(4,telemetry)
    private val slots=Semaphore(4)
    @jakarta.annotation.PreDestroy fun close() { execution.close() }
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
        val cached=CandidatePriority.order(eligible.filter { it.infoHash in availability.hashes },
            request.configuration.preferences).take(20)
        telemetry.contentCount(video.key.type,MovieCount.PROVIDER_CACHED,eligible.count { it.infoHash in availability.hashes })
        val batch=resolveFiles(secret,content,cached,matcher,request)
        val results=batch.results
        val validated=results.flatMap { it?.selected?:emptyList() }
        val complete=found.complete && results.all { it?.providerSucceeded==true }
        telemetry.contentCount(video.key.type,MovieCount.FILE_REJECTED,results.count { it?.providerSucceeded==true && it.selected.isEmpty() })
        telemetry.contentCount(video.key.type,MovieCount.PROVIDER_FAILED,results.count { it?.providerSucceeded==false }+
            if(batch.targetReached)0 else results.count { it==null })
        telemetry.contentCount(video.key.type,MovieCount.VALIDATED_FILES,validated.size)
        if((Context.current().get(ProviderDeadline.KEY)?:Long.MAX_VALUE)<=System.nanoTime())
            return StreamResult(StreamStatus.TIMEOUT)
        if(Thread.currentThread().isInterrupted || !configurations.isCurrent(request.configuration) || discovery.revision()!=revision)
            return StreamResult(StreamStatus.CONFIGURATION_CHANGED)
        val grouped=validated.groupBy { it.content.episode?.videoId?:it.content.title.imdbId }
        var streams=emptyList<PlayableStream>()
        for((videoId,matches) in grouped) {
            val episodeContent=matches.first().content
            val pairs=matches.map { it.media to (it.file as ProviderFile) }
            val selected=presentation.present(episodeContent,request.configuration.preferences,pairs)
            val presented=if(request.configuration.preferences.fastResults)selected.take(request.configuration.preferences.targetStreams) else selected
            if(videoId==video.videoId)streams=presented
            if(complete && !request.configuration.preferences.fastResults) {
                val target=VideoRequest.parse(video.key.type,videoId)?:continue
                val episodeCache=caches.session(id,PlaybackRequest(target,request.configuration),revision,matcher.cacheVersion,policy.linkCacheTtlSeconds)
                episodeCache.saveContentIfAbsent(episodeContent,pairs.map { it.first })
                val saved=episodeCache.saveStreamsIfAbsent(presented,matches.any { it.packDerived })
                if(saved && episodeContent.episode!=null)telemetry.contentCount(video.key.type,MovieCount.EPISODES_PREPARED,1)
            }
        }
        // A partial assembly must never become shared discovery evidence. Keep useful
        // private links briefly, or for their normal TTL when the explicit target is met.
        if(streams.isNotEmpty() && (!complete || request.configuration.preferences.fastResults)) {
            val satisfiesTarget=request.configuration.preferences.fastResults && streams.size>=request.configuration.preferences.targetStreams
            val ttl=if(complete || satisfiesTarget)policy.linkCacheTtlSeconds else minOf(60,policy.linkCacheTtlSeconds)
            if(cache.saveStreamsIfAbsent(streams,grouped[video.videoId]?.any { it.packDerived }==true,ttl) && !complete && !satisfiesTarget)
                observe("PREMIUMIZE_PARTIAL_CACHE_WRITE",1)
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
    private fun observe(name:String,value:Int)=Context.current().get(SearchObservation.KEY)?.count(name,value)
    private fun targetMet(request:PlaybackRequest,results:List<CandidateResult?>):Boolean {
        if(!request.configuration.preferences.fastResults)return false
        val files=results.flatMap { it?.selected.orEmpty() }.filter {
            (it.content.episode?.videoId?:it.content.title.imdbId)==request.video.videoId
        }.map { it.media to it.file }
        return presentation.select(request.video.key.type,request.configuration.preferences,files,observe=false).size>=request.configuration.preferences.targetStreams
    }
    private fun resolveFiles(secret:String,content:MediaContent,candidates:List<ReleaseCandidate>,matcher:ContentMatcher,
        request:PlaybackRequest):CandidateBatch {
        val context=Context.current()
        val began=System.nanoTime()
        val deadline=minOf(began+TimeUnit.SECONDS.toNanos(30),context.get(ProviderDeadline.KEY)?:Long.MAX_VALUE)
        val results=MutableList<CandidateResult?>(candidates.size) { null }
        var next=0
        var stopped=false
        if(request.configuration.preferences.fastResults)observe("TARGET_STREAMS",request.configuration.preferences.targetStreams)
        // A request-scoped executor joins interrupted tasks before returning. At most
        // four candidates are admitted; the global slots still bound all requests.
        Executors.newVirtualThreadPerTaskExecutor().use { workers ->
            val completions=ExecutorCompletionService<Pair<Int,CandidateResult>>(workers)
            val pending=mutableSetOf<Future<Pair<Int,CandidateResult>>>()
            fun submit() {
                val index=next++;val candidate=candidates[index]
                pending.add(completions.submit {
                    index to resolveCandidate(secret,content,candidate,matcher,context)
                })
            }
            repeat(minOf(4,candidates.size)) { submit() }
            try {
                while(pending.isNotEmpty()) {
                    val remaining=deadline-System.nanoTime()
                    if(remaining<=0)break
                    val future=completions.poll(remaining,TimeUnit.NANOSECONDS)?:break
                    pending.remove(future)
                    val (index,result)=future.get()
                    results[index]=result
                    if(targetMet(request,results)) { stopped=true;break }
                    if(next<candidates.size)submit()
                }
            } catch(error:InterruptedException) { Thread.currentThread().interrupt();throw error }
            finally { pending.forEach { it.cancel(true) } }
        }
        if(stopped) {
            observe("TARGET_REACHED",1)
            observe("TIME_TO_TARGET_MS",((System.nanoTime()-began)/1_000_000).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            observe("PREMIUMIZE_UNFINISHED_CANDIDATES",results.count { it==null })
        }
        return CandidateBatch(results,stopped)
    }
    private fun resolveCandidate(secret:String,content:MediaContent,candidate:ReleaseCandidate,matcher:ContentMatcher,
        context:Context):CandidateResult = try {
            context.makeCurrent().use {
                val acquired=telemetry.measure(TraceStage.PROVIDER_WAIT) { step ->
                    slots.tryAcquire(20,TimeUnit.SECONDS).also { step.outcome(if(it) "OK" else "TIMEOUT") }
                }
                if(!acquired)return@use CandidateResult(false)
                try {
                    telemetry.contentCount(content.title.type,MovieCount.FILES_REQUESTED,1)
                    telemetry.measure(TraceStage.PROVIDER_FILES) { step ->
                        val files=api.files(secret,candidate.infoHash!!)
                        step.outcome(files.status)
                        val selected=if(files.status=="OK")matcher.matchFiles(content,candidate,files.files).also(telemetry::matchingReport).matchedFiles else emptyList()
                        if(files.status=="OK")step.fileValidation(selected.isNotEmpty())
                        CandidateResult(files.status=="OK",selected)
                    }
                } finally { slots.release() }
            }
        } catch(error:InterruptedException) { Thread.currentThread().interrupt();CandidateResult(false) }
        catch(_:Exception) { CandidateResult(false) }
}
