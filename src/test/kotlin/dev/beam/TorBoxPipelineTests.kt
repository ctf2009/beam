package dev.beam

import dev.beam.matching.*

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Assertions.*
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.web.context.WebApplicationContext
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity
import org.mockito.Mockito.*
import tools.jackson.databind.json.JsonMapper
import java.nio.file.Files

@SpringBootTest(properties=["server.ssl.enabled=false","beam.movies.enabled=true"])
class TorBoxPipelineTests {
    companion object {
        private val dir=Files.createTempDirectory("beam-torbox-")
        private val key=Files.createTempDirectory("beam-torbox-key-").resolve("master.key")
        @JvmStatic @DynamicPropertySource fun props(r:DynamicPropertyRegistry) {
            r.add("beam.data-dir") { dir.toString() };r.add("spring.datasource.url") { "jdbc:sqlite:"+dir.resolve("beam.db") };r.add("beam.master-key-file") { key.toString() }
        }
    }
    @Autowired lateinit var context:WebApplicationContext
    @Autowired lateinit var accounts:Accounts
    @Autowired lateinit var configs:Configurations
    @Autowired lateinit var cache:ContentCache
    @Autowired lateinit var history:SearchHistory
    @MockitoBean lateinit var api:TorBoxApi
    @MockitoBean lateinit var discovery:CandidateDiscovery
    private val json=JsonMapper.builder().build()
    private val hash="a".repeat(40)
    private val video=VideoRequest.parse("movie","tt0133093")!!
    private val title=TitleMetadata("tt0133093","movie","The Matrix",1999,null,"CINEMETA","tt0133093")
    @BeforeEach fun setup() {
        val db=accounts.store.jdbc
        db.update("DELETE FROM search_history");db.update("DELETE FROM content_cache");db.update("DELETE FROM configurations");db.update("DELETE FROM accounts")
        `when`(discovery.revision()).thenReturn("r1")
        `when`(discovery.discover(video)).thenReturn(ContentCandidates("CANDIDATES",MediaContent(title),
            listOf(ReleaseCandidate("test",null,"The.Matrix.1999.1080p.BluRay.x264",1000,hash))))
        `when`(api.cached(anyString(),anyList())).thenReturn(setOf(hash))
        `when`(api.findExisting(anyString(),anyString())).thenReturn(null)
        `when`(api.attachCached(anyString(),anyString())).thenReturn(42L)
        `when`(api.inventory(anyString(),anyLong(),anyString())).thenReturn(TorBoxTorrent(42,hash,
            listOf(TorBoxFile(7,"The.Matrix.1999.1080p.BluRay.x264.mkv",1000))))
        `when`(api.links(anyString(),anyLong(),anyList())).thenAnswer { call ->
            (call.arguments[2] as List<*>).associate { (it as Long) to "https://cdn.example/${call.arguments[0]}/$it" }
        }
    }
    private fun configuration(name:String="alice",secret:String="alice-key",max:Long=2000):Pair<Account,Map<String,Any?>> {
        val a=accounts.create(name,"USER","a long torbox test password",false,"TEST")
        accounts.store.jdbc.update("UPDATE accounts SET mfa_secret=? WHERE id=?",accounts.secrets.encrypt("EXAMPLE","mfa:"+a.id),a.id)
        return accounts.store.account(a.id)!! to configs.save(a.id,ConfigurationInput(name,"torbox",secret,max))
    }
    private fun path(a:Account,c:Map<String,Any?>,type:String="movie",id:String="tt0133093")=
        java.net.URI(configs.installation(a,c["id"].toString())["manifestUrl"]!!).path.replace("manifest.json","stream/$type/$id.json")
    private fun call(path:String)=MockMvcBuilders.webAppContextSetup(context).apply<org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder>(springSecurity()).build()
        .perform(get(path).secure(true)).andReturn().response.also { assertEquals(200,it.status) }
    @Test fun concurrentConfigurationsWithSameCredentialAttachOneCachedTorrent() {
        val(first,firstConfig)=configuration("first","same-key")
        val(second,secondConfig)=configuration("second","same-key")
        val bothChecking=java.util.concurrent.CountDownLatch(2)
        val attached=java.util.concurrent.atomic.AtomicBoolean(false)
        `when`(api.cached(anyString(),anyList())).thenAnswer {
            bothChecking.countDown();assertTrue(bothChecking.await(3,java.util.concurrent.TimeUnit.SECONDS));setOf(hash)
        }
        `when`(api.findExisting(anyString(),anyString())).thenAnswer { if(attached.get())TorBoxTorrent(42,hash,listOf(TorBoxFile(7,"The.Matrix.1999.1080p.BluRay.x264.mkv",1000))) else null }
        `when`(api.attachCached(anyString(),anyString())).thenAnswer { assertTrue(attached.compareAndSet(false,true));42L }
        val provider=context.getBean(TorBoxStreamProvider::class.java)
        java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor().use { pool ->
            val requests=listOf(first to firstConfig,second to secondConfig).map { (account,cfg) -> pool.submit<StreamResult> {
                provider.resolve(PlaybackRequest(video,configs.playbackConfiguration(cfg["id"].toString(),account.id)))
            } }
            requests.forEach { assertEquals(StreamStatus.FOUND,it.get(5,java.util.concurrent.TimeUnit.SECONDS).status) }
        }
        verify(api,times(1)).attachCached(anyString(),anyString())
        assertEquals(2,accounts.store.jdbc.queryForObject("SELECT count(*) FROM content_cache WHERE cache_key LIKE 'beam:user-torrent:torbox:%'",Int::class.java))
    }
    @Test fun movieFlowCachesPrivateLinksRecordsProviderAndKeepsSecretsOutOfSharedRows() {
        val(a,c)=configuration();val path=path(a,c)
        val first=call(path);assertEquals("FOUND",first.getHeader("X-Beam-Movie-Status"))
        assertEquals(1,json.readTree(first.contentAsString).path("streams").size())
        assertEquals("HIT",call(path).getHeader("X-Beam-User-Cache"))
        verify(api,times(1)).cached(anyString(),anyList());verify(api,times(1)).attachCached(anyString(),anyString())
        val shared=accounts.store.jdbc.queryForObject("SELECT payload FROM content_cache WHERE cache_key=?",String::class.java,"beam:torrent:torbox:movie:tt0133093")!!
        assertFalse(shared.contains("https://"));assertFalse(shared.contains("alice-key"));assertFalse(shared.contains("torrentId"))
        val privateRows=accounts.store.jdbc.queryForList("SELECT payload FROM content_cache WHERE private_value=1")
        assertEquals(2,privateRows.size);assertTrue(privateRows.none { it["payload"].toString().contains("alice-key") })
        val entry=cache.get("beam:user-torrent:torbox:${a.id}:${c["id"]}:movie:tt0133093",StreamEntry::class.java,"streams-v8:movie-v4:r1:${(configs.owned(c["id"].toString(),a.id)["revision"] as Number).toLong()}:1800",true)
        assertNotNull(entry?.createdAt)
        val payloads=accounts.store.jdbc.queryForList("SELECT trace_id,payload FROM search_history")
        assertTrue(payloads.all { row -> accounts.secrets.decrypt(row["payload"].toString(),"search-history:${row["trace_id"]}").contains("\"providerId\":\"torbox\"") })
    }
    @Test fun unCachedHashesAndDisappearingCachedContentNeverBecomeStreams() {
        val(a,c)=configuration()
        `when`(api.cached(anyString(),anyList())).thenReturn(emptySet())
        assertEquals("NOT_FOUND",call(path(a,c)).getHeader("X-Beam-Movie-Status"))
        verify(api,never()).attachCached(anyString(),anyString())
        `when`(api.cached(anyString(),anyList())).thenReturn(setOf(hash))
        `when`(api.attachCached(anyString(),anyString())).thenThrow(TorBoxFailure("NOT_FOUND"))
        assertEquals(0,json.readTree(call(path(a,c)).contentAsString).path("streams").size())
        verify(api,times(1)).attachCached(anyString(),anyString())
        verify(api,never()).links(anyString(),anyLong(),anyList())
    }
    @Test fun preferencesAreAppliedBeforeGeneratingLinksAndCredentialChangeInvalidatesPrivateState() {
        val(a,c)=configuration(max=500)
        assertEquals("NOT_FOUND",call(path(a,c)).getHeader("X-Beam-Movie-Status"))
        verify(api,never()).links(anyString(),anyLong(),anyList())
        configs.save(a.id,ConfigurationInput("new","torbox","rotated-key",2000),c["id"].toString())
        val result=call(path(a,c));assertTrue(result.contentAsString.contains("rotated-key"))
        verify(api,times(2)).findExisting(anyString(),anyString())
        val(b,other)=configuration("bob","bob-key")
        val second=call(path(b,other));assertTrue(second.contentAsString.contains("bob-key"));assertFalse(second.contentAsString.contains("rotated-key"))
        verify(discovery,times(1)).discover(video)
    }
    @Test fun cachedAccountMappingIsRevalidatedAndDeletedItemIsReattachedOnce() {
        val(a,c)=configuration();call(path(a,c))
        accounts.store.jdbc.update("DELETE FROM content_cache WHERE cache_key LIKE 'beam:user-torrent:%'")
        `when`(api.inventory(anyString(),anyLong(),anyString())).thenThrow(TorBoxFailure("NOT_FOUND"))
            .thenReturn(TorBoxTorrent(42,hash,listOf(TorBoxFile(7,"The.Matrix.1999.1080p.BluRay.x264.mkv",1000))))
        assertEquals("FOUND",call(path(a,c)).getHeader("X-Beam-Movie-Status"))
        verify(api,times(2)).attachCached(anyString(),anyString())
    }
    @Test fun partialLinkFailureDoesNotPoisonAssembledCaches() {
        val(a,c)=configuration()
        `when`(api.links(anyString(),anyLong(),anyList())).thenReturn(emptyMap())
        assertEquals("UNAVAILABLE",call(path(a,c)).getHeader("X-Beam-Movie-Status"))
        assertEquals(0,accounts.store.jdbc.queryForObject("SELECT count(*) FROM content_cache WHERE cache_key LIKE 'beam:torrent:%' OR cache_key LIKE 'beam:user-torrent:%'",Int::class.java))
        assertEquals(1,accounts.store.jdbc.queryForObject("SELECT count(*) FROM content_cache WHERE cache_key LIKE 'beam:torbox-account-torrent:%'",Int::class.java))
    }
    @Test fun seasonPackGroupsLinksAndSeedsSiblingEpisodeWithoutAnotherProviderCall() {
        val series=TitleMetadata("tt0944947","series","Game of Thrones",2011,null,"CINEMETA","tt0944947")
        val ep1=EpisodeMetadata("tt0944947:1:1","tt0944947",1,1,"Winter Is Coming",null)
        val ep2=ep1.copy(videoId="tt0944947:1:2",episode=2,title="The Kingsroad")
        val req=VideoRequest.parse("series",ep2.videoId)!!
        `when`(discovery.discover(req)).thenReturn(ContentCandidates("CANDIDATES",MediaContent(series,ep2,listOf(ep1,ep2)),
            listOf(ReleaseCandidate("test",null,"Game.of.Thrones.S01.1080p.BluRay.x264",2000,hash))))
        `when`(api.inventory(anyString(),anyLong(),anyString())).thenReturn(TorBoxTorrent(42,hash,listOf(
            TorBoxFile(1,"Game.of.Thrones.S01E01.1080p.BluRay.x264.mkv",1000),TorBoxFile(2,"Game.of.Thrones.S01E02.1080p.BluRay.x264.mkv",1000))))
        val(a,c)=configuration()
        val first=call(path(a,c,"series",ep2.videoId))
        assertEquals("FOUND",first.getHeader("X-Beam-Series-Status"));assertTrue(first.contentAsString.contains("The Kingsroad"))
        val next=call(path(a,c,"series",ep1.videoId));assertEquals("HIT",next.getHeader("X-Beam-User-Cache"))
        assertTrue(next.contentAsString.contains("Winter Is Coming"))
        verify(api,times(1)).links(anyString(),anyLong(),anyList())
    }
    @Test fun matchingAccountEntrySkipsAttachmentAndDuplicateInventoryCall() {
        val(a,c)=configuration()
        `when`(api.findExisting(anyString(),anyString())).thenReturn(TorBoxTorrent(42,hash,
            listOf(TorBoxFile(2,"The.Matrix.1999.1080p.BluRay.x264.mkv",1000))))
        assertEquals("FOUND",call(path(a,c)).getHeader("X-Beam-Movie-Status"))
        verify(api,never()).attachCached(anyString(),anyString())
        verify(api,never()).inventory(anyString(),anyLong(),anyString())
        verify(api).links("alice-key",42L,listOf(2L))
        // On a later request with only an ID mapping, the targeted read is still required.
        accounts.store.jdbc.update("DELETE FROM content_cache WHERE cache_key LIKE 'beam:user-torrent:%'")
        assertEquals("FOUND",call(path(a,c)).getHeader("X-Beam-Movie-Status"))
        verify(api,times(1)).inventory(anyString(),anyLong(),anyString())
        verify(api,times(1)).findExisting(anyString(),anyString())
    }
    @Test fun independentCandidatesOverlapAndAssembleDeterministically() {
        val(a,c)=configuration()
        val hashes=listOf(hash,"b".repeat(40),"c".repeat(40))
        `when`(discovery.discover(video)).thenReturn(ContentCandidates("CANDIDATES",MediaContent(title),
            hashes.map { ReleaseCandidate("test",null,"The.Matrix.1999.1080p.BluRay.x264",1000,it) }))
        `when`(api.cached(anyString(),anyList())).thenReturn(hashes.toSet())
        val barrier=java.util.concurrent.CyclicBarrier(3)
        `when`(api.findExisting(anyString(),anyString())).thenAnswer { call ->
            val h=call.arguments[1] as String;val index=hashes.indexOf(h)
            barrier.await(3,java.util.concurrent.TimeUnit.SECONDS)
            Thread.sleep((2-index)*25L)
            TorBoxTorrent(40L+index,h,listOf(TorBoxFile(index.toLong(),"The.Matrix.1999.1080p.BluRay.x264.mkv",1000L+index)))
        }
        val first=call(path(a,c))
        assertEquals("FOUND",first.getHeader("X-Beam-Movie-Status"))
        assertEquals(3,json.readTree(first.contentAsString).path("streams").size())
        verify(api,never()).inventory(anyString(),anyLong(),anyString())
        val next=call(path(a,c))
        assertEquals("HIT",next.getHeader("X-Beam-User-Cache"))
        assertEquals(first.contentAsString,next.contentAsString)
    }

    @Test fun configurationChangeDuringLinksSuppressesFinalStreamsAndCacheWrites() {
        val(a,c)=configuration()
        `when`(api.links(anyString(),anyLong(),anyList())).thenAnswer {
            accounts.store.jdbc.update("UPDATE configurations SET revision=revision+1 WHERE id=?",c["id"])
            mapOf(7L to "https://cdn.example/stale")
        }
        val result=call(path(a,c))
        assertEquals(0,json.readTree(result.contentAsString).path("streams").size())
        assertEquals(0,accounts.store.jdbc.queryForObject("SELECT count(*) FROM content_cache WHERE cache_key LIKE 'beam:torrent:%' OR cache_key LIKE 'beam:user-torrent:%'",Int::class.java))
    }

}
