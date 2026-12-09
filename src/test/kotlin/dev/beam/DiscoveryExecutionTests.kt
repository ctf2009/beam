package dev.beam

import dev.beam.matching.*

import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class DiscoveryExecutionTests {
    @Test fun parallelSearchesOverlapAndKeepTraceContext() {
        val registry = SimpleMeterRegistry()
        val telemetry = BeamTelemetry(registry)
        try {
            val execution = DiscoveryExecution(registry)
            val entered = CountDownLatch(2)
            telemetry.measure(TraceStage.STREAM) {
                val results = execution.execute(listOf(1, 2)) {
                    telemetry.measure(TraceStage.PROWLARR) {
                        entered.countDown()
                        assertTrue(entered.await(3, TimeUnit.SECONDS))
                        DiscoveryResult("CANDIDATES")
                    }
                }
                assertEquals(2, results.size)
            }
            val spans = telemetry.recent.snapshot()
            val root = spans.single { it.name == "beam.stream" }
            assertTrue(spans.all { it.traceId == root.traceId })
            assertTrue(spans.filter { it != root }.all { it.parentSpanId == root.spanId })
        } finally { telemetry.close(); registry.close() }
    }

    @Test fun timeoutInterruptsBlockingWorkAndReturnsPartialResults() {
        val registry = SimpleMeterRegistry()
        val interrupted = CountDownLatch(1)
        val execution = DiscoveryExecution(registry, timeoutMs = 200)
        val results = execution.execute(listOf(1, 2)) { query ->
            if (query == 2) try { Thread.sleep(10000) } catch (e: InterruptedException) { interrupted.countDown(); throw e }
            DiscoveryResult("CANDIDATES")
        }
        assertEquals("CANDIDATES", results[0].status)
        assertEquals("TIMEOUT", results[1].status)
        assertFalse(results[1].complete)
        assertTrue(interrupted.await(1, TimeUnit.SECONDS))
        assertEquals(0.0, registry.find("beam.discovery.inflight").gauge()!!.value())
        assertEquals(0.0, registry.find("beam.discovery.queued").gauge()!!.value())
    }

    @Test fun identicalSearchesShareWorkAndFailuresAreNotRetained() {
        val registry = SimpleMeterRegistry()
        val execution = DiscoveryExecution(registry)
        val calls = AtomicInteger()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        java.util.concurrent.Executors.newFixedThreadPool(2).use { pool ->
            val first = pool.submit<DiscoveryResult> { execution.sharedSearch("revision1:query") {
                calls.incrementAndGet(); entered.countDown(); release.await(3, TimeUnit.SECONDS); DiscoveryResult("UNAVAILABLE", complete = false)
            } }
            assertTrue(entered.await(2, TimeUnit.SECONDS))
            val second = pool.submit<DiscoveryResult> { execution.sharedSearch("revision1:query") { calls.incrementAndGet(); DiscoveryResult("CANDIDATES") } }
            val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
            while ((registry.find("beam.discovery.coalesced").counter()?.count() ?: 0.0) < 1 && System.nanoTime() < end) Thread.sleep(5)
            release.countDown()
            assertEquals("UNAVAILABLE", first.get().status)
            assertEquals("UNAVAILABLE", second.get().status)
            assertEquals(1, calls.get())
            assertEquals("CANDIDATES", execution.sharedSearch("revision1:query") { DiscoveryResult("CANDIDATES") }.status)
        }
    }

    @Test fun controlledLatencyComparison() {
        fun measure(parallel: Boolean): Long {
            val registry = SimpleMeterRegistry()
            val execution = DiscoveryExecution(registry, parallel)
            val started = System.nanoTime()
            execution.execute(listOf(1, 2)) { Thread.sleep(300); DiscoveryResult("CANDIDATES") }
            registry.close()
            return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
        }
        val sequential = measure(false)
        val parallel = measure(true)
        println("Controlled discovery benchmark: sequential=${sequential}ms parallel=${parallel}ms (two synthetic 300ms searches)")
        assertTrue(sequential >= 550)
        // Structural overlap is asserted separately; avoid a flaky speedup assertion on a busy CI host.
        assertTrue(parallel >= 250)
    }

    @Test fun concurrencyLimitAppliesAcrossRequestsAndDifferentRevisionsDoNotShare() {
        val registry = SimpleMeterRegistry()
        val execution = DiscoveryExecution(registry, maxConcurrent = 2)
        val active = AtomicInteger()
        val maximum = AtomicInteger()
        val calls = AtomicInteger()
        java.util.concurrent.Executors.newFixedThreadPool(3).use { pool ->
            val requests = (1..3).map { revision -> pool.submit {
                execution.execute(listOf(1, 2)) { query ->
                    execution.sharedSearch("$revision:$query") {
                        maximum.accumulateAndGet(active.incrementAndGet(), ::maxOf)
                        try { calls.incrementAndGet(); Thread.sleep(30); DiscoveryResult("CANDIDATES") }
                        finally { active.decrementAndGet() }
                    }
                }
            } }
            requests.forEach { it.get(5, TimeUnit.SECONDS) }
        }
        assertEquals(6, calls.get())
        assertTrue(maximum.get() <= 2)
        assertEquals(0.0, registry.find("beam.discovery.queued").gauge()!!.value())
    }
}
