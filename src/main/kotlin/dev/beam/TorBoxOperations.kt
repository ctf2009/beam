package dev.beam

import io.opentelemetry.context.Context
import io.opentelemetry.context.ContextKey
import kotlinx.coroutines.*
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.security.MessageDigest
import java.time.Duration
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.atomic.AtomicReferenceArray

/** Absolute budget includes admission, locks, HTTP permits and all child work. */
internal object ProviderDeadline {
    val KEY: ContextKey<Long> = ContextKey.named("beam-provider-deadline")
    fun remainingNanos(): Long {
        if (Thread.currentThread().isInterrupted) throw TorBoxFailure("TIMEOUT")
        val remaining = Context.current().get(KEY)?.minus(System.nanoTime()) ?: TimeUnit.SECONDS.toNanos(45)
        if (remaining <= 0) throw TorBoxFailure("TIMEOUT")
        return remaining
    }
    fun httpTimeout(): Duration = Duration.ofNanos(minOf(remainingNanos(), TimeUnit.SECONDS.toNanos(8)))
}

internal data class TorBoxOutcome<T>(val value: T? = null, val failure: String? = null)
internal data class TorBoxBatch<T>(val outcomes: List<TorBoxOutcome<T>>, val fatalFailure: String?,val targetReached:Boolean=false)

/** Structured candidate workers and credential-wide HTTP admission; no private identity is exported. */
@Component
class TorBoxOperations(private val telemetry: BeamTelemetry,
    @Value("\${beam.torbox.operation-concurrency:3}") private val concurrency: Int = 3) {
    init { require(concurrency in 1..3) }
    private class Gate(limit: Int) {
        val permits = Semaphore(limit, true)
        val active = AtomicInteger()
        var users = 0
    }
    private val gates = mutableMapOf<String, Gate>()

    fun <T> http(secret: String, action: () -> T): T {
        val identity = MessageDigest.getInstance("SHA-256").digest(secret.toByteArray()).joinToString("") { "%02x".format(it) }
        val gate = synchronized(gates) {
            if (identity !in gates && gates.size >= 512) throw TorBoxFailure("BUSY")
            gates.getOrPut(identity) { Gate(concurrency) }.also { it.users++ }
        }
        var acquired = false
        try {
            telemetry.measure(TraceStage.TORBOX_QUEUE) {
                acquired = gate.permits.tryAcquire(ProviderDeadline.remainingNanos(), TimeUnit.NANOSECONDS)
                if (!acquired) throw TorBoxFailure("TIMEOUT")
            }
            val active = gate.active.incrementAndGet()
            Context.current().get(SearchObservation.KEY)?.counts?.merge("TORBOX_ACTIVE_HTTP_PEAK", active, ::maxOf)
            try { ProviderDeadline.remainingNanos(); return action() }
            finally { gate.active.decrementAndGet() }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            throw TorBoxFailure("TIMEOUT")
        } finally {
            if (acquired) gate.permits.release()
            synchronized(gates) { if (--gate.users == 0) gates.remove(identity, gate) }
        }
    }

    internal fun <T, R> map(items: List<T>, action: (T) -> R): TorBoxBatch<R> = collect(items, { false }, action)

    /** Consume completions serially; intentional target completion cancels and joins all owned workers. */
    internal fun <T,R> collect(items:List<T>, accept:(TorBoxOutcome<R>)->Boolean, action:(T)->R):TorBoxBatch<R> {
        if (items.isEmpty()) return TorBoxBatch(emptyList(), null)
        val context = Context.current()
        val next = AtomicInteger()
        val fatal = AtomicReference<String?>()
        val stopped = java.util.concurrent.atomic.AtomicBoolean(false)
        val stoppedAt = java.util.concurrent.atomic.AtomicLong()
        val startedCount = AtomicInteger()
        val collector = Any()
        val results = AtomicReferenceArray<TorBoxOutcome<R>>(items.size)
        try {
            runBlocking {
                coroutineScope {
                    val scope = this
                    val workers = List(minOf(concurrency, items.size)) {
                        launch(start = CoroutineStart.LAZY) {
                            while (isActive && fatal.get() == null && !stopped.get()) {
                                val index = next.getAndIncrement()
                                if (index >= items.size) break
                                startedCount.incrementAndGet()
                                val outcome = runInterruptible(Dispatchers.IO) {
                                    context.makeCurrent().use {
                                        ProviderDeadline.remainingNanos()
                                        try { TorBoxOutcome(value = action(items[index])) }
                                        catch (error: TorBoxFailure) { TorBoxOutcome<R>(failure = error.status) }
                                    }
                                }
                                synchronized(collector) {
                                    if(outcome.failure in fatalStatuses && !(stopped.get() && outcome.failure=="TIMEOUT")) {
                                        fatal.compareAndSet(null,outcome.failure)
                                        scope.coroutineContext.cancelChildren()
                                    }
                                    if(!stopped.get()) {
                                        results.set(index,outcome)
                                        if(context.makeCurrent().use { accept(outcome) }) {
                                            stopped.set(true)
                                            stoppedAt.set(System.nanoTime())
                                            scope.coroutineContext.cancelChildren()
                                        }
                                    }
                                }
                            }
                        }
                    }
                    workers.forEach { it.start() }
                    workers.joinAll()
                }
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            Context.current().get(SearchObservation.KEY)?.count("TORBOX_CANCELLED_BATCHES", 1)
            throw TorBoxFailure("TIMEOUT")
        }
        val outcomes = (items.indices).mapNotNull { results.get(it) }
        val observation=Context.current().get(SearchObservation.KEY)
        if(stopped.get()) {
            observation?.count("TORBOX_TARGET_CLEANUP_MS",((System.nanoTime()-stoppedAt.get())/1_000_000).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            observation?.count("TORBOX_TARGET_UNSTARTED",items.size-startedCount.get())
            observation?.count("TORBOX_TARGET_INTERRUPTED",startedCount.get()-outcomes.size)
        } else if (outcomes.size < items.size) observation?.count("TORBOX_CANCELLED_OPERATIONS", items.size - outcomes.size)
        return TorBoxBatch(outcomes, fatal.get(),stopped.get())
    }

    companion object {
        private val fatalStatuses = setOf("INVALID_CREDENTIALS", "MISCONFIGURED", "RATE_LIMITED", "TIMEOUT", "CONFIGURATION_CHANGED")
    }
}
