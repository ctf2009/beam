package dev.beam

import dev.beam.matching.*
import org.springframework.stereotype.Service
import org.springframework.web.bind.annotation.*
import org.springframework.beans.factory.annotation.Value
import jakarta.servlet.http.HttpServletResponse

@RestController
@RequestMapping("/addon")
class AddonController(val configs:Configurations,val mockStreams:MockStreams,val metadata:MetadataResolver,val discovery:DiscoveryService,val telemetry:BeamTelemetry,val playback:PlaybackService,
 private val providers:StreamProviders,private val history:SearchHistory){
    private fun access(key:String,id:String)=configs.addonConfiguration(key,id)
    @GetMapping("/{key}/{id}/manifest.json")
    fun manifest(@PathVariable key:String,@PathVariable id:String,res:HttpServletResponse):Map<String,Any>{
        res.setHeader("Access-Control-Allow-Origin","*")
        val c=access(key,id)
        val providerName=providers.find(c.providerId)?.displayName?:c.providerId
        return mapOf("id" to "org.beam.config."+id,"version" to "0.1.1","name" to "beam — "+c.name,
            "description" to if(playback.enabled && playback.seriesEnabled) "beam: cached $providerName movies and episodes, including supported single-season packs." else if(playback.enabled) "beam: cached $providerName movie streams." else if(playback.seriesEnabled) "beam: cached $providerName episodes, including supported single-season packs." else if(mockStreams.enabled) "beam mock mode: test entries only; no playback or provider calls." else "beam: diagnostic discovery only.",
            "types" to listOf("movie","series"),"resources" to listOf(mapOf("name" to "stream","types" to listOf("movie","series"),"idPrefixes" to listOf("tt"))),
            "catalogs" to emptyList<Any>())
    }
    @GetMapping("/{key}/{id}/stream/{type}/{video}.json")
    fun streams(@PathVariable key:String,@PathVariable id:String,@PathVariable type:String,@PathVariable video:String,res:HttpServletResponse):Map<String,Any> = telemetry.measure(TraceStage.STREAM) { trace ->
        res.setHeader("X-Beam-Trace-Id",trace.traceId)
        res.setHeader("Access-Control-Allow-Origin","*")
        val configuration=telemetry.measure(TraceStage.AUTH) { access(key,id) }
        val request=VideoRequest.parse(type,video)?:reject(404,"NOT_FOUND")
        if(type=="movie" && playback.enabled || type=="series" && playback.seriesEnabled) {
            val result=history.track(PlaybackRequest(request,configuration),trace) { playback.streams(request,configuration) }
            telemetry.contentCount(type,MovieCount.RETURNED,result.streams.size)
            trace.outcome(result.status.name);trace.cacheHit(result.cacheHit)
            res.setHeader(if(type=="movie") "X-Beam-Movie-Status" else "X-Beam-Series-Status",result.status.name)
            res.setHeader("X-Beam-User-Cache",if(result.cacheHit) "HIT" else "MISS")
            return@measure mapOf("streams" to result.streams)
        }
        val resolved=telemetry.measure(TraceStage.METADATA) { step ->
            metadata.resolve(request).also { step.outcome(it.status.name);step.cacheHit(it.cacheHit);telemetry.cacheResult(it.cacheHit) }
        }
        res.setHeader("X-Beam-Metadata-Status",resolved.status.name)
        res.setHeader("X-Beam-Metadata-Cache",if(resolved.cacheHit) "HIT" else "MISS")
        val found=telemetry.measure(TraceStage.DISCOVERY) { step ->
            discovery.discover(request,resolved).also { step.outcome(it.status);step.candidates(it.candidates.size);step.mode(it.mode) }
        }
        trace.outcome(found.status)
        res.setHeader("X-Beam-Discovery-Status",found.status)
        res.setHeader("X-Beam-Discovery-Count",found.candidates.size.toString())
        found.mode?.let { res.setHeader("X-Beam-Discovery-Mode",it.name) }
        res.setHeader("X-Beam-Discovery-Truncated",found.truncated.toString())
        val streams=mockStreams.results(type,video).map { stream ->
            val detail=resolved.title?.let { title ->
                if(type=="movie") title.title else title.title+" · "+video.substringAfter(':').replace(':','/')+
                    (resolved.episode?.title?.let { " · $it" } ?: "")
            } ?: "Metadata: ${resolved.status}"
            stream+("description" to (stream["description"]+"\n"+detail+
                "\nDiscovery: ${found.status} · ${found.candidates.size} candidates"+
                (found.mode?.let { " · $it" } ?: "")+
                (if(found.truncated) " (capped)" else "")+"\nCandidates are not matched or cache-checked."))
        }
        mapOf("streams" to streams)
    }
}

/** Explicit integration fixture. Never represents a provider cache hit. */
@Service
class MockStreams(@Value("\${beam.mock-streams:false}") val enabled:Boolean,
 @Value("\${beam.public-url}") private val publicUrl:String){
    fun results(type:String,video:String):List<Map<String,String>>{
        if(!enabled)return emptyList()
        val label="Test request: $type / $video\nNo playback. Opens beam UI."
        // Stremio aliases title to description; sending both is a duplicate field.
        return listOf(mapOf("name" to "beam MOCK — no playback",
            "description" to label,"externalUrl" to publicUrl.trimEnd('/')+"/"))
    }
}
