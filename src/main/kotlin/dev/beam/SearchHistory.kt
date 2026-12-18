package dev.beam

import dev.beam.matching.*

import io.micrometer.core.instrument.MeterRegistry
import io.opentelemetry.context.Context
import io.opentelemetry.context.ContextKey
import jakarta.servlet.http.HttpServletRequest
import org.springframework.beans.factory.annotation.Value
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.web.bind.annotation.*
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinModule
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

data class SearchStage(val stage: String, val outcome: String, val durationMs: Double)
data class SearchHistoryPolicy(val retentionDays: Int = 14, val maxEntries: Int = 10000)
data class SearchHistoryEntry(
    val traceId: String, val startedAt: Long, val durationMs: Double,
    val userId: String, val configurationId: String, val videoId: String,
    val mediaType: String, val title: String?, val outcome: String,
    val cacheHit: Boolean, val returnedStreams: Int, val packDerived: Boolean,
    val counts: Map<String, Int>, val caches: Map<String, Map<String, Int>>,
    val stages: List<SearchStage>, val providerId:String?=null,
    val discovery:List<DiscoveryAttempt> = emptyList()
)

/** Request-owned evidence, propagated through OTel context to worker threads. Never holds URLs or keys. */
class SearchObservation {
    val counts = ConcurrentHashMap<String, Int>()
    val caches = ConcurrentHashMap<String, ConcurrentHashMap<String, Int>>()
    val stages = CopyOnWriteArrayList<SearchStage>()
    val discovery = CopyOnWriteArrayList<DiscoveryAttempt>()
    @Volatile var title: String? = null
    fun count(name: String, value: Int) { counts.merge(name, value.coerceAtLeast(0), Int::plus) }
    fun cache(name: String, hit: Boolean) {
        caches.computeIfAbsent(name) { ConcurrentHashMap() }.merge(if (hit) "HIT" else "MISS", 1, Int::plus)
    }
    companion object { val KEY: ContextKey<SearchObservation> = ContextKey.named("beam-search-observation") }
}

@Component
class SearchHistory(
    private val store: Store, private val secrets: Secrets, private val registry: MeterRegistry,
    @Value("\${beam.history.retention-days:14}") retentionDays: Int,
    @Value("\${beam.history.max-entries:10000}") maxEntries: Int
) {
    private val mapper = JsonMapper.builder().addModule(KotlinModule.Builder().build()).build()
    init {
        validate(SearchHistoryPolicy(retentionDays, maxEntries))
        store.jdbc.execute("""CREATE TABLE IF NOT EXISTS search_history(
            trace_id TEXT PRIMARY KEY, started_at INTEGER NOT NULL, duration_ms REAL NOT NULL,
            outcome TEXT NOT NULL, cache_hit INTEGER NOT NULL, payload TEXT NOT NULL)""")
        store.jdbc.execute("CREATE INDEX IF NOT EXISTS search_history_time ON search_history(started_at,trace_id)")
        store.jdbc.execute("""CREATE TABLE IF NOT EXISTS search_history_policy(
            id INTEGER PRIMARY KEY CHECK(id=1), retention_days INTEGER NOT NULL, max_entries INTEGER NOT NULL)""")
        store.jdbc.update("INSERT OR IGNORE INTO search_history_policy VALUES(1,?,?)", retentionDays, maxEntries)
    }

    fun track(request: PlaybackRequest, requestTrace: TraceStep, action: () -> StreamResult): StreamResult {
        val observation = SearchObservation()
        val startedAt = requestTrace.startedAt
        val traceId = requestTrace.traceId
        var result = StreamResult(StreamStatus.UNAVAILABLE)
        var outcome = "ERROR"
        try {
            return Context.current().with(SearchObservation.KEY, observation).makeCurrent().use {
                action().also { result = it; outcome = it.status.name }
            }
        } finally {
            val elapsed = requestTrace.elapsedMs()
            try {
                val title = observation.title ?: store.jdbc.queryForList(
                    "SELECT title FROM metadata_titles WHERE imdb_id=? AND media_type=?",
                    request.video.key.imdbId, request.video.key.type
                ).firstOrNull()?.get("title")?.toString()
                save(SearchHistoryEntry(traceId, startedAt, elapsed, request.configuration.ownerId,
                    request.configuration.id, request.video.videoId, request.video.key.type, title?.take(300),
                    outcome, result.cacheHit, result.streams.size, result.packDerived,
                    observation.counts.toMap(), observation.caches.mapValues { it.value.toMap() },
                    observation.stages.take(100), request.configuration.providerId, observation.discovery.take(100)))
            } catch (_: Exception) {
                // Observability failure must not break playback or log secret-bearing exception messages.
                registry.counter("beam.history.write.failures").increment()
            }
        }
    }

    @Synchronized fun save(entry: SearchHistoryEntry) {
        val payload = secrets.encrypt(mapper.writeValueAsString(entry), "search-history:${entry.traceId}")
        store.atomic {
            store.jdbc.update("INSERT INTO search_history VALUES(?,?,?,?,?,?)", entry.traceId,
                entry.startedAt, entry.durationMs, entry.outcome, if (entry.cacheHit) 1 else 0, payload)
            prune(System.currentTimeMillis())
            true
        }
    }

    fun policy(): SearchHistoryPolicy = store.jdbc.queryForObject(
        "SELECT retention_days,max_entries FROM search_history_policy WHERE id=1",
        { row, _ -> SearchHistoryPolicy(row.getInt(1), row.getInt(2)) }
    )

    private fun validate(policy: SearchHistoryPolicy) {
        if (policy.retentionDays !in 1..90 || policy.maxEntries !in 100..100000) reject(400, "INVALID_HISTORY_POLICY")
    }

    @Synchronized fun configure(policy: SearchHistoryPolicy, actor: String): SearchHistoryPolicy {
        validate(policy)
        return store.atomic {
            store.jdbc.update("UPDATE search_history_policy SET retention_days=?,max_entries=? WHERE id=1", policy.retentionDays, policy.maxEntries)
            prune(System.currentTimeMillis())
            store.audit(actor, "search-history", "HISTORY_POLICY_UPDATED")
            policy
        }
    }

    @Synchronized fun clear(actor: String): Int = store.atomic {
        val deleted = store.jdbc.update("DELETE FROM search_history")
        store.audit(actor, "search-history", "HISTORY_CLEARED")
        deleted
    }

    private fun cutoff() = System.currentTimeMillis() - policy().retentionDays * 86400000L

    fun page(before: Long?, limit: Int): Map<String, Any> {
        if (limit !in 1..100) reject(400, "INVALID_REQUEST")
        val records = store.jdbc.queryForList(
            "SELECT rowid AS sequence,trace_id,payload FROM search_history WHERE started_at>=? AND rowid<? ORDER BY rowid DESC LIMIT ?",
            cutoff(), before ?: Long.MAX_VALUE, limit + 1
        )
        val selected = records.take(limit)
        val entries = selected.map { row ->
            mapper.readValue(secrets.decrypt(row["payload"].toString(), "search-history:${row["trace_id"]}"), SearchHistoryEntry::class.java)
        }
        return mapOf("entries" to entries, "nextBefore" to if (records.size > limit) (selected.last()["sequence"] as Number).toLong() else 0L,
            "policy" to policy())
    }

    fun summary(): Map<String, Any> {
        val records = store.jdbc.queryForList("SELECT duration_ms,outcome,cache_hit FROM search_history WHERE started_at>=?", cutoff())
        fun timings(rows: List<Map<String, Any?>>): Map<String, Any> {
            val durations = rows.map { (it["duration_ms"] as Number).toDouble() }.sorted()
            fun percentile(p: Double) = if (durations.isEmpty()) 0.0 else durations[(kotlin.math.ceil(durations.size * p).toInt() - 1).coerceAtLeast(0)]
            return mapOf("count" to durations.size, "p50Ms" to percentile(.5), "p95Ms" to percentile(.95), "p99Ms" to percentile(.99))
        }
        return mapOf("total" to records.size, "outcomes" to records.groupingBy { it["outcome"].toString() }.eachCount(),
            "cached" to timings(records.filter { (it["cache_hit"] as Number).toInt() == 1 }),
            "uncached" to timings(records.filter { (it["cache_hit"] as Number).toInt() == 0 }), "policy" to policy())
    }

    @Scheduled(fixedDelay = 300000)
    @Synchronized fun cleanup() { prune(System.currentTimeMillis()) }

    internal fun prune(now: Long) {
        val policy = policy()
        store.jdbc.update("DELETE FROM search_history WHERE started_at<?", now - policy.retentionDays * 86400000L)
        store.jdbc.update("DELETE FROM search_history WHERE rowid IN (SELECT rowid FROM search_history ORDER BY started_at DESC,rowid DESC LIMIT -1 OFFSET ?)", policy.maxEntries)
    }
}

@RestController
@RequestMapping("/api/admin/search-history")
class SearchHistoryController(private val auth: AuthController, private val history: SearchHistory) {
    @GetMapping fun list(request: HttpServletRequest, @RequestParam(required = false) before: Long?,
        @RequestParam(defaultValue = "25") limit: Int): Map<String, Any> {
        auth.account(request, "ADMIN")
        return history.page(before, limit)
    }
    @GetMapping("/summary") fun summary(request: HttpServletRequest): Map<String, Any> {
        auth.account(request, "ADMIN")
        return history.summary()
    }
    @PutMapping("/policy") fun policy(request: HttpServletRequest, @RequestBody policy: SearchHistoryPolicy): SearchHistoryPolicy =
        history.configure(policy, auth.account(request, "ADMIN", true).id)
    @PostMapping("/clear") fun clear(request: HttpServletRequest): Map<String, Int> =
        mapOf("deleted" to history.clear(auth.account(request, "ADMIN", true).id))
}
