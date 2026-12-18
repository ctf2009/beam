package dev.beam

import dev.beam.matching.MatchReport

import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.Timer
import io.opentelemetry.api.common.AttributeKey
import io.opentelemetry.api.common.Attributes
import io.opentelemetry.api.trace.Span
import io.opentelemetry.api.trace.StatusCode
import io.opentelemetry.context.Context
import io.opentelemetry.sdk.OpenTelemetrySdk
import io.opentelemetry.sdk.common.CompletableResultCode
import io.opentelemetry.sdk.resources.Resource
import io.opentelemetry.sdk.trace.SdkTracerProvider
import io.opentelemetry.sdk.trace.data.SpanData
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor
import io.opentelemetry.sdk.trace.export.SpanExporter
import jakarta.annotation.PreDestroy
import jakarta.servlet.http.HttpServletRequest
import org.springframework.stereotype.Component
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.concurrent.TimeUnit

enum class TraceStage(val label: String) {
    PROVIDER_EXECUTION("beam.provider.resolve"), PROVIDER_QUEUE("beam.provider.queue"),
    ANIME_MAPPING("beam.anime.mapping"), STREAM("beam.stream"), AUTH("beam.auth"), METADATA("beam.metadata.resolve"),
    CINEMETA("beam.cinemeta.http"), DISCOVERY("beam.discovery"), PROWLARR("beam.prowlarr.http"),
    PROVIDER_WAIT("beam.premiumize.queue"), PROVIDER_CACHE("beam.premiumize.cache"), PROVIDER_FILES("beam.premiumize.directdl"),
    TORBOX_QUEUE("beam.torbox.queue"), TORBOX_CACHE("beam.torbox.cache"), TORBOX_ATTACH("beam.torbox.attach"),
    TORBOX_INVENTORY("beam.torbox.inventory"), TORBOX_LINKS("beam.torbox.links")
}

enum class MovieCount { CANDIDATES, MISSING_HASH, RELEASE_REJECTED, ELIGIBLE_HASHES, PROVIDER_CACHED,
    FILES_REQUESTED, FILE_REJECTED, PROVIDER_FAILED, VALIDATED_FILES, PREFERENCE_FILTERED, DUPLICATE_OR_CAPPED, EPISODES_PREPARED, RETURNED }

/** Finite labels only. Never attach URLs, query text, user identities, keys or exception messages. */
class TraceStep(private val span: Span) {
    val startedAt=System.currentTimeMillis()
    private val startedNanos=System.nanoTime()
    fun elapsedMs()=(System.nanoTime()-startedNanos)/1e6
    var result="OK"; private set
    fun outcome(value: String) {
        result=if(value in outcomes) value else "OTHER"
        span.setAttribute("beam.outcome",result)
        if(result in errors) span.setStatus(StatusCode.ERROR)
    }
    fun cacheHit(hit: Boolean) { span.setAttribute("beam.cache",if(hit) "HIT" else "MISS") }
    fun candidates(count: Int) { span.setAttribute("beam.candidates",count.coerceIn(0,100).toLong()) }
    fun mode(mode: SearchMode?) { mode?.let { span.setAttribute("beam.search.mode",it.name) } }
    fun fileValidation(accepted:Boolean) { span.setAttribute("beam.file.validation",if(accepted) "ACCEPTED" else "REJECTED") }
    fun httpStatus(status: Int) { span.setAttribute("http.response.status_code",status.coerceIn(100,599).toLong()) }
    val traceId: String get()=span.spanContext.traceId
    companion object {
        private val errors=setOf("ERROR","REJECTED","UNAVAILABLE","TIMEOUT","INVALID_RESPONSE","INVALID_CREDENTIALS","MISCONFIGURED","RATE_LIMITED")
        private val outcomes=errors+setOf("OK","FOUND","NOT_FOUND","EPISODE_NOT_FOUND","CANDIDATES","EMPTY_UNCONFIRMED",
            "NOT_CONFIGURED","DISABLED","METADATA_UNAVAILABLE","INVALID_QUERY","BUSY","CONNECTED","CONFIGURATION_CHANGED",
            "VERIFIED","UNRESOLVED","UNSUPPORTED_TYPE","IDENTITY_MISMATCH","INVALID_ID")
    }
}

data class RecentSpan(val traceId: String,val spanId: String,val parentSpanId: String,val name: String,
    val startedAt: Long,val durationMs: Double,val status: String,val attributes: Map<String,String>)

/** Development storage: bounded ended spans, not durable history or a distributed trace backend. */
class RecentSpanExporter(private val capacity: Int=1000,private val retentionMs: Long=1800000): SpanExporter {
    private val spans=ArrayDeque<RecentSpan>()
    @Synchronized override fun export(batch: Collection<SpanData>): CompletableResultCode {
        for(span in batch) {
            val attrs=mutableMapOf<String,String>()
            span.attributes.forEach { key,value -> attrs[key.key]=value.toString() }
            spans.addLast(RecentSpan(span.traceId,span.spanId,span.parentSpanId,span.name,span.startEpochNanos/1000000,
                (span.endEpochNanos-span.startEpochNanos)/1000000.0,span.status.statusCode.name,attrs))
        }
        prune();return CompletableResultCode.ofSuccess()
    }
    private fun prune() {
        val cutoff=System.currentTimeMillis()-retentionMs
        spans.removeIf { it.startedAt<cutoff }
        while(spans.size>capacity) spans.removeFirst()
    }
    @Synchronized fun snapshot(): List<RecentSpan> { prune();return spans.toList().sortedByDescending { it.startedAt } }
    override fun flush()=CompletableResultCode.ofSuccess()
    override fun shutdown()=CompletableResultCode.ofSuccess()
}

@Component
class BeamTelemetry(private val registry: MeterRegistry) {
    fun matchingReport(report:MatchReport) {
        val reasons=listOfNotNull(report.releaseRejection,report.inventoryRejection)+report.rejectedFiles.map { it.reason }
        for((reason,occurrences) in reasons.groupingBy { it }.eachCount()) {
            registry.counter("beam.matching.rejections","reason",reason.name).increment(occurrences.toDouble())
            Context.current().get(SearchObservation.KEY)?.count("MATCH_"+reason.name,occurrences)
        }
    }
    fun movieCount(stage:MovieCount,count:Int) {
        contentCount("movie",stage,count)
    }
    fun contentCount(type:String,stage:MovieCount,count:Int) {
        val media=if(type=="series") "series" else "movie"
        Span.current().setAttribute("beam.$media."+stage.name.lowercase(java.util.Locale.ROOT),count.coerceAtLeast(0).toLong())
        Context.current().get(SearchObservation.KEY)?.count(stage.name,count)
    }
    fun observeCache(name:String,hit:Boolean) {
        require(name in setOf("metadata","indexer","torrent","user-torrent","torbox-account-torrent","anime-mapping"))
        Context.current().get(SearchObservation.KEY)?.cache(name,hit)
        registry.counter("beam.cache.requests","cache",name,"result",if(hit) "HIT" else "MISS").increment()
    }
    fun observeTitle(title:String) { Context.current().get(SearchObservation.KEY)?.title=title.take(300) }
    private val active=TraceStage.entries.associateWith { stage -> registry.gauge("beam.stage.inflight",listOf(io.micrometer.core.instrument.Tag.of("stage",stage.label)),java.util.concurrent.atomic.AtomicInteger()) }
    val recent=RecentSpanExporter()
    private val provider=SdkTracerProvider.builder()
        .setResource(Resource.create(Attributes.of(AttributeKey.stringKey("service.name"),"beam")))
        .addSpanProcessor(SimpleSpanProcessor.create(recent)).build()
    private val sdk=OpenTelemetrySdk.builder().setTracerProvider(provider).build()
    private val tracer=sdk.getTracer("dev.beam")
    fun <T> measure(stage: TraceStage,action: (TraceStep)->T): T {
        // Stream requests always start locally; do not trust user-supplied trace/baggage context.
        val builder=tracer.spanBuilder(stage.label)
        if(stage==TraceStage.STREAM) builder.setParent(Context.root())
        val span=builder.startSpan();val step=TraceStep(span);val started=System.nanoTime()
        active.getValue(stage).incrementAndGet()
        try { span.makeCurrent().use { return action(step) } }
        catch (error: Exception) {
            if(error is ApiError)step.httpStatus(error.status)
            step.outcome(when(error) { is TorBoxFailure -> error.status;is ApiError -> "REJECTED";is java.net.http.HttpTimeoutException -> "TIMEOUT";else -> "ERROR" })
            throw error
        } finally {
            active.getValue(stage).decrementAndGet()
            span.setAttribute("beam.outcome",step.result)
            Timer.builder("beam.stage.duration").tag("stage",stage.label).tag("outcome",step.result)
                .publishPercentiles(0.5,0.95,0.99).register(registry).record(System.nanoTime()-started,TimeUnit.NANOSECONDS)
            Context.current().get(SearchObservation.KEY)?.stages?.add(SearchStage(stage.label,step.result,(System.nanoTime()-started)/1e6))
            span.end()
        }
    }
    fun cacheResult(hit: Boolean) { observeCache("metadata",hit);registry.counter("beam.metadata.requests","cache",if(hit) "HIT" else "MISS").increment() }
    fun snapshot(): Map<String,Any> = mapOf(
        "retention" to mapOf("maxSpans" to 1000,"maxAgeSeconds" to 1800,"persistent" to false),
        "timers" to registry.find("beam.stage.duration").timers().map { timer -> mapOf(
            "stage" to timer.id.getTag("stage"),"outcome" to timer.id.getTag("outcome"),"count" to timer.count(),
            "meanMs" to timer.mean(TimeUnit.MILLISECONDS),"maxMs" to timer.max(TimeUnit.MILLISECONDS),
            "p50Ms" to percentile(timer,.5), "p95Ms" to percentile(timer,.95), "p99Ms" to percentile(timer,.99)) },
        "cache" to registry.find("beam.metadata.requests").counters().associate { it.id.getTag("cache")!! to it.count() },
        "cacheCounters" to registry.find("beam.cache.requests").counters().map { mapOf("cache" to it.id.getTag("cache"),"result" to it.id.getTag("result"),"count" to it.count()) },
        "discovery" to mapOf("inFlight" to (registry.find("beam.discovery.inflight").gauge()?.value()?:0.0),
            "queued" to (registry.find("beam.discovery.queued").gauge()?.value()?:0.0),
            "coalesced" to (registry.find("beam.discovery.coalesced").counter()?.count()?:0.0)),
        "inFlight" to active.mapKeys { it.key.label }.mapValues { it.value.get() },
        "historyWriteFailures" to (registry.find("beam.history.write.failures").counter()?.count()?:0.0),
        "spans" to recent.snapshot())
    private fun percentile(timer:Timer,p:Double)=timer.takeSnapshot().percentileValues().firstOrNull { kotlin.math.abs(it.percentile()-p)<.001 }?.value(TimeUnit.MILLISECONDS)?:0.0
    @PreDestroy fun close() { sdk.close() }
}

@RestController
@RequestMapping("/api/admin/telemetry")
class TelemetryController(private val auth: AuthController,private val telemetry: BeamTelemetry) {
    @GetMapping fun get(req: HttpServletRequest): Map<String,Any> {
        auth.account(req,"ADMIN");return telemetry.snapshot()
    }
}
