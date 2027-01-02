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

@SpringBootTest(properties=["beam.anime.mapping-enabled=false","server.ssl.enabled=false","beam.movies.enabled=true"])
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
    @Autowired lateinit var resultCache:TorBoxResultCache
    @MockitoBean lateinit var clock:TorBoxTime
    private var now=System.currentTimeMillis()+60000
    @MockitoBean lateinit var api:TorBoxApi
    @MockitoBean lateinit var discovery:CandidateDiscovery
    private val json=JsonMapper.builder().build()
    private val hash="a".repeat(40)
    private val video=VideoRequest.parse("movie","tt0133093")!!
    private val title=TitleMetadata("tt0133093","movie","The Matrix",1999,null,"CINEMETA","tt0133093")
    @Test fun rejectedPartialDiscoveryIsNotDefinitiveAbsence() {
        `when`(discovery.discover(video)).thenReturn(ContentCandidates("CANDIDATES",MediaContent(title),
            listOf(ReleaseCandidate("test",2,"Other Movie 2001",1000,hash)),complete=false))
        val(owner,cfg)=configuration()
        val endpoint=java.net.URI(configs.installation(owner,cfg["id"].toString())["manifestUrl"]!!).path.replace("manifest.json","stream/movie/tt0133093.json")
        val mvc=MockMvcBuilders.webAppContextSetup(context).apply<org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder>(springSecurity()).build()
        mvc.perform(get(endpoint)).andReturn()
        val entry=(history.page(null,10)["entries"] as List<*>).first() as SearchHistoryEntry
        assertEquals("UNAVAILABLE",entry.outcome)
        verify(api,never()).cached(anyString(),anyList())
    }
    @BeforeEach fun setup() {
        now=System.currentTimeMillis()+60000
        `when`(clock.now()).thenAnswer { now }
        val db=accounts.store.jdbc
        db.update("DELETE FROM search_history");db.update("DELETE FROM content_cache");db.update("DELETE FROM configurations");db.update("DELETE FROM accounts")
        `when`(discovery.revision()).thenReturn("r1")
        `when`(discovery.discover(video)).thenReturn(ContentCandidates("CANDIDATES",MediaContent(title),
            listOf(ReleaseCandidate("test",null,"The.Matrix.1999.1080p.BluRay.x264",1000,hash))))
        `when`(api.cached(anyString(),anyList())).thenReturn(setOf(hash))
        `when`(api.findExisting(anyString(),anyString())).thenReturn(null)
        `when`(api.accountLookup(anyString(),anySet())).thenAnswer { call ->
            val secret=call.arguments[0] as String
            TorBoxAccountLookup { candidate -> api.findExisting(secret,candidate) }
        }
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
    @Test fun animeAbsoluteFilesUseTheSameMatcherOnTorBox() {
        val animeVideo=VideoRequest.parse("series","tt0388629:19:8")!!
        val animeTitle=TitleMetadata("tt0388629","series","One Piece",1999,null,"cinemeta","tt0388629")
        val episode=EpisodeMetadata(animeVideo.videoId,animeTitle.imdbId,19,8,"Pudding","2017-05-07T14:15:00Z",6039176)
        val mapping=VerifiedAnimeEpisode(animeVideo.videoId,6039176,787,"2017-05-07","https://api.ani.zip/mappings?imdb_id=tt0388629",now)
        val content=MediaContent(animeTitle,episode,listOf(episode),listOf(mapping))
        `when`(discovery.discover(animeVideo)).thenReturn(ContentCandidates("CANDIDATES",content,listOf(ReleaseCandidate("test",6,"One Piece 787 1080p",1000,hash))))
        `when`(api.inventory(anyString(),anyLong(),anyString())).thenReturn(TorBoxTorrent(42,hash,listOf(TorBoxFile(7,"One Piece 787 1080p.mkv",1000))))
        val (owner,cfg)=configuration()
        val result=call(path(owner,cfg,"series",animeVideo.videoId))
        assertEquals(1,json.readTree(result.contentAsString).path("streams").size())
    }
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
        val entry=resultCache.get(PlaybackRequest(video,configs.playbackConfiguration(c["id"].toString(),a.id)),"r1","movie-v4")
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
        verify(api).links("alice-key",42L,listOf(2L))
        verify(api).links("alice-key",42L,listOf(1L))
    }
    @Test fun requestedEpisodeReservesCapacityBeforeAnEarlierPackCanSeedOneHundredSiblings() {
        val series=TitleMetadata("tt0944947","series","Game of Thrones",2011,null,"CINEMETA","tt0944947")
        val episodes=(1..101).map { EpisodeMetadata("tt0944947:1:$it","tt0944947",1,it,"Episode $it",null) }
        val requested=episodes.first()
        val req=VideoRequest.parse("series",requested.videoId)!!
        val other="b".repeat(40)
        val candidates=listOf(hash,other).map { ReleaseCandidate("test",null,"Game.of.Thrones.S01.1080p.WEB.H264",1000,it) }
        `when`(discovery.discover(req)).thenReturn(ContentCandidates("CANDIDATES",MediaContent(series,requested,episodes),candidates))
        `when`(api.cached(anyString(),anyList())).thenReturn(setOf(hash,other))
        val firstInventoryReady=java.util.concurrent.CountDownLatch(1)
        val requestedLinkReady=java.util.concurrent.atomic.AtomicBoolean(false)
        `when`(api.attachCached(anyString(),anyString())).thenAnswer { if(it.arguments[1]==hash)42L else 43L }
        `when`(api.inventory(anyString(),anyLong(),anyString())).thenAnswer { call ->
            if(call.arguments[1]==42L) {
                firstInventoryReady.countDown()
                TorBoxTorrent(42,hash,(2..101).map { TorBoxFile(it.toLong(),"Game.of.Thrones.S01E${it.toString().padStart(2,'0')}.1080p.WEB.H264.mkv",1000) })
            } else {
                assertTrue(firstInventoryReady.await(3,java.util.concurrent.TimeUnit.SECONDS))
                TorBoxTorrent(43,other,listOf(TorBoxFile(1,"Game.of.Thrones.S01E01.1080p.WEB.H264.mkv",1000)))
            }
        }
        val selected=java.util.concurrent.atomic.AtomicInteger()
        `when`(api.links(anyString(),anyLong(),anyList())).thenAnswer { call ->
            val ids=call.arguments[2] as List<*>
            if(call.arguments[1]==43L)requestedLinkReady.set(true)
            else assertTrue(requestedLinkReady.get(),"Sibling link work must wait for requested link resolution")
            selected.addAndGet(ids.size)
            ids.associate { (it as Long) to "https://cdn.example/${call.arguments[1]}/$it" }
        }
        val(a,c)=configuration()
        val response=call(path(a,c,"series",requested.videoId))
        assertEquals("FOUND",response.getHeader("X-Beam-Series-Status"))
        assertEquals(1,json.readTree(response.contentAsString).path("streams").size())
        assertEquals(100,selected.get())
        verify(api).links("alice-key",43L,listOf(1L))
        verify(api,times(2)).inventory(anyString(),anyLong(),anyString())
        val saved=resultCache.get(PlaybackRequest(req,configs.playbackConfiguration(c["id"].toString(),a.id)),"r1",context.getBean(ContentMatchers::class.java).forRequest(req)!!.cacheVersion)!!
        assertFalse(saved.complete)
        assertEquals("LIMIT",saved.pending.single().reason)
        assertEquals(99,saved.pending.single().completedFileIds.size)
        assertEquals(0,saved.pending.single().attempts)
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
        verify(api,times(1)).accountLookup("alice-key",hashes.toSet())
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

    private fun twoCandidates() {
        val other="b".repeat(40)
        `when`(discovery.discover(video)).thenReturn(ContentCandidates("CANDIDATES",MediaContent(title),
            listOf(hash,other).map { ReleaseCandidate("fixture",null,"The.Matrix.1999.1080p.BluRay.x264",1000,it) }))
        `when`(api.cached(anyString(),anyList())).thenReturn(setOf(hash,other))
        `when`(api.findExisting(anyString(),anyString())).thenAnswer {
            val h=it.arguments[1] as String;val id=if(h==hash)42L else 43L
            TorBoxTorrent(id,h,listOf(TorBoxFile(7,"The.Matrix.1999.1080p.BluRay.x264.mkv",if(id==42L)1000 else 1100)))
        }
    }
    private fun saved(a:Account,c:Map<String,Any?>)=resultCache.get(
        PlaybackRequest(video,configs.playbackConfiguration(c["id"].toString(),a.id)),"r1","movie-v4")!!

    @Test fun partialSuccessReusesGoodLinkThenRecoversWithoutRenewingItsExpiry() {
        twoCandidates();val(a,c)=configuration()
        `when`(api.links(anyString(),eq(43L),anyList())).thenThrow(TorBoxFailure("UNAVAILABLE"))
        assertEquals(1,json.readTree(call(path(a,c)).contentAsString).path("streams").size())
        val before=saved(a,c);assertFalse(before.complete);assertEquals(1,before.pending.size)
        assertEquals(0,accounts.store.jdbc.queryForObject("SELECT count(*) FROM content_cache WHERE cache_key LIKE 'beam:torrent:%'",Int::class.java))
        assertEquals("HIT",call(path(a,c)).getHeader("X-Beam-User-Cache"))
        verify(api,times(1)).links(anyString(),eq(42L),anyList())
        now+=31000
        `when`(api.inventory(anyString(),eq(43L),anyString())).thenReturn(TorBoxTorrent(43,"b".repeat(40),listOf(TorBoxFile(7,"The.Matrix.1999.1080p.BluRay.x264.mkv",1100))))
        doReturn(mapOf(7L to "https://cdn.example/recovered")).`when`(api).links(anyString(),eq(43L),anyList())
        assertEquals(2,json.readTree(call(path(a,c)).contentAsString).path("streams").size())
        val after=saved(a,c);assertTrue(after.complete)
        assertEquals(before.files.first().expiresAt,after.files.first { it.media.infoHash==hash }.expiresAt)
        verify(api,times(1)).links(anyString(),eq(42L),anyList())
        verify(api,times(2)).links(anyString(),eq(43L),anyList())
    }

    @Test fun recoveredPrivateResultsCannotHideEarlierPreferenceExcludedReleasesFromOtherConfigurations() {
        val hashes=listOf(hash,"b".repeat(40),"c".repeat(40))
        val names=listOf("The.Matrix.1999.2160p.WEB.H265","The.Matrix.1999.1080p.WEB.H264","The.Matrix.1999.720p.WEB.H264")
        `when`(discovery.discover(video)).thenReturn(ContentCandidates("CANDIDATES",MediaContent(title),hashes.mapIndexed { i,h -> ReleaseCandidate("fixture",null,names[i],1000,h) }))
        `when`(api.cached(anyString(),anyList())).thenReturn(hashes.toSet())
        `when`(api.findExisting(anyString(),anyString())).thenAnswer { call ->
            val i=hashes.indexOf(call.arguments[1]);TorBoxTorrent(42L+i,hashes[i],listOf(TorBoxFile(7,names[i]+".mkv",1000L+i)))
        }
        `when`(api.links(anyString(),eq(44L),anyList())).thenThrow(TorBoxFailure("UNAVAILABLE"))
        val(a,c)=configuration()
        configs.save(a.id,ConfigurationInput("no 4K","torbox",excludedResolutions=listOf("2160p")),c["id"].toString())
        assertEquals(1,json.readTree(call(path(a,c)).contentAsString).path("streams").size())
        assertFalse(saved(a,c).complete)
        now+=31000
        `when`(api.inventory(anyString(),eq(44L),anyString())).thenReturn(TorBoxTorrent(44,hashes[2],listOf(TorBoxFile(7,names[2]+".mkv",1002))))
        doReturn(mapOf(7L to "https://cdn.example/recovered")).`when`(api).links(anyString(),eq(44L),anyList())
        assertEquals(2,json.readTree(call(path(a,c)).contentAsString).path("streams").size())
        assertTrue(saved(a,c).complete)
        assertEquals(0,accounts.store.jdbc.queryForObject("SELECT count(*) FROM content_cache WHERE cache_key LIKE 'beam:torrent:%'",Int::class.java))
        val(b,d)=configuration("bob","bob-key")
        configs.save(b.id,ConfigurationInput("4K only","torbox",excludedResolutions=listOf("1080p","720p","480p","UNKNOWN")),d["id"].toString())
        val response=call(path(b,d))
        assertEquals(1,json.readTree(response.contentAsString).path("streams").size())
        assertTrue(response.contentAsString.contains("2160p"))
        verify(discovery,times(2)).discover(video)
    }
    @Test fun fastTargetCancelsSlowCandidateAndReusesPartialEntry() {
        twoCandidates();val(a,c)=configuration()
        configs.save(a.id,ConfigurationInput("fast","torbox",fastResults=true,targetStreams=1),c["id"].toString())
        val slowEntered=java.util.concurrent.CountDownLatch(1)
        val slowExited=java.util.concurrent.CountDownLatch(1)
        doAnswer { call ->
            if(call.arguments[1]==hash)return@doAnswer TorBoxTorrent(42,hash,listOf(TorBoxFile(7,"The.Matrix.1999.1080p.BluRay.x264.mkv",1000)))
            slowEntered.countDown()
            try { Thread.sleep(20000);error("slow candidate should be cancelled") }
            finally { slowExited.countDown() }
        }.`when`(api).findExisting(anyString(),anyString())
        `when`(api.links(anyString(),eq(42L),anyList())).thenAnswer {
            assertTrue(slowEntered.await(5,java.util.concurrent.TimeUnit.SECONDS));mapOf(7L to "https://cdn.example/fast")
        }
        val started=System.nanoTime()
        assertEquals(1,json.readTree(call(path(a,c)).contentAsString).path("streams").size())
        assertTrue((System.nanoTime()-started)/1e9<10)
        assertEquals(0,slowExited.count)
        assertEquals("TARGET_REACHED",saved(a,c).reason);assertFalse(saved(a,c).complete)
        now+=31000
        assertEquals("HIT",call(path(a,c)).getHeader("X-Beam-User-Cache"))
        verify(api,times(1)).cached(anyString(),anyList())
        verify(api,never()).links(anyString(),eq(43L),anyList())
    }

    @Test fun duplicateStreamsDoNotSatisfyTargetAndFewerThanTargetStillReturn() {
        twoCandidates();val(a,c)=configuration()
        configs.save(a.id,ConfigurationInput("fast","torbox",fastResults=true,targetStreams=3),c["id"].toString())
        `when`(api.findExisting(anyString(),anyString())).thenAnswer {
            TorBoxTorrent(if(it.arguments[1]==hash)42 else 43,it.arguments[1] as String,
                listOf(TorBoxFile(7,"The.Matrix.1999.1080p.BluRay.x264.mkv",1000)))
        }
        assertEquals(1,json.readTree(call(path(a,c)).contentAsString).path("streams").size())
        assertTrue(saved(a,c).complete)
        verify(api,times(2)).links(anyString(),anyLong(),anyList())
    }

    @Test fun adminClearDuringResolutionPreventsRepopulatingClearedResults() {
        val(a,c)=configuration()
        `when`(api.links(anyString(),anyLong(),anyList())).thenAnswer {
            cache.clear("beam:user-torrent:","test-admin","user-torrent")
            mapOf(7L to "https://cdn.example/good")
        }
        assertEquals(1,json.readTree(call(path(a,c)).contentAsString).path("streams").size())
        assertEquals(0,accounts.store.jdbc.queryForObject("SELECT count(*) FROM content_cache WHERE cache_key LIKE 'beam:user-torrent:%' OR cache_key LIKE 'beam:torrent:%'",Int::class.java))
    }

    @Test fun recoveryAuthenticationFailureDoesNotReturnOrKeepOldPartialEntry() {
        twoCandidates();val(a,c)=configuration()
        `when`(api.links(anyString(),eq(43L),anyList())).thenThrow(TorBoxFailure("UNAVAILABLE"))
        call(path(a,c));now+=31000
        `when`(api.cached(anyString(),anyList())).thenThrow(TorBoxFailure("INVALID_CREDENTIALS"))
        val response=call(path(a,c))
        assertEquals("INVALID_CREDENTIALS",response.getHeader("X-Beam-Movie-Status"))
        assertEquals(0,json.readTree(response.contentAsString).path("streams").size())
        assertNull(resultCache.get(PlaybackRequest(video,configs.playbackConfiguration(c["id"].toString(),a.id)),"r1","movie-v4"))
    }

    @Test fun fastSettingsAreTorBoxOnlyAndRejectImpossibleTargets() {
        val(a,c)=configuration()
        assertThrows(ApiError::class.java) { configs.save(a.id,ConfigurationInput("bad","premiumize","key",fastResults=true)) }
        assertThrows(ApiError::class.java) { configs.save(a.id,ConfigurationInput("bad","torbox","key",excludedResolutions=listOf("2160p","1080p","720p","480p"),maxStreamsPerResolution=1,fastResults=true,targetStreams=2)) }
        configs.save(a.id,ConfigurationInput("fast","torbox",fastResults=true,targetStreams=2),c["id"].toString())
        val updated=configs.playbackConfiguration(c["id"].toString(),a.id)
        assertTrue(updated.preferences.fastResults);assertEquals(2,updated.preferences.targetStreams)
    }

    @Test fun repeatedFailureBacksOffAndDoesNotExtendSuccessfulLinks() {
        twoCandidates();val(a,c)=configuration()
        `when`(api.links(anyString(),eq(43L),anyList())).thenThrow(TorBoxFailure("UNAVAILABLE"))
        call(path(a,c));val initial=saved(a,c);assertEquals(now+30000,initial.pending.single().retryAt)
        now+=31000
        `when`(api.inventory(anyString(),eq(43L),anyString())).thenReturn(TorBoxTorrent(43,"b".repeat(40),listOf(TorBoxFile(7,"The.Matrix.1999.1080p.BluRay.x264.mkv",1100))))
        call(path(a,c));val second=saved(a,c)
        assertEquals(now+60000,second.pending.single().retryAt)
        assertEquals(initial.files.single().expiresAt,second.files.single().expiresAt)
        now+=30000;assertEquals("HIT",call(path(a,c)).getHeader("X-Beam-User-Cache"))
        verify(api,times(2)).links(anyString(),eq(43L),anyList())
    }

    @Test fun expiredMemberOfCompleteResultIsRefreshedWithoutRenewingOtherMember() {
        twoCandidates();val(a,c)=configuration();call(path(a,c))
        val request=PlaybackRequest(video,configs.playbackConfiguration(c["id"].toString(),a.id))
        val initial=saved(a,c)
        val short=initial.files.map { if(it.media.infoHash==hash)TorBoxSavedFile(it.content,it.media,it.torrentId,it.fileId,it.url,it.resolvedAt,now+1000,it.packDerived) else it }
        assertTrue(resultCache.commit(resultCache.generation(),{true}) {
            resultCache.save(request,"r1","movie-v4",TorBoxSavedResult(initial.content,short,emptyList(),initial.candidates,initial.settledHashes,true,0,0,"COMPLETE",now,now),now)
        })
        now+=2000
        `when`(api.inventory(anyString(),eq(42L),anyString())).thenReturn(TorBoxTorrent(42,hash,listOf(TorBoxFile(7,"The.Matrix.1999.1080p.BluRay.x264.mkv",1000))))
        call(path(a,c))
        val next=saved(a,c)
        assertEquals(initial.files.first { it.media.infoHash!=hash }.expiresAt,next.files.first { it.media.infoHash!=hash }.expiresAt)
        assertTrue(next.files.first { it.media.infoHash==hash }.expiresAt>now+1000)
        verify(api,times(2)).links(anyString(),eq(42L),anyList())
        verify(api,times(1)).links(anyString(),eq(43L),anyList())
    }

    @Test fun incompleteDiscoveryRetriesWithoutReResolvingKnownSuccess() {
        val(a,c)=configuration()
        val candidate=ReleaseCandidate("fixture",null,"The.Matrix.1999.1080p.BluRay.x264",1000,hash)
        `when`(discovery.discover(video)).thenReturn(ContentCandidates("CANDIDATES",MediaContent(title),listOf(candidate),false))
        call(path(a,c));assertFalse(saved(a,c).discoveryComplete)
        now+=31000
        `when`(discovery.discover(video)).thenReturn(ContentCandidates("CANDIDATES",MediaContent(title),listOf(candidate),true))
        call(path(a,c));assertTrue(saved(a,c).complete)
        verify(api,times(1)).links(anyString(),anyLong(),anyList())
        verify(discovery,times(2)).discover(video)
    }

    @Test fun providerCacheCheckPrecedesTwentyCandidateInventoryLimit() {
        val(a,c)=configuration()
        val hashes=(1..21).map { it.toString(16).padStart(40,'0') }
        `when`(discovery.discover(video)).thenReturn(ContentCandidates("CANDIDATES",MediaContent(title),hashes.map {
            ReleaseCandidate("fixture",null,"The.Matrix.1999.1080p.BluRay.x264",1000,it)
        }))
        `when`(api.cached(anyString(),anyList())).thenReturn(setOf(hashes.last()))
        doReturn(TorBoxTorrent(42,hashes.last(),
            listOf(TorBoxFile(7,"The.Matrix.1999.1080p.BluRay.x264.mkv",1000)))).`when`(api).findExisting(anyString(),anyString())
        assertEquals(1,json.readTree(call(path(a,c)).contentAsString).path("streams").size())
        verify(api).cached(anyString(),eq(hashes)?:emptyList())
        verify(api,times(1)).findExisting(anyString(),anyString())
    }

}
