package dev.beam

import dev.beam.matching.*

import org.springframework.stereotype.Component
import org.springframework.beans.factory.annotation.Value

@Component
class TorBoxCachePolicy(
    @Value("\${beam.torbox.link-cache-ttl-seconds:1800}") val linkCacheTtlSeconds:Long=1800,
    @Value("\${beam.torbox.account-cache-ttl-seconds:86400}") val accountCacheTtlSeconds:Long=86400
) {
    init { require(linkCacheTtlSeconds in 1..31536000);require(accountCacheTtlSeconds in 1..31536000) }
}
data class TorBoxAccountTorrent(val torrentId:Long,val hash:String,val createdAt:Long)
@Component
class TorBoxAccountCache(private val cache:ContentCache,private val policy:TorBoxCachePolicy) {
    private fun key(request:PlaybackRequest,hash:String)="beam:torbox-account-torrent:${request.configuration.ownerId}:${request.configuration.id}:$hash"
    private fun version(request:PlaybackRequest)="torbox-account-v1:${request.configuration.revision}"
    fun get(request:PlaybackRequest,hash:String)=cache.get(key(request,hash),TorBoxAccountTorrent::class.java,version(request),true)
    fun save(request:PlaybackRequest,hash:String,id:Long) {
        cache.put(key(request,hash),TorBoxAccountTorrent(id,hash,System.currentTimeMillis()),policy.accountCacheTtlSeconds,version(request),true)
    }
    fun remove(request:PlaybackRequest,hash:String) { cache.remove(key(request,hash)) }
}

/** Owns TorBox account attachment, readiness and link creation; callers see only Beam outcomes. */
@Component
class TorBoxStreamProvider(private val api:TorBoxApi,private val discovery:CandidateDiscovery,
    private val caches:ProviderCaches,private val accounts:TorBoxAccountCache,
    private val matchers:ContentMatchers,private val policy:TorBoxCachePolicy,
    private val configurations:PlaybackConfigurations,private val presentation:StreamPresentation,
    private val telemetry:BeamTelemetry,private val operations:TorBoxOperations,
    private val results:TorBoxResultCache,private val clock:TorBoxTime):StreamProvider {
    override val id="torbox"
    override val displayName="TorBox"
    private val execution=ProviderExecution(2,telemetry)
    private val attachmentLocks=KeyedOperationLocks()
    @jakarta.annotation.PreDestroy fun close(){ execution.close() }
    override fun checkConnection(credential:ProviderCredential)=api.checkConnection(credential.reveal())

    override fun resolve(request:PlaybackRequest):StreamResult {
        if(request.configuration.providerId!=id)return StreamResult(StreamStatus.INVALID_QUERY)
        val revision=discovery.revision()
        return execution.resolve(ProviderRequestIdentity.of(request,revision)) {
            try { resolveRequest(request,request.configuration.credential.reveal(),revision) }
            catch(e:TorBoxFailure){StreamResult(StreamStatus.fromUpstream(e.status))}
        }
    }
    private data class CandidateProgress(val candidate:ReleaseCandidate,val files:List<TorBoxSavedFile>,val failure:String?=null,
        val matches:List<MatchedFile> = emptyList(),val torrentId:Long?=null)
    private val fatalStatuses=setOf("INVALID_CREDENTIALS","MISCONFIGURED","RATE_LIMITED","TIMEOUT","CONFIGURATION_CHANGED")
    private fun observe(name:String,value:Int=1) {
        io.opentelemetry.context.Context.current().get(SearchObservation.KEY)?.count("TORBOX_"+name,value)
    }
    private fun delay(attempt:Int)=minOf(300L,30L shl minOf(attempt,4))*1000
    private fun presented(request:PlaybackRequest,files:List<TorBoxSavedFile>):List<PlayableStream> {
        val rows=files.filter { videoId(it.content)==request.video.videoId && it.expiresAt>clock.now() }
        if(rows.isEmpty())return emptyList()
        val selected=presentation.format(rows.first().content,presentation.select(request.video.key.type,
            request.configuration.preferences,rows.map { it.media to it.resolved() },observe=false))
        return if(request.configuration.preferences.fastResults)selected.take(request.configuration.preferences.targetStreams) else selected
    }
    private fun targetMet(request:PlaybackRequest,files:List<TorBoxSavedFile>)=
        request.configuration.preferences.fastResults && presented(request,files).size>=request.configuration.preferences.targetStreams

    private fun resolveRequest(request:PlaybackRequest,secret:String,revision:String):StreamResult {
        val matcher=matchers.forRequest(request.video)?:return StreamResult(StreamStatus.NOT_FOUND)
        val started=clock.now();val generation=results.generation()
        val startedNanos=System.nanoTime()
        val cache=caches.session(id,request,revision,matcher.cacheVersion,policy.linkCacheTtlSeconds)
        val prior=results.get(request,revision,matcher.cacheVersion)?.takeIf { it.content.matches(request.video) }
        val usable=prior?.files.orEmpty().filter { it.expiresAt>started }
        val old=prior?.takeIf { usable.any { videoId(it.content)==request.video.videoId } }
        telemetry.observeCache("user-torrent",old!=null)
        val expired=old?.files.orEmpty().filter { it.expiresAt<=started }.map { it.media.infoHash }.toSet()
        observe("EXPIRED_LINKS",old?.files.orEmpty().count { it.expiresAt<=started })
        val ready=old!=null && (targetMet(request,usable) || (old.complete && expired.isEmpty()) ||
            (expired.isEmpty() && old.pending.all { it.retryAt>started } && (old.discoveryComplete || old.discoveryRetryAt>started)))
        if(ready) {
            checkCurrent(request,revision)
            observe(if(old!!.complete)"COMPLETE_HIT" else "PARTIAL_HIT")
            return StreamResult(StreamStatus.FOUND,presented(request,usable),true,usable.any { it.packDerived })
        }
        if(old!=null)observe("PARTIAL_RECOVERY")
        val files=old?.let { usable }.orEmpty().toMutableList()
        val generic=mutableListOf<MatchedFile>()
        observe("REUSED_LINKS",files.size)
        val refresh=old!=null && !old.discoveryComplete && old.discoveryRetryAt<=started
        val shared=if(old==null)cache.content() else null
        telemetry.observeCache("torrent",shared!=null)
        val found=when {
            old!=null && !refresh -> ContentCandidates("CANDIDATES",old.content,old.candidates,old.discoveryComplete)
            shared!=null -> ContentCandidates("CANDIDATES",MediaContent(shared.title,shared.episode,shared.seasonEpisodes,shared.animeMappings),
                shared.candidates.map { ReleaseCandidate("torrent-cache",null,it.releaseTitle,null,it.infoHash,it.evidence) })
            else -> discovery.discover(request.video)
        }
        if(found.status!="CANDIDATES" && old==null)return StreamResult(StreamStatus.fromUpstream(found.status))
        val content=(found.content?:old?.content)?.takeIf { it.matches(request.video) }?:return StreamResult(StreamStatus.METADATA_UNAVAILABLE)
        telemetry.observeTitle(content.title.title)
        val discoveryComplete=found.status=="CANDIDATES" && found.complete
        // Retain already-known candidates when an incomplete discovery is retried.
        val candidates=(old?.candidates.orEmpty()+found.candidates).filter { it.infoHash!=null && matcher.releaseDecision(content,it).accepted }
            .distinctBy { it.infoHash }.take(100)
        count(request,MovieCount.CANDIDATES,found.candidates.size)
        count(request,MovieCount.ELIGIBLE_HASHES,candidates.size)
        val settled=old?.settledHashes.orEmpty().filter { it !in expired }.toMutableSet()
        val pending=candidates.filter { it.infoHash !in settled }.associate { candidate ->
            candidate.infoHash!! to (old?.pending?.find { it.candidate.infoHash==candidate.infoHash }
                ?.takeIf { candidate.infoHash !in expired }?:TorBoxPending(candidate))
        }.toMutableMap()
        val work=pending.values.filter { it.retryAt<=started }.sortedBy { it.attempts }
        var failure:StreamStatus?=null
        var stopped=false
        val linkSlots=java.util.concurrent.atomic.AtomicInteger(100-files.size)
        try {
            val available=if(work.isEmpty())emptySet() else measured(TraceStage.TORBOX_CACHE) { api.cached(secret,work.map { it.candidate.infoHash!! }) }
            count(request,MovieCount.PROVIDER_CACHED,available.size)
            for(item in work.filter { it.candidate.infoHash !in available }) {
                pending.remove(item.candidate.infoHash);settled.add(item.candidate.infoHash!!)
                files.removeAll { it.media.infoHash==item.candidate.infoHash }
            }
            val siblingWork=mutableListOf<CandidateProgress>()
            fun accept(progress:CandidateProgress) {
                val hash=progress.candidate.infoHash!!
                generic.addAll(progress.matches)
                if(progress.failure==null || progress.matches.isNotEmpty())files.removeAll { saved ->
                    saved.media.infoHash==hash && progress.matches.none {
                        (it.file as TorBoxFile).id==saved.fileId && it.file.path==saved.media.path && it.file.size==saved.media.size
                    }
                }
                files.addAll(progress.files.filter { fresh -> files.none { it.identity()==fresh.identity() } })
                if(progress.failure==null) { pending.remove(hash);settled.add(hash) }
                else {
                    settled.remove(hash)
                    val previous=pending[hash]?:work.first { it.candidate.infoHash==hash }
                    val skipped=progress.failure=="LIMIT"
                    pending[hash]=previous.copy(attempts=previous.attempts+if(skipped)0 else 1,
                        retryAt=if(skipped)0 else clock.now()+delay(previous.attempts),reason=progress.failure,
                        completedFileIds=(previous.completedFileIds+progress.files.map { it.fileId }).distinct())
                    if(!skipped) { failure=StreamStatus.fromUpstream(progress.failure);observe("CANDIDATE_FAILED") }
                }
            }
            val admitted=work.filter { it.candidate.infoHash in available }.take(20)
            val accountLookup=api.accountLookup(secret,admitted.map { it.candidate.infoHash!! }.toSet())
            val batch=operations.collect(admitted, { outcome ->
                outcome.value?.let { progress ->
                    accept(progress)
                    if(progress.failure==null && progress.torrentId!=null) {
                        siblingWork.add(progress)
                        if(!request.configuration.preferences.fastResults && progress.matches.any { videoId(it.content)!=request.video.videoId }) {
                            settled.remove(progress.candidate.infoHash)
                            pending[progress.candidate.infoHash!!]=work.first { it.candidate.infoHash==progress.candidate.infoHash }
                        }
                    }
                }
                targetMet(request,files).also { met -> if(met)observe("TIME_TO_TARGET_MS",((System.nanoTime()-startedNanos)/1_000_000).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()) }
            }) { item ->
                try { resolveCandidate(request,secret,revision,content,item,matcher,usable,linkSlots,accountLookup) }
                catch(error:TorBoxFailure) {
                    if(error.status in fatalStatuses)throw error
                    CandidateProgress(item.candidate,emptyList(),error.status)
                }
            }
            stopped=batch.targetReached
            batch.fatalFailure?.let { throw TorBoxFailure(it) }
            // No sibling can reserve capacity until every admitted requested-episode chain settles.
            if(!request.configuration.preferences.fastResults) {
                val retained=files.toList()
                val siblings=operations.collect(siblingWork, { outcome ->
                    outcome.value?.let(::accept)
                    false
                }) { progress ->
                    val item=work.first { it.candidate.infoHash==progress.candidate.infoHash }
                    try { resolveLinks(request,secret,revision,item,progress.torrentId!!,progress.matches,retained,linkSlots,false) }
                    catch(error:TorBoxFailure) {
                        if(error.status in fatalStatuses)throw error
                        progress.copy(files=emptyList(),failure=error.status)
                    }
                }
                siblings.fatalFailure?.let { throw TorBoxFailure(it) }
            }
        } catch(error:TorBoxFailure) {
            if(error.status in setOf("INVALID_CREDENTIALS","MISCONFIGURED")) {
                checkCurrent(request,revision);results.invalidate(request);throw error
            }
            if(error.status in setOf("TIMEOUT","CONFIGURATION_CHANGED"))throw error
            failure=StreamStatus.fromUpstream(error.status)
            for(item in work)if(item.candidate.infoHash in pending) {
                pending[item.candidate.infoHash!!]=item.copy(attempts=item.attempts+1,retryAt=clock.now()+delay(item.attempts),reason=error.status)
            }
        }
        checkCurrent(request,revision)
        val now=clock.now()
        val live=files.filter { it.expiresAt>now }.distinctBy { it.identity() }.groupBy { videoId(it.content) }.values.flatMap { rows ->
            val selected=presentation.select(request.video.key.type,request.configuration.preferences,rows.map { it.media to it.resolved() },observe=false)
            rows.filter { row -> selected.any { it.first===row.media } }
        }
        val streams=presented(request,live)
        val complete=pending.isEmpty() && discoveryComplete
        val reason=if(complete)"COMPLETE" else if(stopped)"TARGET_REACHED" else "INCOMPLETE"
        observe(reason);observe("UNRESOLVED_CANDIDATES",pending.size)
        observe("ELIGIBLE_STREAMS",streams.size)
        if(stopped)observe("TARGET_MET")
        if(request.configuration.preferences.fastResults)observe("TARGET_STREAMS",request.configuration.preferences.targetStreams)
        val discoveryAttempts=if(discoveryComplete)0 else (old?.discoveryAttempts?:0)+if(refresh || old==null)1 else 0
        val discoveryRetryAt=if(discoveryComplete)0 else if(!refresh && old!=null)old.discoveryRetryAt else now+delay(discoveryAttempts-1)
        val saved=results.commit(generation, { checkCurrent(request,revision);true }) {
            for((episodeId,rows) in live.groupBy { videoId(it.content) }) {
                checkCurrent(request,revision)
                val episodeContent=rows.first().content
                val targetRequest=PlaybackRequest(VideoRequest.parse(request.video.key.type,episodeId)!!,request.configuration)
                val value=TorBoxSavedResult(episodeContent,rows,pending.values.toList(),candidates,settled.toList(),
                    discoveryComplete,discoveryRetryAt,discoveryAttempts,reason,old?.createdAt?:now,started)
                if(results.save(targetRequest,revision,matcher.cacheVersion,value,now)) {
                    if(episodeContent.episode!=null)count(request,MovieCount.EPISODES_PREPARED,1)
                } else observe("CACHE_WRITE_SUPPRESSED")
            }
            // Prior private files are preference-filtered; recovery lacks earlier unfiltered evidence.
            if(complete && old==null) {
                val evidence=generic.map { it.content to it.media }+live.map { it.content to it.media }
                for((episodeId,rows) in evidence.groupBy { videoId(it.first) }) {
                    checkCurrent(request,revision)
                    val targetRequest=PlaybackRequest(VideoRequest.parse(request.video.key.type,episodeId)!!,request.configuration)
                    caches.session(id,targetRequest,revision,matcher.cacheVersion,policy.linkCacheTtlSeconds)
                        .saveContentIfAbsent(rows.first().first,rows.map { it.second }.distinct())
                }
            }
        }
        if(!saved)observe("CACHE_WRITE_SUPPRESSED")
        return StreamResult(if(streams.isNotEmpty())StreamStatus.FOUND else if(!discoveryComplete)StreamStatus.UNAVAILABLE else failure?:StreamStatus.NOT_FOUND,streams,
            packDerived=live.any { videoId(it.content)==request.video.videoId && it.packDerived })
    }

    private fun resolveCandidate(request:PlaybackRequest,secret:String,revision:String,content:MediaContent,
        pending:TorBoxPending,matcher:ContentMatcher,retained:List<TorBoxSavedFile>,slots:java.util.concurrent.atomic.AtomicInteger,accountLookup:TorBoxAccountLookup):CandidateProgress {
        val candidate=pending.candidate
        checkCurrent(request,revision)
        val torrent=inventory(request,secret,candidate.infoHash!!,revision,accountLookup)
        val matches=matcher.matchFiles(content,candidate,torrent.files).also(telemetry::matchingReport).matchedFiles
        return resolveLinks(request,secret,revision,pending,torrent.id,matches,retained,slots,true)
    }
    private fun resolveLinks(request:PlaybackRequest,secret:String,revision:String,pending:TorBoxPending,
        torrentId:Long,matches:List<MatchedFile>,retained:List<TorBoxSavedFile>,
        slots:java.util.concurrent.atomic.AtomicInteger,requestedOnly:Boolean):CandidateProgress {
        val candidate=pending.candidate
        val selected=matches.groupBy { videoId(it.content) }.flatMap { (episode,rows) ->
            if((episode==request.video.videoId)!=requestedOnly)emptyList() else {
                val eligible=presentation.select(request.video.key.type,request.configuration.preferences,rows.map { it.media to it.file })
                rows.filter { row -> eligible.any { it.first===row.media && it.second===row.file } }
            }
        }
        val missing=selected.filter { row ->
            val fileId=(row.file as TorBoxFile).id
            // Sibling links already prepared on an earlier pass need not be requested again.
            (videoId(row.content)==request.video.videoId || fileId !in pending.completedFileIds) &&
                retained.none { it.media.infoHash==candidate.infoHash && it.fileId==fileId && it.expiresAt>clock.now() }
        }
        val chosen=missing.filter { slots.getAndUpdate { available -> maxOf(0,available-1) }>0 }
        if(chosen.isEmpty())return CandidateProgress(candidate,emptyList(),if(missing.isEmpty())null else "LIMIT",matches,torrentId)
        checkCurrent(request,revision)
        val ids=chosen.map { (it.file as TorBoxFile).id }.distinct()
        val links=measured(TraceStage.TORBOX_LINKS) { api.links(secret,torrentId,ids) }
        val now=clock.now()
        val resolved=chosen.mapNotNull { match ->
            val fileId=(match.file as TorBoxFile).id
            links[fileId]?.let { TorBoxSavedFile(match.content,match.media,torrentId,fileId,it,now,
                now+policy.linkCacheTtlSeconds*1000,match.packDerived) }
        }
        return CandidateProgress(candidate,resolved,if(ids.any { it !in links })"UNAVAILABLE" else if(chosen.size<missing.size)"LIMIT" else null,matches,torrentId)
    }
    private fun inventory(request:PlaybackRequest,secret:String,hash:String,revision:String,accountLookup:TorBoxAccountLookup):TorBoxTorrent {
        val accountIdentity=java.security.MessageDigest.getInstance("SHA-256")
            .digest(secret.toByteArray()).joinToString("") { "%02x".format(it) }
        return attachmentLocks.withLock("$accountIdentity:$hash") { reconcileInventory(request,secret,hash,revision,accountLookup) }
    }
    private fun reconcileInventory(request:PlaybackRequest,secret:String,hash:String,revision:String,accountLookup:TorBoxAccountLookup):TorBoxTorrent {
        val mapping=accounts.get(request,hash)
        telemetry.observeCache("torbox-account-torrent",mapping!=null)
        val id=mapping?.takeIf { it.hash==hash }?.torrentId
        if(id!=null) {
            try { return measured(TraceStage.TORBOX_INVENTORY) { checkCurrent(request,revision);api.inventory(secret,id,hash) } }
            catch(e:TorBoxFailure){if(e.status!="NOT_FOUND")throw e;accounts.remove(request,hash)}
        }
        // Reconcile account state before attaching, including after a previous ambiguous HTTP timeout.
        val existing=measured(TraceStage.TORBOX_INVENTORY) { checkCurrent(request,revision);accountLookup.find(hash) }
        val torrent=existing ?: run {
            val attachedId=try { measured(TraceStage.TORBOX_ATTACH) { checkCurrent(request,revision);api.attachCached(secret,hash) } }
            catch(e:TorBoxFailure){
                if(e.status!="CONFLICT")throw e
                val reconciled=measured(TraceStage.TORBOX_INVENTORY) { checkCurrent(request,revision);api.findExisting(secret,hash) }
                    ?:throw TorBoxFailure("UNAVAILABLE")
                saveMapping(request,hash,reconciled)
                return reconciled
            }
            measured(TraceStage.TORBOX_INVENTORY) { checkCurrent(request,revision);api.inventory(secret,attachedId,hash) }
        }
        saveMapping(request,hash,torrent)
        return torrent
    }
    private fun saveMapping(request:PlaybackRequest,hash:String,torrent:TorBoxTorrent) {
        ProviderDeadline.remainingNanos()
        if(configurations.isCurrent(request.configuration) && !Thread.currentThread().isInterrupted)accounts.save(request,hash,torrent.id)
    }
    private fun observeSuppressedCache() {
        io.opentelemetry.context.Context.current().get(SearchObservation.KEY)?.count("TORBOX_ASSEMBLED_CACHE_SUPPRESSED_INCOMPLETE",1)
    }
    private fun checkCurrent(request:PlaybackRequest,revision:String) {
        ProviderDeadline.remainingNanos()
        if(Thread.currentThread().isInterrupted)throw TorBoxFailure("TIMEOUT")
        if(!configurations.isCurrent(request.configuration) || discovery.revision()!=revision)throw TorBoxFailure("CONFIGURATION_CHANGED")
    }
    private fun videoId(content:MediaContent)=content.episode?.videoId?:content.title.imdbId
    private fun count(request:PlaybackRequest,kind:MovieCount,value:Int)=telemetry.contentCount(request.video.key.type,kind,value)
    private fun <T> measured(stage:TraceStage,action:()->T):T=telemetry.measure(stage) { step ->
        try { action().also { step.outcome("OK") } }catch(e:TorBoxFailure){step.outcome(e.status);throw e}
    }
}
