package dev.beam

import dev.beam.matching.*

import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.ByteBuffer
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.Flow

data class MetadataHttpResponse(val status: Int, val bytes: ByteArray, val location: String? = null, val retryAfter: String? = null)
fun interface MetadataHttp { fun get(uri: URI): MetadataHttpResponse }

@Component
class CinemetaHttp(private val telemetry: BeamTelemetry?): MetadataHttp {
    private val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
        .followRedirects(HttpClient.Redirect.NEVER).build()
    override fun get(uri: URI): MetadataHttpResponse {
        return telemetry?.measure(TraceStage.CINEMETA) { step ->
            fetchCinemeta(uri, ::send).also { step.httpStatus(it.status);if(it.status!=200)step.outcome("UNAVAILABLE") }
        } ?: fetchCinemeta(uri, ::send)
    }
    private fun send(uri: URI): MetadataHttpResponse {
        val request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10))
            .header("Accept", "application/json").GET().build()
        val response = client.send(request, HttpResponse.BodyHandler { LimitedBody(4 * 1024 * 1024) })
        return MetadataHttpResponse(response.statusCode(), response.body(), response.headers().firstValue("Location").orElse(null))
    }
}

/** Follow only the metadata service's known HTTPS hosts, never arbitrary redirect destinations. */
internal fun fetchCinemeta(initial: URI, send: (URI) -> MetadataHttpResponse): MetadataHttpResponse {
    fun allowed(uri: URI) = uri.scheme == "https" &&
        uri.host in setOf("v3-cinemeta.strem.io", "cinemeta-live.strem.io") &&
        uri.userInfo == null && uri.port in setOf(-1, 443) && uri.fragment == null
    var uri = initial
    val visited = mutableSetOf<URI>()
    repeat(4) { // Initial request plus at most three redirects.
        // The adapter supplies the initial URI; apply the destination policy to redirects.
        require(visited.add(uri)) { "Metadata redirect loop" }
        val response = send(uri)
        if(response.status !in setOf(301, 302, 303, 307, 308)) return response
        uri = uri.resolve(response.location ?: error("Missing metadata redirect location"))
        require(allowed(uri)) { "Invalid metadata redirect destination" }
    }
    error("Too many metadata redirects")
}

/** Bound memory while receiving, rather than after buffering an untrusted response. */
internal class LimitedBody(private val limit: Int): HttpResponse.BodySubscriber<ByteArray> {
    private val result = CompletableFuture<ByteArray>()
    private val output = ByteArrayOutputStream()
    private lateinit var subscription: Flow.Subscription
    override fun getBody(): CompletionStage<ByteArray> = result
    override fun onSubscribe(value: Flow.Subscription) { subscription = value; value.request(1) }
    override fun onNext(items: List<ByteBuffer>) {
        for (item in items) {
            if (item.remaining() > limit - output.size()) {
                subscription.cancel(); result.completeExceptionally(IllegalArgumentException("Metadata response too large")); return
            }
            val bytes = ByteArray(item.remaining()); item.get(bytes); output.write(bytes)
        }
        subscription.request(1)
    }
    override fun onError(error: Throwable) { result.completeExceptionally(error) }
    override fun onComplete() { result.complete(output.toByteArray()) }
}

@Component
class CinemetaAdapter(private val http: MetadataHttp): MetadataAdapter {
    override val source = "CINEMETA"
    private val mapper = JsonMapper.builder().build()
    override fun fetch(key: MetadataKey): MetadataFetch {
        if (key.type !in setOf("movie", "series") || !Regex("tt[0-9]{7,10}").matches(key.imdbId))
            return MetadataFetch.Failed(MetadataFailure.INVALID_RESPONSE)
        return try {
            val response = http.get(URI.create("https://v3-cinemeta.strem.io/meta/${key.type}/${key.imdbId}.json"))
            when (response.status) {
                200 -> parse(key, response.bytes)
                404 -> MetadataFetch.Failed(MetadataFailure.NOT_FOUND)
                429 -> MetadataFetch.Failed(MetadataFailure.RATE_LIMITED)
                401, 403 -> MetadataFetch.Failed(MetadataFailure.MISCONFIGURED)
                else -> MetadataFetch.Failed(MetadataFailure.UNAVAILABLE)
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            MetadataFetch.Failed(MetadataFailure.UNAVAILABLE)
        } catch (_: Exception) { MetadataFetch.Failed(MetadataFailure.UNAVAILABLE) }
    }

    internal fun parse(key: MetadataKey, bytes: ByteArray): MetadataFetch = try {
        val meta = mapper.readTree(bytes).path("meta")
        require(meta.isObject && meta.path("id").asText() == key.imdbId && meta.path("type").asText() == key.type)
        val imdb = text(meta.path("imdb_id"))
        require(imdb == null || imdb == key.imdbId)
        val title = text(meta.path("name")) ?: error("Missing title")
        val years = years(text(meta.path("year"))) ?: years(text(meta.path("releaseInfo")))
        val parent = TitleMetadata(key.imdbId, key.type, title, years?.first, years?.second, source, key.imdbId)
        val episodes = if (key.type == "series") {
            // Missing/malformed videos must never replace a previously complete snapshot.
            require(meta.path("videos").isArray)
            val videos = meta.path("videos")
            (0 until videos.size()).map { index ->
                val video = videos[index]
                require(video.path("season").isIntegralNumber && video.path("episode").isIntegralNumber)
                val season = video.path("season").asInt(-1); val episode = video.path("episode").asInt(-1)
                require(season in 0..999999 && episode in 0..999999)
                val id = "${key.imdbId}:$season:$episode"
                require(video.path("id").asText() == id)
                val released = text(video.path("released"))?.let { runCatching { Instant.parse(it).toString() }.getOrNull() }
                EpisodeMetadata(id, key.imdbId, season, episode, text(video.path("name")), released,
                    video.path("tvdb_id").takeIf { it.isIntegralNumber && it.canConvertToLong() }?.asLong()?.takeIf { it>0 })
            }.also { require(it.map(EpisodeMetadata::videoId).distinct().size == it.size) }
        } else emptyList()
        MetadataFetch.Found(MetadataSnapshot(parent, episodes))
    } catch (_: Exception) { MetadataFetch.Failed(MetadataFailure.INVALID_RESPONSE) }

    private fun text(node: JsonNode): String? = if (node.isString) node.asText().trim().takeIf { it.isNotEmpty() } else null
    private fun years(raw: String?): Pair<Int, Int?>? {
        val match = raw?.let { Regex("^(\\d{4})(?:\\s*[-–]\\s*(\\d{4})?)?$").matchEntire(it) } ?: return null
        val start = match.groupValues[1].toInt()
        val end = match.groupValues[2].toIntOrNull()
        if (start !in 1800..2999 || (end != null && end !in start..2999)) return null
        return start to end
    }
}
