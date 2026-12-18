package dev.beam

import io.micrometer.core.instrument.MeterRegistry
import io.opentelemetry.context.Context
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger

internal object DiscoveryDeadline {
    val KEY=io.opentelemetry.context.ContextKey.named<Long>("beam-discovery-deadline")
}

/** Only public indexer discovery is coalesced. No provider credential or private link crosses this module. */
@Component
class DiscoveryExecution(
    private val registry: MeterRegistry,
    @Value("\${beam.discovery.parallel:true}") private val parallel: Boolean = true,
    @Value("\${beam.discovery.timeout-ms:30000}") private val timeoutMs: Long = 30000,
    @Value("\${beam.discovery.max-concurrent:2}") maxConcurrent: Int = 2
) {
    init { require(timeoutMs in 100..120000); require(maxConcurrent in 1..16) }
    private val slots = Semaphore(maxConcurrent)
    private val inFlight = registry.gauge("beam.discovery.inflight", AtomicInteger())
    private val queued = registry.gauge("beam.discovery.queued", AtomicInteger())
    private val searches = ConcurrentHashMap<String, CompletableFuture<DiscoveryResult>>()

    fun <T> execute(queries: List<T>, search: (T) -> DiscoveryResult): List<DiscoveryResult> {
        val parent = Context.current()
        return runBlocking {
            suspend fun one(query: T): DiscoveryResult {
                val deadline=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(timeoutMs)
                return withTimeoutOrNull(timeoutMs) {
                queued.incrementAndGet()
                val waiting = System.nanoTime()
                var acquired = false
                try {
                    slots.withPermit {
                        acquired = true
                        queued.decrementAndGet()
                        registry.timer("beam.discovery.queue.wait").record(System.nanoTime() - waiting, TimeUnit.NANOSECONDS)
                        inFlight.incrementAndGet()
                        try {
                            runInterruptible(Dispatchers.IO) { parent.with(DiscoveryDeadline.KEY,deadline).makeCurrent().use { search(query) } }
                        } finally { inFlight.decrementAndGet() }
                    }
                } finally { if (!acquired) queued.decrementAndGet() }
            } ?: DiscoveryResult("TIMEOUT", complete = false)
            }
            if (parallel) queries.map { async { one(it) } }.awaitAll() else queries.map { one(it) }
        }
    }

    fun sharedSearch(identity: String, search: () -> DiscoveryResult): DiscoveryResult {
        val owned = CompletableFuture<DiscoveryResult>()
        val running = searches.putIfAbsent(identity, owned)
        if (running != null) {
            registry.counter("beam.discovery.coalesced").increment()
            Context.current().get(SearchObservation.KEY)?.count("COALESCED_SEARCHES",1)
            try { return running.get(timeoutMs, TimeUnit.MILLISECONDS) }
            catch (_: TimeoutException) { return DiscoveryResult("TIMEOUT", complete = false) }
            catch (interrupted: InterruptedException) { Thread.currentThread().interrupt(); throw interrupted }
        }
        try {
            val result = search()
            owned.complete(result)
            return result
        } catch (error: Exception) {
            owned.complete(DiscoveryResult("UNAVAILABLE", complete = false))
            throw error
        } finally { searches.remove(identity, owned) }
    }
}
