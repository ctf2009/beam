package dev.beam

import dev.beam.matching.*

import io.opentelemetry.context.Context
import java.util.concurrent.*
import java.util.concurrent.locks.ReentrantLock

/** Private results are shared only within this complete, immutable request identity. */
internal data class ProviderRequestIdentity(val provider:String,val owner:String,val configuration:String,
    val configurationRevision:Long,val mediaType:String,val videoId:String,val discoveryRevision:String) {
    companion object {
        fun of(request:PlaybackRequest,discoveryRevision:String)=request.configuration.let {
            ProviderRequestIdentity(it.providerId,it.ownerId,it.id,it.revision,request.video.key.type,request.video.videoId,discoveryRevision)
        }
    }
}

/** Bounded distinct work, exact-key coalescing and waiter-independent cancellation. */
internal class ProviderExecution(private val parallelism:Int,private val telemetry:BeamTelemetry,
    private val timeoutMs:Long=45000,private val capacity:Int=64):AutoCloseable {
    private class Job(val task:FutureTask<StreamResult>,var waiters:Int=0,val started:Long=System.nanoTime())
    private val jobs=mutableMapOf<ProviderRequestIdentity,Job>()
    private val slots=Semaphore(parallelism,true)
    private val workers=Executors.newVirtualThreadPerTaskExecutor()
    private var closed=false
    init { require(parallelism>0 && capacity>=parallelism && timeoutMs>0) }
    fun resolve(identity:ProviderRequestIdentity,action:()->StreamResult):StreamResult {
        val context=Context.current()
        return telemetry.measure(TraceStage.PROVIDER_EXECUTION) { span ->
            val job=synchronized(jobs) {
                if(closed)return@measure StreamResult(StreamStatus.UNAVAILABLE).also { span.outcome(it.status.name) }
                val existing=jobs[identity]
                if(existing!=null) {
                    context.get(SearchObservation.KEY)?.count("COALESCED_PROVIDER_REQUESTS",1)
                    existing.waiters++;existing
                } else {
                    if(jobs.size>=capacity)return@measure StreamResult(StreamStatus.BUSY).also { span.outcome(it.status.name) }
                    val deadline=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(timeoutMs)
                    val task=FutureTask<StreamResult> {
                        context.with(ProviderDeadline.KEY,deadline).makeCurrent().use {
                            telemetry.measure(TraceStage.PROVIDER_QUEUE) { queue ->
                                context.get(SearchObservation.KEY)?.count("QUEUED_PROVIDER_REQUESTS",1)
                                slots.acquire()
                                queue.outcome("OK")
                            }
                            try { action() } finally { slots.release() }
                        }
                    }
                    Job(task,1).also { jobs[identity]=it;workers.execute(task) }
                }
            }
            try {
                val result=try { job.task.get((TimeUnit.MILLISECONDS.toNanos(timeoutMs)-(System.nanoTime()-job.started)).coerceAtLeast(1),TimeUnit.NANOSECONDS) }
                catch(_:TimeoutException){StreamResult(StreamStatus.TIMEOUT)}
                catch(_:InterruptedException){Thread.currentThread().interrupt();StreamResult(StreamStatus.TIMEOUT)}
                catch(_:CancellationException){StreamResult(StreamStatus.TIMEOUT)}
                catch(_:ExecutionException){StreamResult(StreamStatus.UNAVAILABLE)}
                span.outcome(result.status.name);result
            } finally {
                synchronized(jobs) {
                    if(--job.waiters==0){jobs.remove(identity,job);if(!job.task.isDone)job.task.cancel(true)}
                }
            }
        }
    }
    override fun close() { synchronized(jobs){closed=true;jobs.values.forEach { it.task.cancel(true) };jobs.clear()};workers.shutdownNow() }
}

/** No striped collisions; entries exist only while callers hold or await the exact key. */
internal class KeyedOperationLocks {
    private class Entry(val lock:ReentrantLock=ReentrantLock(),var users:Int=0)
    private val entries=mutableMapOf<String,Entry>()
    fun <T> withLock(identity:String,action:()->T):T {
        val entry=synchronized(entries){entries.getOrPut(identity){Entry()}.also { it.users++ }}
        var acquired=false
        try { entry.lock.lockInterruptibly();acquired=true;return action() }
        finally {
            if(acquired)entry.lock.unlock()
            synchronized(entries){if(--entry.users==0)entries.remove(identity,entry)}
        }
    }
}
