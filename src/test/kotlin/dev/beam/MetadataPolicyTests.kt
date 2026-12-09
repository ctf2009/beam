package dev.beam

import dev.beam.matching.*

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.*
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.nio.file.Files
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class MetadataPolicyTests {
    private lateinit var ds: HikariDataSource
    private lateinit var store: Store
    private lateinit var cache: MetadataCache
    @BeforeEach fun setup() {
        ds=HikariDataSource(HikariConfig().apply {
            jdbcUrl="jdbc:sqlite:"+Files.createTempDirectory("beam-policy-test-").resolve("beam.db")
            maximumPoolSize=2; connectionInitSql="PRAGMA foreign_keys=ON"
        })
        store=Store(JdbcTemplate(ds),TransactionTemplate(DataSourceTransactionManager(ds)))
        cache=MetadataCache(store)
    }
    @AfterEach fun close() { ds.close() }
    private fun movie(id:String,title:String=id)=MetadataSnapshot(TitleMetadata(id,"movie",title,2000,null,"CINEMETA",id),emptyList())
    private fun series(id:String,count:Int)=MetadataSnapshot(TitleMetadata(id,"series","Programme",2000,null,"CINEMETA",id),
        (1..count).map { EpisodeMetadata("$id:1:$it",id,1,it,"Episode $it",null) })
    private fun policy(entries:Int=50000,mb:Int=100)=MetadataPolicy(mb,entries)

    @Test fun manualClearRemovesEpisodesAndRetriesButPreservesPolicy() {
        cache.configure(policy(entries=500),"TEST",0)
        cache.save(series("tt0000001",2),1000)
        store.jdbc.update("INSERT OR REPLACE INTO metadata_attempts VALUES('tt0000001','series','CINEMETA',9999,'FAILED')")
        assertEquals(4,cache.clear("TEST"))
        assertNull(cache.title(MetadataKey("tt0000001","series")))
        assertNull(cache.episode("tt0000001:1:1"))
        assertEquals(0L,cache.status().usage.retryRecords)
        assertEquals(500,cache.policy().maxEntries)
    }
    @Test fun totalCountIncludesEpisodesAndLruRemovesWholeSeriesWithAttempts() {
        cache.configure(policy(entries=5),"TEST",0)
        cache.save(series("tt0000001",2),1000)
        cache.save(movie("tt0000002"),2000)
        cache.lookup(VideoRequest.parse("series","tt0000001:1:2")!!,"CINEMETA",3000)
        cache.save(movie("tt0000003"),4000)
        cache.save(movie("tt0000004"),5000)
        assertNull(cache.title(MetadataKey("tt0000002","movie")),"Episode hit protects its whole parent")
        assertNotNull(cache.episode("tt0000001:1:1"))
        cache.save(movie("tt0000005"),6000)
        assertNull(cache.title(MetadataKey("tt0000001","series")))
        assertNull(cache.episode("tt0000001:1:2"))
        assertNull(cache.retry(MetadataKey("tt0000001","series"),"CINEMETA",6000))
        assertEquals(3,cache.status().usage.entries)
    }
    @Test fun mbLimitUsesUtf8PayloadAndEvictsEvenBelowCountLimit() {
        cache.configure(policy(mb=1),"TEST",0)
        val a=movie("tt0000001","é".repeat(300000))
        val b=movie("tt0000002","é".repeat(300000))
        assertTrue(cache.payloadSize(a)>600000)
        cache.save(a,1000); cache.save(b,2000)
        assertNull(cache.title(MetadataKey("tt0000001","movie")))
        assertEquals(1,cache.status().usage.entries)
        assertEquals(cache.payloadSize(b),cache.status().usage.payloadBytes)
        assertTrue(cache.status().usage.payloadBytes<=1000000)
    }
    @Test fun loweringLimitsImmediatelyPrunesAndPersistsPolicy() {
        repeat(4) { cache.save(movie("tt000000$it"),it*1000L) }
        val result=cache.configure(policy(entries=2),"ADMIN",5000)
        assertEquals(2,result.usage.entries)
        assertNull(cache.title(MetadataKey("tt0000000","movie")))
        assertNotNull(cache.title(MetadataKey("tt0000003","movie")))
        assertEquals(2,MetadataCache(store).policy().maxEntries)
        assertEquals(1,store.jdbc.queryForObject("SELECT count(*) FROM audit WHERE action='CACHE_POLICY_UPDATED'",Int::class.java))
    }
    @Test fun oversizeSeriesIsServedWithoutEvictingOtherTitlesOrPartialCaching() {
        cache.configure(policy(entries=2),"TEST",0)
        cache.save(movie("tt0000002"),1000)
        val adapter=object:MetadataAdapter {
            override val source="CINEMETA"
            override fun fetch(key:MetadataKey)=MetadataFetch.Found(series(key.imdbId,3))
        }
        val resolver=MetadataResolver(cache,listOf(adapter),"CINEMETA")
        resolver.clock=Clock.fixed(Instant.ofEpochMilli(2000),ZoneOffset.UTC)
        val result=resolver.resolve(VideoRequest.parse("series","tt0000001:1:2")!!)
        assertEquals(ResolutionStatus.FOUND,result.status)
        assertEquals("Episode 2",result.episode!!.title)
        assertFalse(result.cacheHit)
        assertNull(cache.title(MetadataKey("tt0000001","series")))
        assertNull(cache.episode("tt0000001:1:2"))
        assertNotNull(cache.title(MetadataKey("tt0000002","movie")))
    }
    @Test fun singleOversizePayloadDoesNotPurgeExistingCache() {
        cache.configure(policy(mb=1),"TEST",0)
        cache.save(movie("tt0000001"),1000)
        assertFalse(cache.save(movie("tt0000002","x".repeat(1000000)),2000))
        assertNotNull(cache.title(MetadataKey("tt0000001","movie")))
        assertEquals(1,cache.status().usage.entries)
    }
    @Test fun validationFailsWithoutChangingSettingsAndTtlIsAppliedToExistingRows() {
        val before=cache.policy()
        assertThrows(ApiError::class.java) { cache.configure(policy(entries=0),"TEST") }
        assertThrows(ApiError::class.java) { cache.configure(policy(mb=0),"TEST") }
        assertEquals(before,cache.policy())
        cache.save(movie("tt0000001"),1000)
        cache.configure(before.copy(movieTtlSeconds=10),"TEST",2000)
        assertEquals(11000,cache.title(MetadataKey("tt0000001","movie"))!!.expiresAt)
    }
    @Test fun expiryDoesNotEvictByItselfAndFreshnessDoesNotReplaceLruOrder() {
        cache.configure(policy(entries=2).copy(movieTtlSeconds=1),"TEST",0)
        cache.save(movie("tt0000001"),1000)
        cache.save(movie("tt0000002"),2000)
        cache.maintain(100000)
        assertEquals(2,cache.status().usage.entries,"Expired snapshots remain bounded until replaced or evicted")
        cache.save(movie("tt0000003"),100001)
        assertNull(cache.title(MetadataKey("tt0000001","movie")))
        assertNotNull(cache.title(MetadataKey("tt0000002","movie")))
    }
    @Test fun retriesHaveSeparateBoundAndExpiredRowsAreRemoved() {
        store.atomic {
            repeat(2002) { store.jdbc.update("INSERT INTO metadata_attempts VALUES(?,?,?,?,?)","tt$it","movie","CINEMETA",10000L+it,"NOT_FOUND") }
            true
        }
        cache.recordAttempt(MetadataKey("tt9999999","movie"),"CINEMETA",20000,"NOT_FOUND",0)
        assertEquals(2000,cache.status().usage.retryRecords)
        assertEquals(0,cache.status().usage.entries)
        cache.maintain(30000)
        assertEquals(0,cache.status().usage.retryRecords)
    }
    @Test fun concurrentWritesCannotExceedLimits() {
        cache.configure(policy(entries=4),"TEST",0)
        Executors.newFixedThreadPool(4).use { pool ->
            val jobs=(1..20).map { i -> pool.submit<Boolean> { cache.save(series("tt"+i.toString().padStart(7,'0'),1),i*1000L) } }
            jobs.forEach { assertTrue(it.get(10,TimeUnit.SECONDS)) }
        }
        val usage=cache.status().usage
        assertEquals(4,usage.entries); assertEquals(2,usage.titles); assertEquals(2,usage.episodes)
    }
    @Test fun migratesExistingMetadataRowsWithoutLosingEpisodes() {
        // Reproduce the deployed schema before capacity fields existed.
        store.jdbc.execute("DROP TABLE metadata_episodes")
        store.jdbc.execute("DROP TABLE metadata_titles")
        store.jdbc.execute("""CREATE TABLE metadata_titles(imdb_id TEXT,media_type TEXT,title TEXT,start_year INTEGER,end_year INTEGER,
            source TEXT,source_id TEXT,fetched_at INTEGER,expires_at INTEGER,PRIMARY KEY(imdb_id,media_type))""")
        store.jdbc.execute("""CREATE TABLE metadata_episodes(video_id TEXT PRIMARY KEY,series_imdb_id TEXT,media_type TEXT DEFAULT 'series',
            season INTEGER,episode INTEGER,title TEXT,released_at TEXT,
            FOREIGN KEY(series_imdb_id,media_type) REFERENCES metadata_titles(imdb_id,media_type) ON DELETE CASCADE)""")
        store.jdbc.update("INSERT INTO metadata_titles VALUES('tt0000001','series','Old programme',2000,NULL,'CINEMETA','tt0000001',1000,9999999999999)")
        store.jdbc.update("INSERT INTO metadata_episodes(video_id,series_imdb_id,season,episode,title) VALUES('tt0000001:1:1','tt0000001',1,1,'Old episode')")
        val migrated=MetadataCache(store)
        assertEquals("Old episode",migrated.episode("tt0000001:1:1")!!.title)
        assertEquals(2,migrated.status().usage.entries)
        assertTrue(migrated.status().usage.payloadBytes>0)
    }
}
