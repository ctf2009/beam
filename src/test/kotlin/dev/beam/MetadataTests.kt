package dev.beam

import dev.beam.matching.*

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.mockito.Mockito.*
import java.net.URI
import java.nio.file.Files
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.Executors
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@SpringBootTest(properties=["beam.anime.mapping-enabled=false","server.ssl.enabled=false", "beam.metadata.ttl-seconds=60", "beam.metadata.retry-seconds=5"])
class MetadataTests {
    companion object {
        private val dir=Files.createTempDirectory("beam-metadata-test-")
        private val keyDir=Files.createTempDirectory("beam-metadata-key-")
        @JvmStatic @DynamicPropertySource fun props(r:DynamicPropertyRegistry) {
            r.add("spring.datasource.url") { "jdbc:sqlite:"+dir.resolve("beam.db") }
            r.add("beam.data-dir") { dir.toString() }
            r.add("beam.master-key-file") { keyDir.resolve("master.key").toString() }
        }
    }
    @Autowired lateinit var store: Store
    @Autowired lateinit var cache: MetadataCache
    @Autowired lateinit var resolver: MetadataResolver
    @Autowired lateinit var adapter: CinemetaAdapter
    @MockitoBean lateinit var http: MetadataHttp
    private val key=MetadataKey("tt0944947","series")
    private fun request(episode:Int)=VideoRequest.parse("series","tt0944947:1:$episode")!!
    private fun time(seconds:Long) { resolver.clock=Clock.fixed(Instant.ofEpochSecond(seconds),ZoneOffset.UTC) }
    private fun fixture(episodes:String = """
        {"id":"tt0944947:1:1","season":1,"episode":1,"name":"Winter Is Coming","released":"2011-04-18T05:00:00.000Z"},
        {"id":"tt0944947:1:2","season":1,"episode":2,"name":"The Kingsroad","released":"2011-04-25T05:00:00.000Z"},
        {"id":"tt0944947:0:1","season":0,"episode":1}
    """)="""{"meta":{"id":"tt0944947","type":"series","name":"Game of Thrones","releaseInfo":"2011–2019","videos":[$episodes]}}""".toByteArray()
    private fun respond(status:Int=200,bytes:ByteArray=fixture()) {
        `when`(http.get((any(URI::class.java) ?: URI.create("https://example.test")))).thenReturn(MetadataHttpResponse(status,bytes))
    }
    @BeforeEach fun reset() {
        store.jdbc.update("DELETE FROM metadata_episodes")
        store.jdbc.update("DELETE FROM metadata_titles")
        store.jdbc.update("DELETE FROM metadata_attempts")
        time(1000); respond()
    }
    @Test fun oneSeriesFetchSeedsDirectEpisodeKeysAndPersistsSlimParent() {
        val first=resolver.resolve(request(2))
        assertEquals(ResolutionStatus.FOUND,first.status)
        assertEquals("The Kingsroad",first.episode!!.title)
        assertEquals(setOf(1,2),first.seasonEpisodes.map { it.episode }.toSet())
        assertEquals("Game of Thrones",first.title!!.title)
        assertEquals(2019,first.title.endYear)
        assertFalse(first.cacheHit)
        val next=resolver.resolve(request(1))
        assertTrue(next.cacheHit)
        assertEquals(first.seasonEpisodes,next.seasonEpisodes)
        assertEquals("Winter Is Coming",next.episode!!.title)
        assertEquals(1,store.jdbc.queryForObject("SELECT count(*) FROM metadata_titles",Int::class.java))
        assertEquals(3,store.jdbc.queryForObject("SELECT count(*) FROM metadata_episodes",Int::class.java))
        assertNull(cache.episode("tt0944947:0:1")!!.title)
        val reopened=MetadataCache(store)
        assertEquals(first.episode,reopened.episode("tt0944947:1:2"))
        val columns=store.jdbc.queryForList("PRAGMA table_info(metadata_titles)").map { it["name"] }
        assertFalse(columns.contains("episodes"))
        verify(http,times(1)).get(URI.create("https://v3-cinemeta.strem.io/meta/series/tt0944947.json"))
    }
    @Test fun movieHasNoEpisodesAndSingleYearDoesNotImplyEndYear() {
        respond(bytes="""{"meta":{"id":"tt1375666","type":"movie","name":"Inception","releaseInfo":"2010"}}""".toByteArray())
        val request=VideoRequest.parse("movie","tt1375666")!!
        val result=resolver.resolve(request)
        assertEquals(2010,result.title!!.startYear); assertNull(result.title.endYear)
        assertNull(result.episode); assertTrue(resolver.resolve(request).cacheHit)
        assertEquals(0,store.jdbc.queryForObject("SELECT count(*) FROM metadata_episodes",Int::class.java))
        verify(http,times(1)).get((any(URI::class.java) ?: URI.create("https://example.test")))
    }
    @Test fun expiredFailureDoesNotDestroyRowsOrServeStaleAndRetriesAreBounded() {
        resolver.resolve(request(1)); time(1061); respond(503)
        assertEquals(ResolutionStatus.UNAVAILABLE,resolver.resolve(request(1)).status)
        assertEquals("Winter Is Coming",cache.episode("tt0944947:1:1")!!.title)
        assertEquals(1000000,cache.title(key)!!.fetchedAt)
        assertEquals(ResolutionStatus.UNAVAILABLE,resolver.resolve(request(2)).status)
        verify(http,times(2)).get((any(URI::class.java) ?: URI.create("https://example.test")))
        time(1067); respond()
        assertEquals(ResolutionStatus.FOUND,resolver.resolve(request(2)).status)
        assertEquals(1067000,cache.title(key)!!.fetchedAt)
    }
    @Test fun missingEpisodeUsesParentCooldownThenCanDiscoverNewEpisode() {
        resolver.resolve(request(1))
        assertEquals(ResolutionStatus.EPISODE_NOT_FOUND,resolver.resolve(request(3)).status)
        verify(http,times(1)).get((any(URI::class.java) ?: URI.create("https://example.test")))
        time(1006)
        respond(bytes=fixture("""{"id":"tt0944947:1:3","season":1,"episode":3,"name":"Lord Snow"}"""))
        assertEquals("Lord Snow",resolver.resolve(request(3)).episode!!.title)
        assertNull(cache.episode("tt0944947:1:1"),"Valid refreshed snapshot replaces older list atomically")
    }
    @Test fun malformedOrIncompleteSeriesCannotReplaceValidCache() {
        resolver.resolve(request(1)); time(1061)
        respond(bytes="""{"meta":{"id":"tt0944947","type":"series","name":"Game of Thrones"}}""".toByteArray())
        assertEquals(ResolutionStatus.INVALID_RESPONSE,resolver.resolve(request(1)).status)
        assertNotNull(cache.episode("tt0944947:1:2"))
        for (bytes in listOf(fixture().toString(Charsets.UTF_8).replace("tt0944947:1:2","tt1234567:1:2").toByteArray(),
            fixture("""{"id":"tt0944947:1:1","season":1,"episode":1},{"id":"tt0944947:1:1","season":1,"episode":1}"""),
            "not json".toByteArray())) {
            assertEquals(MetadataFetch.Failed(MetadataFailure.INVALID_RESPONSE),adapter.parse(key,bytes))
        }
    }
    @Test fun rateLimitAndNotFoundRemainDifferentAndUnknownDatesAreNullable() {
        respond(429); assertEquals(ResolutionStatus.RATE_LIMITED,resolver.resolve(request(1)).status)
        time(1006); respond(404); assertEquals(ResolutionStatus.NOT_FOUND,resolver.resolve(request(1)).status)
        val parsed=adapter.parse(key,fixture("""{"id":"tt0944947:1:1","season":1,"episode":1,"released":"unknown"}""")) as MetadataFetch.Found
        assertNull(parsed.snapshot.episodes.single().releasedAt)
    }
    @Test fun databaseFailureRollsBackParentAndEpisodeReplacement() {
        resolver.resolve(request(1))
        val old=cache.title(key)!!
        val bad=MetadataSnapshot(old.title.copy(title="Should roll back"),listOf(
            EpisodeMetadata("wrong-key",key.imdbId,1,9,"Bad",null)))
        assertThrows(Exception::class.java) { cache.save(bad,2000000,60000,5000) }
        assertEquals(old,cache.title(key)); assertNotNull(cache.episode("tt0944947:1:1"))
    }
    @Test fun concurrentEpisodeRequestsShareOneParentFetch() {
        val entered=CountDownLatch(1);val release=CountDownLatch(1)
        `when`(http.get((any(URI::class.java) ?: URI.create("https://example.test")))).thenAnswer {
            entered.countDown();check(release.await(5,TimeUnit.SECONDS));MetadataHttpResponse(200,fixture())
        }
        Executors.newFixedThreadPool(2).use { pool ->
            val first=pool.submit<MetadataResolution> { resolver.resolve(request(1)) }
            assertTrue(entered.await(5,TimeUnit.SECONDS))
            val second=pool.submit<MetadataResolution> { resolver.resolve(request(2)) }
            release.countDown()
            assertEquals(ResolutionStatus.FOUND,first.get(5,TimeUnit.SECONDS).status)
            assertTrue(second.get(5,TimeUnit.SECONDS).cacheHit)
        }
        verify(http,times(1)).get((any(URI::class.java) ?: URI.create("https://example.test")))
    }
    @Test fun parseVideoIdsRejectsIncompleteSeriesAndMovieEpisodeSuffixes() {
        assertNull(VideoRequest.parse("series","tt0944947"))
        assertNull(VideoRequest.parse("series","tt0944947:1"))
        assertNull(VideoRequest.parse("movie","tt1375666:1:2"))
        assertNull(VideoRequest.parse("series","tt0944947:01:2"))
        assertNotNull(VideoRequest.parse("series","tt0944947:0:1"))
    }
    @Test @EnabledIfEnvironmentVariable(named="BEAM_LIVE_METADATA_TEST",matches="true")
    fun liveCinemetaSeriesMapsAndNextEpisodeUsesPersistedCache() {
        val real=CinemetaHttp(null)
        `when`(http.get((any(URI::class.java) ?: URI.create("https://example.test")))).thenAnswer { real.get(it.getArgument(0)) }
        val result=resolver.resolve(request(2))
        assertEquals(ResolutionStatus.FOUND,result.status)
        assertEquals("Game of Thrones",result.title!!.title)
        assertEquals("The Kingsroad",result.episode!!.title)
        assertTrue(resolver.resolve(request(1)).cacheHit)
        assertTrue(store.jdbc.queryForObject("SELECT count(*) FROM metadata_episodes",Int::class.java)!!>3)
        verify(http,times(1)).get((any(URI::class.java) ?: URI.create("https://example.test")))
    }
}

