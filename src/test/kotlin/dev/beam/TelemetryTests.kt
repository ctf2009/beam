package dev.beam

import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*
import tools.jackson.databind.json.JsonMapper

class TelemetryTests {
    @Test fun stagesShareOneTraceAndMetricsUseFiniteLabels() {
        val registry=SimpleMeterRegistry();val telemetry=BeamTelemetry(registry)
        try {
            telemetry.measure(TraceStage.STREAM) {
                telemetry.measure(TraceStage.METADATA) { step -> step.outcome("FOUND");step.cacheHit(true) }
                telemetry.measure(TraceStage.DISCOVERY) { step -> step.outcome("CANDIDATES");step.candidates(8);step.mode(SearchMode.GENERIC) }
            }
            val spans=telemetry.recent.snapshot();val root=spans.single { it.name=="beam.stream" }
            assertEquals(3,spans.size)
            assertTrue(spans.all { it.traceId==root.traceId })
            assertTrue(spans.filter { it!=root }.all { it.parentSpanId==root.spanId })
            assertTrue(spans.all { it.durationMs>=0 })
            assertEquals(1,registry.find("beam.stage.duration").tag("stage","beam.stream").timer()!!.count())
        } finally { telemetry.close();registry.close() }
    }
    @Test fun failureDoesNotRecordExceptionMessageAndScopeDoesNotLeak() {
        val registry=SimpleMeterRegistry();val telemetry=BeamTelemetry(registry)
        try {
            assertThrows(IllegalArgumentException::class.java) {
                telemetry.measure(TraceStage.STREAM) { throw IllegalArgumentException("secret-url-and-api-key") }
            }
            telemetry.measure(TraceStage.STREAM) { it.outcome("secret-dynamic-value") }
            val spans=telemetry.recent.snapshot()
            assertEquals(2,spans.map { it.traceId }.distinct().size)
            assertTrue(spans.all { it.parentSpanId=="0000000000000000" })
            val serialized=JsonMapper.builder().build().writeValueAsString(telemetry.snapshot())
            assertFalse(serialized.contains("secret-"));assertTrue(serialized.contains("ERROR"));assertTrue(serialized.contains("OTHER"))
        } finally { telemetry.close();registry.close() }
    }
    @Test fun retainedSpansAreBoundedAndExpiryIsAppliedOnRead() {
        val registry=SimpleMeterRegistry();val telemetry=BeamTelemetry(registry)
        try {
            repeat(1005) { telemetry.measure(TraceStage.STREAM) {} }
            assertEquals(1000,telemetry.recent.snapshot().size)
            val expired=RecentSpanExporter(retentionMs=-1)
            val sdk=io.opentelemetry.sdk.trace.SdkTracerProvider.builder()
                .addSpanProcessor(io.opentelemetry.sdk.trace.export.SimpleSpanProcessor.create(expired)).build()
            try { sdk.get("test").spanBuilder("expired").startSpan().end();assertTrue(expired.snapshot().isEmpty()) }
            finally { sdk.close() }
        } finally { telemetry.close();registry.close() }
    }
    @Test fun concurrentTracesDoNotCrossParentage() {
        val registry=SimpleMeterRegistry();val telemetry=BeamTelemetry(registry)
        try {
            java.util.concurrent.Executors.newFixedThreadPool(4).use { pool ->
                val tasks=(1..20).map { pool.submit { telemetry.measure(TraceStage.STREAM) { telemetry.measure(TraceStage.AUTH) {} } } }
                tasks.forEach { it.get() }
            }
            val spans=telemetry.recent.snapshot()
            assertEquals(20,spans.map { it.traceId }.distinct().size)
            spans.groupBy { it.traceId }.values.forEach { group ->
                assertEquals(2,group.size)
                assertEquals(group.single { it.name=="beam.stream" }.spanId,group.single { it.name=="beam.auth" }.parentSpanId)
            }
        } finally { telemetry.close();registry.close() }
    }
    @Test fun outboundHttpSpansJoinRequestWithoutRecordingUrlsOrHeaders() {
        val registry=SimpleMeterRegistry();val telemetry=BeamTelemetry(registry)
        val server=com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1",0),0)
        server.createContext("/") { exchange ->
            val bytes="[]".toByteArray();exchange.sendResponseHeaders(200,bytes.size.toLong());exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val uri=java.net.URI("http://127.0.0.1:${server.address.port}/secret-path?query=private-title")
            telemetry.measure(TraceStage.STREAM) {
                telemetry.measure(TraceStage.METADATA) { CinemetaHttp(telemetry).get(uri) }
                telemetry.measure(TraceStage.DISCOVERY) { ProwlarrHttpClient(telemetry).get(uri,"private-api-key") }
            }
            val spans=telemetry.recent.snapshot();assertEquals(5,spans.size)
            assertEquals(spans.single { it.name=="beam.metadata.resolve" }.spanId,spans.single { it.name=="beam.cinemeta.http" }.parentSpanId)
            assertEquals(spans.single { it.name=="beam.discovery" }.spanId,spans.single { it.name=="beam.prowlarr.http" }.parentSpanId)
            val text=JsonMapper.builder().build().writeValueAsString(telemetry.snapshot())
            assertFalse(text.contains("secret-path"));assertFalse(text.contains("private-"));assertFalse(text.contains("127.0.0.1"))
        } finally { server.stop(0);telemetry.close();registry.close() }
    }
}
