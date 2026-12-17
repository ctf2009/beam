package dev.beam

import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.opentelemetry.context.Context
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicInteger

class TorBoxOperationsTests {
    @Test fun credentialGateIsSharedAcrossBatchesAndReleasedAfterFailure() {
        BeamTelemetry(SimpleMeterRegistry()).useTelemetry { telemetry ->
            val operations=TorBoxOperations(telemetry)
            val entered=CountDownLatch(3)
            val release=CountDownLatch(1)
            val active=AtomicInteger();val peak=AtomicInteger()
            Executors.newVirtualThreadPerTaskExecutor().use { pool ->
                val calls=(1..6).map { pool.submit<Int> {
                    operations.http("shared-key") {
                        val n=active.incrementAndGet();peak.accumulateAndGet(n,::maxOf)
                        try { entered.countDown();assertTrue(release.await(3,TimeUnit.SECONDS));n }
                        finally { active.decrementAndGet() }
                    }
                } }
                assertTrue(entered.await(3,TimeUnit.SECONDS));assertEquals(3,active.get())
                // Another token progresses while the first token's permits are occupied.
                assertEquals(7,operations.http("other-key") { 7 })
                release.countDown();calls.forEach { it.get(3,TimeUnit.SECONDS) }
                assertEquals(3,peak.get());assertEquals(0,active.get())
            }
            assertThrows(IllegalStateException::class.java) { operations.http("shared-key") { error("fixture") } }
            assertEquals(9,operations.http("shared-key") { 9 })
        }
    }

    @Test fun candidateWorkersOverlapButReturnOriginalOrderAndPropagateHistory() {
        BeamTelemetry(SimpleMeterRegistry()).useTelemetry { telemetry ->
            val operations=TorBoxOperations(telemetry)
            val barrier=CyclicBarrier(3)
            val observation=SearchObservation()
            val result=Context.current().with(SearchObservation.KEY,observation).makeCurrent().use {
                operations.map(listOf(0,1,2)) { index ->
                    assertSame(observation,Context.current().get(SearchObservation.KEY))
                    barrier.await(3,TimeUnit.SECONDS)
                    Thread.sleep((2-index)*20L)
                    index
                }
            }
            assertEquals(listOf(0,1,2),result.outcomes.map { it.value })
            assertNull(result.fatalFailure)
        }
    }

    @Test fun fatalFailureCancelsSiblingsAndDoesNotScheduleRemainingCandidates() {
        BeamTelemetry(SimpleMeterRegistry()).useTelemetry { telemetry ->
            val operations=TorBoxOperations(telemetry)
            val started=AtomicInteger();val exited=AtomicInteger();val barrier=CyclicBarrier(3)
            val result=operations.map((0..10).toList()) { index ->
                started.incrementAndGet()
                try {
                    barrier.await(3,TimeUnit.SECONDS)
                    if(index==0)throw TorBoxFailure("RATE_LIMITED")
                    Thread.sleep(10000)
                    index
                } finally { exited.incrementAndGet() }
            }
            assertEquals("RATE_LIMITED",result.fatalFailure)
            assertEquals(3,started.get());assertEquals(3,exited.get())
            assertEquals(1,result.outcomes.size)
            assertEquals(1,operations.http("key") { 1 })
        }
    }

    @Test fun cancellingParentInterruptsBlockingChildrenBeforeReturning() {
        BeamTelemetry(SimpleMeterRegistry()).useTelemetry { telemetry ->
            val operations=TorBoxOperations(telemetry)
            val entered=CountDownLatch(3);val exited=CountDownLatch(3)
            Executors.newVirtualThreadPerTaskExecutor().use { pool ->
                val task=pool.submit { operations.map(listOf(1,2,3)) {
                    try { entered.countDown();Thread.sleep(10000) } finally { exited.countDown() }
                } }
                assertTrue(entered.await(3,TimeUnit.SECONDS));task.cancel(true)
                assertTrue(exited.await(3,TimeUnit.SECONDS))
            }
        }
    }

    @Test fun deadlineBoundsPermitWaitingAndHttpTimeoutAndPreservesPermits() {
        BeamTelemetry(SimpleMeterRegistry()).useTelemetry { telemetry ->
            val operations=TorBoxOperations(telemetry,1)
            val entered=CountDownLatch(1);val release=CountDownLatch(1)
            Executors.newVirtualThreadPerTaskExecutor().use { pool ->
                val holder=pool.submit { operations.http("key") { entered.countDown();release.await(3,TimeUnit.SECONDS) } }
                assertTrue(entered.await(3,TimeUnit.SECONDS))
                try {
                    Context.current().with(ProviderDeadline.KEY,System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(100)).makeCurrent().use {
                        assertTrue(ProviderDeadline.httpTimeout().toMillis()<=100)
                        assertEquals("TIMEOUT",assertThrows(TorBoxFailure::class.java) { operations.http("key") { fail("must not send") } }.status)
                    }
                } finally { release.countDown() }
                holder.get(3,TimeUnit.SECONDS)
            }
            assertEquals(1,operations.http("key") { 1 })
        }
    }

    @Test fun ordinaryFailureDoesNotCancelIndependentCandidates() {
        BeamTelemetry(SimpleMeterRegistry()).useTelemetry { telemetry ->
            val result=TorBoxOperations(telemetry).map(listOf(0,1,2)) {
                if(it==1)throw TorBoxFailure("UNAVAILABLE")
                it
            }
            assertNull(result.fatalFailure)
            assertEquals(listOf(0,null,2),result.outcomes.map { it.value })
            assertEquals("UNAVAILABLE",result.outcomes[1].failure)
        }
    }

    @Test fun controlledSequentialAndParallelFixturesReturnIdenticalResults() {
        BeamTelemetry(SimpleMeterRegistry()).useTelemetry { telemetry ->
            fun sample(limit:Int):List<Double> {
                val operations=TorBoxOperations(telemetry,limit)
                return (1..5).map {
                    val started=System.nanoTime()
                    val result=operations.map((0..5).toList()) { index ->
                        operations.http("fixture-token") { Thread.sleep(100);index }
                    }
                    assertEquals((0..5).toList(),result.outcomes.map { it.value })
                    assertNull(result.fatalFailure)
                    (System.nanoTime()-started)/1e6
                }.sorted()
            }
            val sequential=sample(1);val parallel=sample(3)
            println("TORBOX_SYNTHETIC six 100ms calls, five runs: concurrency=1 median=${sequential[2]}ms p95=${sequential[4]}ms; concurrency=3 median=${parallel[2]}ms p95=${parallel[4]}ms")
            // Latch/barrier tests prove overlap independently; timings are evidence, not a flaky speed threshold.
        }
    }

    private fun BeamTelemetry.useTelemetry(action:(BeamTelemetry)->Unit) { try { action(this) } finally { close() } }
}
