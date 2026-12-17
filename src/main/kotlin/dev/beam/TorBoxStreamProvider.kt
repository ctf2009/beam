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
    private val telemetry:BeamTelemetry,private val operations:TorBoxOperations):StreamProvider {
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
    private data class CandidateFiles(val torrent:TorBoxTorrent,val matches:List<MatchedFile>)
    private fun resolveRequest(request:PlaybackRequest,secret:String,revision:String):StreamResult {
        val matcher=matchers.forRequest(request.video)?:return StreamResult(StreamStatus.NOT_FOUND)
        val cache=caches.session(id,request,revision,matcher.cacheVersion,policy.linkCacheTtlSeconds)
        val existing=cache.streamEntry();telemetry.observeCache("user-torrent",existing!=null)
        if(existing!=null)return StreamResult(StreamStatus.FOUND,existing.streams,true,existing.packDerived)
        val shared=cache.content();telemetry.observeCache("torrent",shared!=null)
        val found=if(shared!=null)ContentCandidates("CANDIDATES",MediaContent(shared.title,shared.episode,shared.seasonEpisodes),
            shared.candidates.map { ReleaseCandidate("torrent-cache",null,it.releaseTitle,null,it.infoHash,it.evidence) })
            else discovery.discover(request.video)
        if(found.status!="CANDIDATES")return StreamResult(StreamStatus.fromUpstream(found.status))
        val content=found.content?.takeIf { it.matches(request.video) }?:return StreamResult(StreamStatus.METADATA_UNAVAILABLE)
        telemetry.observeTitle(content.title.title)
        val withHash=found.candidates.filter { it.infoHash!=null }
        val accepted=withHash.filter { matcher.releaseDecision(content,it).accepted }
        val eligible=accepted.distinctBy { it.infoHash }.take(100)
        count(request,MovieCount.CANDIDATES,found.candidates.size)
        count(request,MovieCount.MISSING_HASH,found.candidates.size-withHash.size)
        count(request,MovieCount.RELEASE_REJECTED,withHash.size-accepted.size)
        count(request,MovieCount.ELIGIBLE_HASHES,eligible.size)
        if(eligible.isEmpty())return StreamResult(StreamStatus.NOT_FOUND)
        val available=measured(TraceStage.TORBOX_CACHE) { api.cached(secret,eligible.map { it.infoHash!! }) }
        val cached=eligible.filter { it.infoHash in available }
        count(request,MovieCount.PROVIDER_CACHED,cached.size)
        var complete=found.complete
        var failure:StreamStatus?=null
        val inventoryBatch=operations.map(cached.take(20)) { candidate ->
            checkCurrent(request,revision)
            val torrent=inventory(request,secret,candidate.infoHash!!,revision)
            val matches=matcher.matchFiles(content,candidate,torrent.files).also(telemetry::matchingReport).matchedFiles
            if(matches.isEmpty())count(request,MovieCount.FILE_REJECTED,1)
            CandidateFiles(torrent,matches)
        }
        val candidates=inventoryBatch.outcomes.mapNotNull { it.value }
        for(outcome in inventoryBatch.outcomes) outcome.failure?.let {
            complete=false;failure=StreamStatus.fromUpstream(it)
            count(request,MovieCount.PROVIDER_FAILED,1)
        }
        inventoryBatch.fatalFailure?.let {
            observeSuppressedCache()
            throw TorBoxFailure(it)
        }
        count(request,MovieCount.FILES_REQUESTED,candidates.size)
        val matches=candidates.flatMap { it.matches }
        count(request,MovieCount.VALIDATED_FILES,matches.size)
        val grouped=matches.groupBy { videoId(it.content) }
        val selected=grouped.entries.sortedBy { if(it.key==request.video.videoId)0 else 1 }.flatMap { (_,rows)->
            val pairs=presentation.select(request.video.key.type,request.configuration.preferences,rows.map { it.media to it.file })
            rows.filter { match -> pairs.any { it.first===match.media && it.second===match.file } }
        }
        // Bound link fan-out for packs; do not pretend a truncated assembly is complete.
        if(selected.size>100)complete=false
        val selectedFiles=selected.take(100).map { it.file }.toSet()
        val resolved=mutableMapOf<FileDescriptor,ProviderFile>()
        val linkBatch=operations.map(candidates.filter { candidate -> candidate.torrent.files.any { it in selectedFiles } }) { candidate ->
            val files=candidate.torrent.files.filter { it in selectedFiles }
            checkCurrent(request,revision)
            val links=measured(TraceStage.TORBOX_LINKS) { api.links(secret,candidate.torrent.id,files.map { it.id }) }
            files to links
        }
        for(outcome in linkBatch.outcomes) {
            if(outcome.failure!=null) {
                complete=false;failure=StreamStatus.fromUpstream(outcome.failure)
                count(request,MovieCount.PROVIDER_FAILED,1)
                continue
            }
            val (files,links)=outcome.value!!
            if(links.size!=files.size){complete=false;failure=StreamStatus.UNAVAILABLE}
            for(file in files)links[file.id]?.let { resolved[file]=ProviderFile(file.path,file.size,it) }
        }
        linkBatch.fatalFailure?.let { complete=false;failure=StreamStatus.fromUpstream(it) }
        if(!complete)observeSuppressedCache()
        checkCurrent(request,revision)
        var streams=emptyList<PlayableStream>();var packDerived=false
        for((videoId,rows) in grouped) {
            checkCurrent(request,revision)
            val episodeContent=rows.first().content
            val chosen=selected.filter { videoId(it.content)==videoId && it.file in resolved }
            val presented=presentation.format(episodeContent,chosen.map { it.media to resolved.getValue(it.file) })
            if(videoId==request.video.videoId){streams=presented;packDerived=chosen.any { it.packDerived }}
            if(complete) {
                val video=VideoRequest.parse(request.video.key.type,videoId)?:continue
                val target=caches.session(id,PlaybackRequest(video,request.configuration),revision,matcher.cacheVersion,policy.linkCacheTtlSeconds)
                target.saveContentIfAbsent(episodeContent,rows.map { it.media })
                checkCurrent(request,revision)
                if(target.saveStreamsIfAbsent(presented,chosen.any { it.packDerived }) && episodeContent.episode!=null)count(request,MovieCount.EPISODES_PREPARED,1)
            }
        }
        return StreamResult(if(streams.isNotEmpty())StreamStatus.FOUND else failure?:StreamStatus.NOT_FOUND,streams,packDerived=packDerived)
    }
    private fun inventory(request:PlaybackRequest,secret:String,hash:String,revision:String):TorBoxTorrent {
        val accountIdentity=java.security.MessageDigest.getInstance("SHA-256")
            .digest(secret.toByteArray()).joinToString("") { "%02x".format(it) }
        return attachmentLocks.withLock("$accountIdentity:$hash") { reconcileInventory(request,secret,hash,revision) }
    }
    private fun reconcileInventory(request:PlaybackRequest,secret:String,hash:String,revision:String):TorBoxTorrent {
        val mapping=accounts.get(request,hash)
        telemetry.observeCache("torbox-account-torrent",mapping!=null)
        val id=mapping?.takeIf { it.hash==hash }?.torrentId
        if(id!=null) {
            try { return measured(TraceStage.TORBOX_INVENTORY) { checkCurrent(request,revision);api.inventory(secret,id,hash) } }
            catch(e:TorBoxFailure){if(e.status!="NOT_FOUND")throw e;accounts.remove(request,hash)}
        }
        // Reconcile account state before attaching, including after a previous ambiguous HTTP timeout.
        val existing=measured(TraceStage.TORBOX_INVENTORY) { checkCurrent(request,revision);api.findExisting(secret,hash) }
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
