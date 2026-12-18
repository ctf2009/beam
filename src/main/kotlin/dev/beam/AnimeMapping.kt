package dev.beam

import dev.beam.matching.MediaContent
import io.opentelemetry.context.Context
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import tools.jackson.databind.json.JsonMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.Semaphore

/** Source facts are not yet a mapping to a Cinemeta episode. */
data class AnimeEpisodeFact(val tvdbId:Long,val absoluteNumber:Int,val airDate:String)
data class AnimeMappingSnapshot(val imdbId:String,val source:String,val fetchedAt:Long,
    val episodes:List<AnimeEpisodeFact>,val aliases:List<String> = emptyList(),val status:String="FOUND")
data class VerifiedAnimeEpisode(val videoId:String,val tvdbId:Long,val absoluteNumber:Int,
    val airDate:String,val source:String,val verifiedAt:Long,val aliases:List<String> = emptyList())
interface AnimeMappingAdapter { fun fetch(imdbId:String):AnimeMappingSnapshot }
fun interface AnimeMappingHttp { fun get(uri:URI):MetadataHttpResponse }
@Component
class AnimeMappingHttpClient:AnimeMappingHttp {
    private val client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).followRedirects(HttpClient.Redirect.NEVER).build()
    override fun get(uri:URI):MetadataHttpResponse {
        val request=HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(4))
            .header("User-Agent","beam/0.1 (anime metadata lookup)").header("Accept","application/json").GET().build()
        val response=client.send(request,HttpResponse.BodyHandler { LimitedBody(4*1024*1024) })
        return MetadataHttpResponse(response.statusCode(),response.body())
    }
}
@Component
class AniZipMappingAdapter(private val http:AnimeMappingHttp):AnimeMappingAdapter {
    private val mapper=JsonMapper.builder().build()
    override fun fetch(imdbId:String):AnimeMappingSnapshot {
        val source="https://api.ani.zip/mappings?imdb_id=$imdbId"
        fun empty(status:String)=AnimeMappingSnapshot(imdbId,source,System.currentTimeMillis(),emptyList(),status=status)
        if(!imdbId.matches(Regex("tt[0-9]{7,10}")))return empty("INVALID_ID")
        try {
            val response=http.get(URI.create(source))
            if(response.status==404)return empty("NOT_FOUND")
            if(response.status!=200)return empty(if(response.status==429)"RATE_LIMITED" else "UNAVAILABLE")
            val root=mapper.readTree(response.bytes)
            if(root.path("mappings").path("imdb_id").asText("")!=imdbId)return empty("IDENTITY_MISMATCH")
            if(root.path("mappings").path("type").asText("") !in setOf("TV","ONA","OVA"))return empty("UNSUPPORTED_TYPE")
            val rows=root.path("episodes")
            if(!rows.isObject || rows.size()>10000)return empty("INVALID_RESPONSE")
            val facts=rows.properties().mapNotNull { entry ->
                val row=entry.value
                // Specials and ambiguous episode labels must not become regular absolute episodes.
                if(!entry.key.matches(Regex("[1-9][0-9]{0,5}")))return@mapNotNull null
                val id=row.path("tvdbId").takeIf { it.isIntegralNumber && it.canConvertToLong() }?.asLong()?.takeIf { it>0 }?:return@mapNotNull null
                val absolute=row.path("absoluteEpisodeNumber").takeIf { it.isIntegralNumber && it.canConvertToInt() }?.asInt()?.takeIf { it in 1..999999 }?:return@mapNotNull null
                val date=row.path("airDate").asText("")
                if(runCatching { java.time.LocalDate.parse(date) }.isFailure)return@mapNotNull null
                AnimeEpisodeFact(id,absolute,date)
            }
            val aliases=root.path("titles").properties().map { it.value.asText("") }
                .filter { it.length in 1..300 && it.none(Char::isISOControl) }.distinct().take(12)
            return AnimeMappingSnapshot(imdbId,source,System.currentTimeMillis(),facts,aliases)
        } catch(interrupted:InterruptedException) { Thread.currentThread().interrupt();throw interrupted }
        catch(_:Exception) { return empty("UNAVAILABLE") }
    }
}

/** A credential-free shared snapshot; a source failure never prevents normal discovery. */
@Component
class AnimeMappingResolver(private val adapter:AnimeMappingAdapter,private val cache:ContentCache,
    private val telemetry:BeamTelemetry,@Value("\${beam.anime.mapping-enabled:true}") private val enabled:Boolean=true) {
    private val slots=Semaphore(2)
    fun enrich(content:MediaContent):MediaContent {
        if(!enabled || content.episode==null || content.episode.season==0)return content
        return telemetry.measure(TraceStage.ANIME_MAPPING) { step ->
            val key="beam:anime-mapping:anizip:${content.title.imdbId}"
            val existing=cache.get(key,AnimeMappingSnapshot::class.java,"anizip-v1")
            telemetry.observeCache("anime-mapping",existing!=null);step.cacheHit(existing!=null)
            val snapshot=existing?:run {
                if(!slots.tryAcquire()) { step.outcome("BUSY");return@measure content }
                try {
                    cache.get(key,AnimeMappingSnapshot::class.java,"anizip-v1")?:adapter.fetch(content.title.imdbId).also {
                        cache.put(key,it,when(it.status) { "FOUND"->86400;"NOT_FOUND","UNSUPPORTED_TYPE"->21600;else->60 },"anizip-v1")
                    }
                } finally { slots.release() }
            }
            if(snapshot.status!="FOUND") { step.outcome(snapshot.status);return@measure content }
            val mappings=verify(content,snapshot)
            val requested=mappings.any { it.videoId==content.episode.videoId }
            step.outcome(if(requested)"VERIFIED" else "UNRESOLVED")
            Context.current().get(SearchObservation.KEY)?.count("ANIME_VERIFIED_EPISODES",mappings.size)
            content.copy(animeMappings=mappings)
        }
    }
    companion object {
        fun verify(content:MediaContent,snapshot:AnimeMappingSnapshot):List<VerifiedAnimeEpisode> {
            if(snapshot.status!="FOUND" || snapshot.imdbId!=content.title.imdbId)return emptyList()
            val byId=snapshot.episodes.groupBy { it.tvdbId }
            val byNumber=snapshot.episodes.groupBy { it.absoluteNumber }
            val episodes=(content.seasonEpisodes+listOfNotNull(content.episode)).distinctBy { it.videoId }
            return episodes.mapNotNull { episode ->
                if(episode.seriesImdbId!=snapshot.imdbId || episode.season<=0 || episode.tvdbId==null)return@mapNotNull null
                val fact=byId[episode.tvdbId]?.singleOrNull()?:return@mapNotNull null
                if(byNumber[fact.absoluteNumber]?.size!=1 || episode.releasedAt?.take(10)!=fact.airDate)return@mapNotNull null
                VerifiedAnimeEpisode(episode.videoId,fact.tvdbId,fact.absoluteNumber,fact.airDate,snapshot.source,
                    System.currentTimeMillis(),snapshot.aliases)
            }.filter { mapping -> episodes.count { it.tvdbId==mapping.tvdbId }==1 }
        }
    }
}
