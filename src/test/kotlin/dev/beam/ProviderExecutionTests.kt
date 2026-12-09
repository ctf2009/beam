package dev.beam

import io.opentelemetry.context.Context
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicInteger

class ProviderExecutionTests {
    private fun identity(video:String="tt1:1:1",owner:String="user",revision:Long=1)=
        ProviderRequestIdentity("premiumize",owner,"config",revision,"series",video,"discovery-v1")
    private fun fixture(test:(ProviderExecution,BeamTelemetry)->Unit) {
        val registry=SimpleMeterRegistry();val telemetry=BeamTelemetry(registry)
        ProviderExecution(2,telemetry,1500,8).use { execution ->
            try { test(execution,telemetry) } finally { telemetry.close();registry.close() }
        }
    }
    @Test fun distinctEpisodesOverlapAndTraceQueueTime()=fixture { execution,telemetry ->
        val entered=CountDownLatch(2)
        Executors.newVirtualThreadPerTaskExecutor().use { callers ->
            val results=listOf("tt1:1:1","tt1:1:2").map { id -> callers.submit<StreamResult> {
                execution.resolve(identity(id)) { entered.countDown();assertTrue(entered.await(1,TimeUnit.SECONDS));StreamResult(StreamStatus.FOUND) }
            } }
            results.forEach { assertEquals(StreamStatus.FOUND,it.get(2,TimeUnit.SECONDS).status) }
        }
        assertEquals(2,telemetry.recent.snapshot().count { it.name=="beam.provider.queue" })
    }
    @Test fun identicalRequestsSharePrivateResultWhileOtherOwnersAndRevisionsDoNot()=fixture { execution,_ ->
        val calls=AtomicInteger();val entered=CountDownLatch(1);val release=CountDownLatch(1)
        val result=StreamResult(StreamStatus.FOUND)
        Executors.newVirtualThreadPerTaskExecutor().use { callers ->
            val first=callers.submit<StreamResult> { execution.resolve(identity()) { calls.incrementAndGet();entered.countDown();release.await();result } }
            assertTrue(entered.await(1,TimeUnit.SECONDS))
            val observation=SearchObservation()
            val second=callers.submit<StreamResult> { Context.current().with(SearchObservation.KEY,observation).makeCurrent().use {
                execution.resolve(identity()) { calls.incrementAndGet();result }
            } }
            // A distinct identity can finish while the original remains blocked.
            assertEquals(StreamStatus.NOT_FOUND,execution.resolve(identity(owner="other")) { StreamResult(StreamStatus.NOT_FOUND) }.status)
            assertEquals(StreamStatus.DISABLED,execution.resolve(identity(revision=2)) { StreamResult(StreamStatus.DISABLED) }.status)
            val deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(1)
            while(observation.counts["COALESCED_PROVIDER_REQUESTS"]!=1 && System.nanoTime()<deadline)Thread.yield()
            assertEquals(1,observation.counts["COALESCED_PROVIDER_REQUESTS"])
            release.countDown()
            assertSame(result,first.get());assertSame(result,second.get());assertEquals(1,calls.get())
        }
    }
    @Test fun timedOutWorkIsInterruptedAndFailureIsRetryable() {
        val registry=SimpleMeterRegistry();val telemetry=BeamTelemetry(registry)
        try { ProviderExecution(1,telemetry,100,2).use { execution ->
            val interrupted=CountDownLatch(1)
            val result=execution.resolve(identity()) { try { CountDownLatch(1).await() } catch(e:InterruptedException){interrupted.countDown();throw e};StreamResult(StreamStatus.FOUND) }
            assertEquals(StreamStatus.TIMEOUT,result.status);assertTrue(interrupted.await(1,TimeUnit.SECONDS))
            assertEquals(StreamStatus.UNAVAILABLE,execution.resolve(identity()) { error("synthetic") }.status)
            assertEquals(StreamStatus.FOUND,execution.resolve(identity()) { StreamResult(StreamStatus.FOUND) }.status)
        } }finally { telemetry.close();registry.close() }
    }
    @Test fun cancellingOneWaiterDoesNotCancelSharedWork()=fixture { execution,_ ->
        val entered=CountDownLatch(1);val release=CountDownLatch(1);val observation=SearchObservation()
        val first=Thread.ofVirtual().start { execution.resolve(identity()) { entered.countDown();release.await();StreamResult(StreamStatus.FOUND) } }
        assertTrue(entered.await(1,TimeUnit.SECONDS))
        Executors.newVirtualThreadPerTaskExecutor().use { pool ->
            val second=pool.submit<StreamResult> { Context.current().with(SearchObservation.KEY,observation).makeCurrent().use {
                execution.resolve(identity()) { error("must share") }
            } }
            val deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(1)
            while(observation.counts["COALESCED_PROVIDER_REQUESTS"]!=1 && System.nanoTime()<deadline)Thread.yield()
            assertEquals(1,observation.counts["COALESCED_PROVIDER_REQUESTS"])
            first.interrupt();first.join(1000)
            release.countDown();assertEquals(StreamStatus.FOUND,second.get().status)
        }
    }
    @Test fun capacityRejectsExcessWorkAndRunningWorkTimesOut() {
        val registry=SimpleMeterRegistry();val telemetry=BeamTelemetry(registry)
        try { ProviderExecution(1,telemetry,200,1).use { execution ->
            val entered=CountDownLatch(1)
            Executors.newVirtualThreadPerTaskExecutor().use { pool ->
                val first=pool.submit<StreamResult> { execution.resolve(identity()) { entered.countDown();CountDownLatch(1).await();StreamResult(StreamStatus.FOUND) } }
                assertTrue(entered.await(1,TimeUnit.SECONDS))
                assertEquals(StreamStatus.BUSY,execution.resolve(identity("tt1:1:2")) { error("capacity exceeded") }.status)
                assertEquals(StreamStatus.TIMEOUT,first.get().status)
            }
        } }finally { telemetry.close();registry.close() }
    }
    @Test fun exactAttachmentKeysDoNotHaveStripedHashCollisions() {
        val locks=KeyedOperationLocks();val entered=CountDownLatch(2)
        assertEquals("Aa".hashCode(),"BB".hashCode())
        Executors.newVirtualThreadPerTaskExecutor().use { pool ->
            val calls=listOf("Aa","BB").map { key -> pool.submit { locks.withLock(key) { entered.countDown();assertTrue(entered.await(1,TimeUnit.SECONDS)) } } }
            calls.forEach { it.get(2,TimeUnit.SECONDS) }
        }
    }
    @Test fun sameAttachmentKeySerializesAndReleasesAfterFailure() {
        val locks=KeyedOperationLocks();val current=AtomicInteger();val maximum=AtomicInteger()
        Executors.newVirtualThreadPerTaskExecutor().use { pool ->
            val calls=(1..12).map { pool.submit { locks.withLock("account:hash") {
                maximum.accumulateAndGet(current.incrementAndGet(),::maxOf);Thread.yield();current.decrementAndGet()
            } } };calls.forEach { it.get() }
        }
        assertEquals(1,maximum.get())
        assertThrows(IllegalStateException::class.java) { locks.withLock("account:hash") { error("test") } }
        assertEquals("recovered",locks.withLock("account:hash") { "recovered" })
    }
}
