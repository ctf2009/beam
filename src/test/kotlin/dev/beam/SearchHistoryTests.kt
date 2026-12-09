package dev.beam

import dev.beam.matching.*

import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.springframework.transaction.support.TransactionTemplate
import java.nio.file.Files

class SearchHistoryTests {
    private val directory = Files.createTempDirectory("beam-history-test")
    private val data = directory.resolve("data").also { Files.createDirectories(it) }
    private val secrets = Secrets(data.toString(), directory.resolve("keys/master.key").toString())
    private val source = DriverManagerDataSource("jdbc:sqlite:${data.resolve("beam.db")}")
    private val store = Store(JdbcTemplate(source), TransactionTemplate(DataSourceTransactionManager(source)))
    private val registry = SimpleMeterRegistry()
    private fun history() = SearchHistory(store, secrets, registry, 14, 100)
    private fun entry(id: String, started: Long = System.currentTimeMillis(), cacheHit: Boolean = false) = SearchHistoryEntry(
        id, started, 25.0, "user-A", "configuration-A", "tt0944947:1:2", "series", "Game of Thrones", "FOUND", cacheHit,
        2, true, mapOf("VALIDATED_FILES" to 20), mapOf("user-torrent" to mapOf("MISS" to 1)), listOf(SearchStage("beam.discovery", "CANDIDATES", 15.0)))

    @Test fun detailsAreEncryptedPersistAcrossInstancesAndPaginateWithoutRepeating() {
        val history = history()
        repeat(3) { history.save(entry("trace$it")) }
        val payload = store.jdbc.queryForObject("SELECT payload FROM search_history LIMIT 1", String::class.java)!!
        assertTrue(payload.startsWith("v1:")); assertFalse(payload.contains("Game of Thrones")); assertFalse(payload.contains("user-A"))
        val first = history().page(null, 2)
        val second = history().page(first["nextBefore"] as Long, 2)
        val entries = (first["entries"] as List<*>) + (second["entries"] as List<*>)
        assertEquals(3, entries.size)
        assertEquals(3, entries.map { (it as SearchHistoryEntry).traceId }.distinct().size)
        assertEquals(3, history.summary()["total"])
    }

    @Test fun ageCountLimitsAndPolicyChangesPruneStoredHistory() {
        val history = history()
        history.save(entry("old", System.currentTimeMillis() - 15 * 86400000L))
        assertEquals(0, history.summary()["total"])
        repeat(105) { history.save(entry("trace$it")) }
        assertEquals(100, history.summary()["total"])
        assertThrows(ApiError::class.java) { history.configure(SearchHistoryPolicy(0, 100), "admin") }
        history.configure(SearchHistoryPolicy(1, 100), "admin")
        assertEquals(1, history().policy().retentionDays)
        assertEquals(100, history.clear("admin"))
        assertEquals(0, history.summary()["total"])
    }

    @Test fun retainedLatencySeparatesCacheHitsFromMisses() {
        val history = history()
        history.save(entry("hit", cacheHit = true).copy(durationMs = 5.0))
        history.save(entry("miss").copy(durationMs = 500.0))
        val summary = history.summary()
        assertEquals(5.0, (summary["cached"] as Map<*, *>)["p95Ms"])
        assertEquals(500.0, (summary["uncached"] as Map<*, *>)["p95Ms"])
    }

    @Test fun historyFailureDoesNotBreakPlaybackAndErrorsDoNotPersistMessages() {
        val history = history()
        val telemetry = BeamTelemetry(registry)
        val request = PlaybackRequest(VideoRequest.parse("movie", "tt0133093")!!,
            PlaybackConfiguration("config", "user", "premiumize", 1, "Test",
                StreamPreferences(null, emptySet(), emptySet(), 3), ProviderCredential { "private-credential" }))
        try {
            assertThrows(IllegalStateException::class.java) {
                telemetry.measure(TraceStage.STREAM) { trace -> history.track(request, trace) {
                    telemetry.observeTitle("The Matrix")
                    throw IllegalStateException("private-credential https://private-link.invalid")
                } }
            }
            val entry = (history.page(null, 1)["entries"] as List<*>).single() as SearchHistoryEntry
            assertEquals("ERROR", entry.outcome)
            assertFalse(entry.toString().contains("private-"))
            store.jdbc.execute("DROP TABLE search_history")
            val result = telemetry.measure(TraceStage.STREAM) { trace -> history.track(request, trace) {
                telemetry.observeTitle("The Matrix")
                StreamResult(StreamStatus.NOT_FOUND)
            } }
            assertEquals(StreamStatus.NOT_FOUND, result.status)
            assertEquals(1.0, registry.find("beam.history.write.failures").counter()!!.count())
        } finally { telemetry.close() }
    }
}
