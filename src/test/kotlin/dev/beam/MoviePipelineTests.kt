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
class MoviePipelineTests {
    companion object {
        private val dir=Files.createTempDirectory("beam-movies-")
        private val key=Files.createTempDirectory("beam-movies-key-").resolve("master.key")
        @JvmStatic @DynamicPropertySource fun props(r:DynamicPropertyRegistry) {
            r.add("beam.data-dir") { dir.toString() };r.add("spring.datasource.url") { "jdbc:sqlite:"+dir.resolve("beam.db") };r.add("beam.master-key-file") { key.toString() }
        }
    }
    @Autowired lateinit var context:WebApplicationContext
    @Autowired lateinit var accounts:Accounts
    @Autowired lateinit var configs:Configurations
    @Autowired lateinit var prowlarr:ProwlarrConfiguration
    @Autowired lateinit var cache:ContentCache
    @Autowired lateinit var torrentLinks:TorrentLinkResolver
    @MockitoBean lateinit var torrentLinkHttp:TorrentLinkHttp
    @Test fun resolvedIdentityUsesSharedIndexerCacheWithoutCredentialBearingUrls() {
        prowlarr.save(ProwlarrInput("http://prowlarr.example","secret-key",true),"test")
        val connection=prowlarr.connection()!!
        val hash="ab".repeat(20)
        `when`(torrentLinkHttp.get(java.net.URI("http://prowlarr.example/7/download?link=reference"),"secret-key"))
            .thenReturn(MetadataHttpResponse(302,byteArrayOf(),"magnet:?xt=urn:btih:$hash"))
        val url="http://prowlarr.example/7/download?apikey=secret-key&link=reference"
        assertEquals(hash,torrentLinks.resolve(connection,7,url))
        assertEquals(hash,torrentLinks.resolve(connection,7,url))
        verify(torrentLinkHttp,times(1)).get(java.net.URI("http://prowlarr.example/7/download?link=reference"),"secret-key")
        val rows=accounts.store.jdbc.queryForList("SELECT cache_key,payload FROM content_cache WHERE cache_key LIKE 'beam:indexer:prowlarr:identity:%'")
        assertEquals(1,rows.size)
        assertFalse(rows.toString().contains("secret-key"))
        assertFalse(rows.toString().contains("download?"))
        cache.clear("beam:indexer:","test","indexer")
        assertEquals(hash,torrentLinks.resolve(connection,7,url))
        verify(torrentLinkHttp,times(2)).get(java.net.URI("http://prowlarr.example/7/download?link=reference"),"secret-key")
    }
    @Autowired lateinit var history:SearchHistory
    @Autowired lateinit var telemetry:BeamTelemetry
    @MockitoBean lateinit var provider:PremiumizeApi
    @MockitoBean lateinit var policy:PremiumizeCachePolicy
    @MockitoBean lateinit var anime:AnimeMappingResolver
    @MockitoBean lateinit var metadata:MetadataResolver
    @MockitoBean lateinit var http:ProwlarrHttp
    @MockitoBean lateinit var directory:ProwlarrIndexerDirectory
    private val json=JsonMapper.builder().build()
    private val a="a".repeat(40);private val b="b".repeat(40);private val c="c".repeat(40)
    private val request=VideoRequest.parse("movie","tt0133093")!!
    private val title=TitleMetadata("tt0133093","movie","The Matrix",1999,null,"CINEMETA","tt0133093")
    private fun response(text:String)=MetadataHttpResponse(200,text.toByteArray())
    @Test fun partialPrivateCacheBrieflyReusesSuccessThenRetriesFailedIndexer() {
        `when`(directory.list(any(ProwlarrConnection::class.java)?:ProwlarrConnection(ProwlarrSettings("http://example",true,true,SearchMode.GENERIC),"test"),anyLong()))
            .thenReturn(listOf(SearchIndexer(2,"Healthy"),SearchIndexer(5,"Failed")))
        val healthy=java.util.concurrent.atomic.AtomicInteger();val failed=java.util.concurrent.atomic.AtomicInteger()
        `when`(http.get(any(java.net.URI::class.java)?:java.net.URI("http://example"),anyString())).thenAnswer {
            if((it.arguments[0] as java.net.URI).rawQuery.contains("indexerIds=5")) {
                failed.incrementAndGet();MetadataHttpResponse(503,byteArrayOf())
            } else { healthy.incrementAndGet();response("""[{"title":"The.Matrix.1999.1080p.BluRay.x264-A","infoHash":"$a"}]""") }
        }
        val(owner,cfg)=config();val endpoint=path(owner,cfg)
        assertTrue(json.readTree(call(endpoint).contentAsString).path("streams").size()>0)
        assertTrue(json.readTree(call(endpoint).contentAsString).path("streams").size()>0)
        assertEquals(1,healthy.get());assertEquals(1,failed.get())
        val row=accounts.store.jdbc.queryForMap("SELECT expires_at,private_value FROM content_cache WHERE cache_key LIKE 'beam:user-torrent:%'")
        assertEquals(1,(row["private_value"] as Number).toInt())
        assertTrue((row["expires_at"] as Number).toLong()<=System.currentTimeMillis()+60000)
        assertEquals(0,accounts.store.jdbc.queryForObject("SELECT count(*) FROM content_cache WHERE cache_key LIKE 'beam:torrent:%'",Int::class.java))
        accounts.store.jdbc.update("UPDATE content_cache SET expires_at=0 WHERE cache_key LIKE 'beam:user-torrent:%'")
        assertTrue(json.readTree(call(endpoint).contentAsString).path("streams").size()>0)
        assertEquals(1,healthy.get());assertEquals(2,failed.get())
    }
    @Test fun premiumizeFastModeConsumesCompletionsAndCancelsSlowWorkBeforeSchedulingMore() {
        val hashes=(1..8).map { it.toString().padStart(40,'0') }
        `when`(http.get(any(java.net.URI::class.java)?:java.net.URI("http://example"),anyString())).thenReturn(response(
            hashes.mapIndexed { i,h -> """{"title":"The.Matrix.1999.1080p.BluRay.x264-G$i","infoHash":"$h"}""" }.joinToString(",","[","]")))
        `when`(provider.cached(anyString(),anyList())).thenReturn(CacheAvailability("OK",hashes.toSet()))
        val slowStarted=java.util.concurrent.CountDownLatch(3)
        val interrupted=java.util.concurrent.atomic.AtomicInteger()
        val calls=java.util.concurrent.atomic.AtomicInteger()
        `when`(provider.files(anyString(),anyString())).thenAnswer { invocation ->
            calls.incrementAndGet()
            if(invocation.arguments[1]==hashes[3]) {
                assertTrue(slowStarted.await(3,java.util.concurrent.TimeUnit.SECONDS))
                ProviderFiles("OK",listOf(ProviderFile("The.Matrix.1999.1080p.BluRay.x264.mkv",1000,"https://cdn.example/fast")))
            } else {
                slowStarted.countDown()
                try { Thread.sleep(30000);ProviderFiles("UNAVAILABLE") }
                catch(e:InterruptedException) { interrupted.incrementAndGet();throw e }
            }
        }
        val(owner,cfg)=config()
        configs.save(owner.id,ConfigurationInput("fast","premiumize",maxFileSizeBytes=2000,fastResults=true,targetStreams=1),cfg["id"].toString())
        val endpoint=path(owner,cfg)
        val result=call(endpoint)
        assertEquals(1,json.readTree(result.contentAsString).path("streams").size())
        assertEquals(4,calls.get());assertEquals(3,interrupted.get())
        assertEquals(1,json.readTree(call(endpoint).contentAsString).path("streams").size())
        assertEquals(4,calls.get())
        assertEquals(0,accounts.store.jdbc.queryForObject("SELECT count(*) FROM content_cache WHERE cache_key LIKE 'beam:torrent:%'",Int::class.java))
        val entries=history.page(null,10)["entries"] as List<*>
        val first=entries.filterIsInstance<SearchHistoryEntry>().first { !it.cacheHit }
        assertEquals(1,first.counts["TARGET_REACHED"])
        assertEquals(0,first.counts["PROVIDER_FAILED"])
    }
    @Test fun fastPriorityAdmitsEligibleQualityBeyondOriginalTwentyCandidateWindow() {
        val hashes=(1..21).map { it.toString().padStart(40,'0') }
        `when`(http.get(any(java.net.URI::class.java)?:java.net.URI("http://example"),anyString())).thenReturn(response(
            hashes.mapIndexed { i,h -> """{"title":"The.Matrix.1999.${if(i==20) "2160p" else "720p"}.WEB.x264","infoHash":"$h"}""" }.joinToString(",","[","]")))
        `when`(provider.cached(anyString(),anyList())).thenReturn(CacheAvailability("OK",hashes.toSet()))
        `when`(provider.files(anyString(),anyString())).thenReturn(ProviderFiles("OK"))
        `when`(provider.files(anyString(),eq(hashes.last())?:hashes.last())).thenReturn(ProviderFiles("OK",
            listOf(ProviderFile("The.Matrix.1999.2160p.WEB.x264.mkv",1000,"https://cdn.example/preferred"))))
        val(owner,cfg)=config()
        configs.save(owner.id,ConfigurationInput("preferred","premiumize",maxFileSizeBytes=2000,
            excludedResolutions=listOf("720p"),fastResults=true,targetStreams=1),cfg["id"].toString())
        val response=call(path(owner,cfg))
        assertEquals(1,json.readTree(response.contentAsString).path("streams").size())
        assertTrue(response.contentAsString.contains("preferred"))
        verify(provider).files(anyString(),eq(hashes.last())?:hashes.last())
        assertEquals(0,accounts.store.jdbc.queryForObject("SELECT count(*) FROM content_cache WHERE cache_key LIKE 'beam:torrent:%'",Int::class.java))
    }
    @Test fun premiumizeFastTargetCountsOnlyUniquePreferenceEligibleStreams() {
        val hashes=(1..5).map { it.toString().padStart(40,'0') }
        `when`(http.get(any(java.net.URI::class.java)?:java.net.URI("http://example"),anyString())).thenReturn(response(
            hashes.mapIndexed { i,h -> """{"title":"The.Matrix.1999.${if(i==4) "720p" else "1080p"}.BluRay.x264-G$i","infoHash":"$h"}""" }.joinToString(",","[","]")))
        `when`(provider.cached(anyString(),anyList())).thenReturn(CacheAvailability("OK",hashes.toSet()))
        `when`(provider.files(anyString(),anyString())).thenAnswer { invocation ->
            val i=hashes.indexOf(invocation.arguments[1])
            val path=if(i==4)"The.Matrix.1999.720p.BluRay.x264.mkv" else "The.Matrix.1999.1080p.BluRay.x264.mkv"
            ProviderFiles("OK",listOf(ProviderFile(path,if(i==0)9000 else 1000,"https://cdn.example/$i")))
        }
        val(owner,cfg)=config()
        configs.save(owner.id,ConfigurationInput("fast","premiumize",maxFileSizeBytes=2000,fastResults=true,targetStreams=2),cfg["id"].toString())
        assertEquals(2,json.readTree(call(path(owner,cfg)).contentAsString).path("streams").size())
        verify(provider).files(anyString(),eq(hashes.last())?:hashes.last())
    }
    @Test fun rejectedPartialDiscoveryIsUnavailableRatherThanNotFound() {
        `when`(directory.list(any(ProwlarrConnection::class.java)?:ProwlarrConnection(ProwlarrSettings("http://example",true,true,SearchMode.GENERIC),"test"),anyLong()))
            .thenReturn(listOf(SearchIndexer(2,"Healthy"),SearchIndexer(5,"Failed")))
        `when`(http.get(any(java.net.URI::class.java)?:java.net.URI("http://example"),anyString())).thenAnswer {
            if((it.arguments[0] as java.net.URI).rawQuery.contains("indexerIds=5"))MetadataHttpResponse(503,byteArrayOf())
            else response("""[{"title":"Other Movie 2001","infoHash":"$a"}]""")
        }
        val(owner,cfg)=config();call(path(owner,cfg))
        val entry=(history.page(null,10)["entries"] as List<*>).first() as SearchHistoryEntry
        assertEquals("UNAVAILABLE",entry.outcome)
        assertTrue((entry.counts["INCOMPLETE_DISCOVERY"]?:0)>0)
        verify(provider,never()).cached(anyString(),anyList())
    }
    @BeforeEach fun setup() {
        `when`(directory.list(any(ProwlarrConnection::class.java)?:ProwlarrConnection(ProwlarrSettings("http://example",true,true,SearchMode.GENERIC),"test"),anyLong())).thenReturn(listOf(SearchIndexer(2,"Test indexer")))
        val jdbc=accounts.store.jdbc
        jdbc.update("DELETE FROM search_history");jdbc.update("DELETE FROM content_cache");jdbc.update("DELETE FROM configurations");jdbc.update("DELETE FROM accounts");jdbc.update("DELETE FROM prowlarr_connection")
        `when`(policy.linkCacheTtlSeconds).thenReturn(3600)
        `when`(metadata.resolve(request)).thenReturn(MetadataResolution(ResolutionStatus.FOUND,title))
        prowlarr.save(ProwlarrInput("http://prowlarr.example","indexer-secret",true),"TEST")
        `when`(http.get(any(java.net.URI::class.java)?:java.net.URI("http://example"),anyString())).thenReturn(response("""[
            {"title":"The.Matrix.1999.1080p.BluRay.x264-A","size":1000,"infoHash":"$a"},
            {"title":"The.Matrix.1999.1080p.BluRay.x264-B","size":1000,"infoHash":"$b"},
            {"title":"The.Matrix.1999.720p.WEB.x264-C","size":3000,"infoHash":"$c"}
        ]"""))
        `when`(provider.cached(anyString(),anyList())).thenReturn(CacheAvailability("OK",setOf(a,c)))
        `when`(provider.files(anyString(),(eq(a)?:a))).thenAnswer { ProviderFiles("OK",listOf(ProviderFile("The.Matrix.1999.1080p.BluRay.x264.mkv",1000,"https://cdn.example/${it.arguments[0]}/a"))) }
        `when`(provider.files(anyString(),(eq(c)?:c))).thenAnswer { ProviderFiles("OK",listOf(ProviderFile("The.Matrix.1999.720p.WEB.x264.mkv",3000,"https://cdn.example/${it.arguments[0]}/c"))) }
    }
    private fun config(name:String="alice",secret:String="alice-secret"):Pair<Account,Map<String,Any?>> {
        val account=accounts.create(name,"USER","a long movie test password",false,"TEST")
        accounts.store.jdbc.update("UPDATE accounts SET mfa_secret=? WHERE id=?",accounts.secrets.encrypt("EXAMPLE","mfa:"+account.id),account.id)
        return accounts.store.account(account.id)!! to configs.save(account.id,ConfigurationInput(name,"premiumize",secret,2000))
    }
    private fun path(account:Account,config:Map<String,Any?>)=java.net.URI(configs.installation(account,config["id"].toString())["manifestUrl"]!!).path.replace("manifest.json","stream/movie/tt0133093.json")
    private fun call(path:String,expected:Int=200):org.springframework.mock.web.MockHttpServletResponse {
        val mvc=MockMvcBuilders.webAppContextSetup(context).apply<org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder>(springSecurity()).build()
        val response=mvc.perform(get(path)).andReturn().response
        assertEquals(expected,response.status);return response
    }
    private val seriesTitle=TitleMetadata("tt0944947","series","Game of Thrones",2011,null,"CINEMETA","tt0944947")
    private val seriesRequest=VideoRequest.parse("series","tt0944947:1:2")!!
    private val episode=EpisodeMetadata("tt0944947:1:2","tt0944947",1,2,"The Kingsroad",null)
    private fun seriesFixture() {
        `when`(metadata.resolve(seriesRequest)).thenReturn(MetadataResolution(ResolutionStatus.FOUND,seriesTitle,episode))
        `when`(http.get(any(java.net.URI::class.java)?:java.net.URI("http://example"),anyString())).thenReturn(response("""[
            {"title":"Game.of.Thrones.S01E02.1080p.BluRay.x264-A","infoHash":"$a"},
            {"title":"Game.of.Thrones.S01.1080p.BluRay.x264-PACK","infoHash":"$b"},
            {"title":"Game.of.Thrones.S01E02.720p.WEB.x264-C","infoHash":"$c"}
        ]"""))
        `when`(provider.cached(anyString(),anyList())).thenReturn(CacheAvailability("OK",setOf(a,c)))
        `when`(provider.files(anyString(),(eq(a)?:a))).thenAnswer { ProviderFiles("OK",listOf(
            ProviderFile("Game.of.Thrones.S01E02.1080p.BluRay.x264.mkv",1000,"https://cdn.example/${it.arguments[0]}/episode-a"))) }
        `when`(provider.files(anyString(),(eq(c)?:c))).thenAnswer { ProviderFiles("OK",listOf(
            ProviderFile("Game.of.Thrones.S01E02.720p.WEB.x264.mkv",3000,"https://cdn.example/${it.arguments[0]}/episode-c"))) }
    }
    private fun seriesPath(owner:Account,cfg:Map<String,Any?>)=path(owner,cfg).replace("movie/tt0133093","series/tt0944947:1:2")
    @Test fun animeUsesVerifiedNumberAndRevalidatesSharedCachedEvidence() {
        val video=VideoRequest.parse("series","tt0388629:19:8")!!
        val animeTitle=TitleMetadata("tt0388629","series","One Piece",1999,null,"cinemeta","tt0388629")
        val episode=EpisodeMetadata(video.videoId,animeTitle.imdbId,19,8,"Pudding","2017-05-07T14:15:00Z",6039176)
        val base=MediaContent(animeTitle,episode,listOf(episode))
        val mapping=VerifiedAnimeEpisode(video.videoId,6039176,787,"2017-05-07","https://api.ani.zip/mappings?imdb_id=tt0388629",System.currentTimeMillis())
        `when`(metadata.resolve(video)).thenReturn(MetadataResolution(ResolutionStatus.FOUND,animeTitle,episode,seasonEpisodes=listOf(episode)))
        `when`(anime.enrich(base)).thenReturn(base.copy(animeMappings=listOf(mapping)))
        `when`(http.get(any(java.net.URI::class.java)?:java.net.URI("http://example"),anyString())).thenAnswer { invocation ->
            val uri=invocation.arguments[0] as java.net.URI
            response(if(uri.rawQuery.contains("One+Piece+787")) """[{"title":"[Group] One Piece 787 1080p","infoHash":"$a"}]""" else "[]")
        }
        `when`(provider.files(anyString(),eq(a)?:a)).thenReturn(ProviderFiles("OK",listOf(ProviderFile("[Group] One Piece 787 1080p.mkv",1000,"https://cdn.example/anime"))))
        val (owner,cfg)=config()
        val endpoint=path(owner,cfg).replace("movie/tt0133093","series/${video.videoId}")
        val result=call(endpoint)
        assertEquals(1,json.readTree(result.contentAsString).path("streams").size())
        val saved=cache.get("beam:torrent:series:${video.videoId}",TorrentEntry::class.java,"series-anime-v2:discovery-v3:1")!!
        assertEquals(787,saved.animeMappings.single().absoluteNumber)
        val attempts=((history.page(null,10)["entries"] as List<*>).first() as SearchHistoryEntry).discovery
        assertTrue(attempts.any { it.strategy=="ABSOLUTE_EPISODE" && it.query=="One Piece 787" })
        cache.clear("beam:user-torrent:","TEST","test")
        clearInvocations(http)
        assertEquals(1,json.readTree(call(endpoint).contentAsString).path("streams").size())
        verifyNoInteractions(http)
    }
    @Test fun grandTourRejectsOldEpisodeAndBypassesPreviouslyValidatedCaches() {
        val reboot=TitleMetadata("tt44974627","series","The Grand Tour",2026,null,"CINEMETA","tt44974627")
        val video=VideoRequest.parse("series","tt44974627:1:3")!!
        val ep=EpisodeMetadata(video.videoId,reboot.imdbId,1,3,"It's OK to Be Kei","2026-09-04T00:00:00Z")
        `when`(metadata.resolve(video)).thenReturn(MetadataResolution(ResolutionStatus.FOUND,reboot,ep))
        `when`(http.get(any(java.net.URI::class.java)?:java.net.URI("http://example"),anyString())).thenReturn(response("""[
            {"title":"The.Grand.Tour.S01E03.1080p.WEB.x264-A","infoHash":"$a"},
            {"title":"The.Grand.Tour.S01E03.1080p.WEB.x264-B","infoHash":"$b","publishDate":"2016-12-07T05:49:50Z"},
            {"title":"The.Grand.Tour.S01E03.1080p.WEB.x264-C","infoHash":"$c","imdbId":44974627,"publishDate":"2026-09-04T00:00:00Z"}
        ]"""))
        `when`(provider.files(anyString(),(eq(a)?:a))).thenReturn(ProviderFiles("OK",listOf(
            ProviderFile("The.Grand.Tour.S01E03.Opera.Art.and.Donuts.1080p.WEB.x264.mkv",1000,"https://cdn.example/wrong"))))
        `when`(provider.files(anyString(),(eq(c)?:c))).thenReturn(ProviderFiles("OK",listOf(
            ProviderFile("The.Grand.Tour.S01E03.Its.OK.to.Be.Kei.1080p.WEB.x264.mkv",1000,"https://cdn.example/correct"))))
        val(owner,cfg)=config();val id=cfg["id"].toString()
        val revision=(configs.owned(id,owner.id)["revision"] as Number).toLong()
        val key="beam:user-torrent:${owner.id}:$id:series:${video.videoId}"
        cache.put(key,mapOf("streams" to listOf(mapOf("name" to "wrong","description" to "old cache",
            "url" to "https://cdn.example/stale-wrong","behaviorHints" to emptyMap<String,String>()))),
            31536000,"streams-v3:single-episode-v1:1:$revision:3600",true)
        val sharedKey="beam:torrent:series:${video.videoId}"
        cache.put(sharedKey,TorrentEntry(reboot,emptyList(),ep),86400,"single-episode-v1:1")
        val endpoint=path(owner,cfg).replace("movie/tt0133093","series/${video.videoId}")
        val first=call(endpoint)
        val streams=json.readTree(first.contentAsString).path("streams")
        assertEquals(1,streams.size())
        assertEquals("https://cdn.example/correct",streams[0].path("url").asText())
        assertEquals("It's OK to Be Kei | 1080p",streams[0].path("name").asText())
        assertTrue(streams[0].path("description").asText().startsWith("S01E03 \u00b7 "))
        val filename="The.Grand.Tour.S01E03.Its.OK.to.Be.Kei.1080p.WEB.x264.mkv"
        assertTrue(streams[0].path("description").asText().endsWith("\n$filename"))
        assertEquals(filename,streams[0].path("behaviorHints").path("filename").asText())
        verify(provider).cached(anyString(),eq(listOf(a,c))?:emptyList())
        verify(provider,never()).files(anyString(),eq(b)?:b)
        verify(metadata).resolve(video)
        val shared=cache.get(sharedKey,TorrentEntry::class.java,"series-anime-v2:discovery-v3:1")!!
        assertEquals(listOf(c),shared.candidates.map { it.infoHash })
        assertEquals(ReleaseEvidence("tt44974627","2026-09-04T00:00:00Z"),shared.candidates.single().evidence)
        val repeat=call(endpoint)
        assertEquals("HIT",repeat.getHeader("X-Beam-User-Cache"))
        assertFalse(repeat.contentAsString.contains("wrong"))
        accounts.store.jdbc.update("DELETE FROM content_cache WHERE cache_key=?",key)
        val sharedRepeat=call(endpoint)
        assertTrue(sharedRepeat.contentAsString.contains("https://cdn.example/correct"))
        verify(metadata,times(1)).resolve(video)
    }
    @Test fun singleEpisodePlaybackSharesPipelineButIsolatesIdentityUsersAndPreferences() {
        seriesFixture()
        val(owner,cfg)=config();val path=seriesPath(owner,cfg)
        val first=call(path);val streams=json.readTree(first.contentAsString).path("streams")
        assertEquals("FOUND",first.getHeader("X-Beam-Series-Status"))
        assertEquals(1,streams.size());assertTrue(streams[0].path("description").asText().endsWith("\nGame.of.Thrones.S01E02.1080p.BluRay.x264.mkv"))
        assertTrue(streams[0].path("url").asText().contains("alice-secret/episode-a"))
        verify(provider,never()).files(anyString(),(eq(b)?:b))
        assertEquals("HIT",call(path).getHeader("X-Beam-User-Cache"))
        val shared=cache.get("beam:torrent:series:tt0944947:1:2",TorrentEntry::class.java,"series-anime-v2:discovery-v3:1")!!
        assertEquals(episode,shared.episode);assertEquals(2,shared.candidates.size)
        assertNull(cache.get("beam:torrent:series:tt0944947:1:3",TorrentEntry::class.java,"series-anime-v2:discovery-v3:1"))
        configs.save(owner.id,ConfigurationInput("alice","premiumize",maxFileSizeBytes=4000),cfg["id"].toString())
        assertEquals(2,json.readTree(call(path).contentAsString).path("streams").size())
        verify(metadata,times(1)).resolve(seriesRequest)
        val(other,otherCfg)=config("bob","bob-secret")
        val otherResponse=call(seriesPath(other,otherCfg)).contentAsString
        assertTrue(otherResponse.contains("bob-secret"));assertFalse(otherResponse.contains("alice-secret"))
        call(path.replace(cfg["id"].toString(),otherCfg["id"].toString()),404)
        val third=VideoRequest.parse("series","tt0944947:1:3")!!
        `when`(metadata.resolve(third)).thenReturn(MetadataResolution(ResolutionStatus.FOUND,seriesTitle,episode.copy(videoId=third.videoId,episode=3)))
        assertEquals(0,json.readTree(call(path.replace(":1:2",":1:3")).contentAsString).path("streams").size())
        assertEquals(0,json.readTree(call(path.replace(":1:2",":1:0")).contentAsString).path("streams").size())
        val payloads=accounts.store.jdbc.queryForList("SELECT payload FROM content_cache")
        assertTrue(payloads.none { it["payload"].toString().contains("cdn.example") || it["payload"].toString().contains("alice-secret") })
        accounts.store.jdbc.update("UPDATE accounts SET key_hash='rotated' WHERE id=?",owner.id)
        call(path,401)
    }
    @Test fun seriesRejectsMultiVideoPackAndDoesNotCacheEmptyOrFailedProviderResponses() {
        seriesFixture();val(owner,cfg)=config();val path=seriesPath(owner,cfg)
        `when`(provider.cached(anyString(),anyList())).thenReturn(CacheAvailability("OK",setOf(a)))
        `when`(provider.files(anyString(),(eq(a)?:a))).thenReturn(ProviderFiles("OK",listOf(
            ProviderFile("Game.of.Thrones.S01E02.mkv",1000,"https://cdn.example/a"),
            ProviderFile("Game.of.Thrones.S01E03.mkv",1000,"https://cdn.example/b"))))
        assertEquals(0,json.readTree(call(path).contentAsString).path("streams").size())
        assertEquals(0,accounts.store.jdbc.queryForObject("SELECT count(*) FROM content_cache WHERE cache_key LIKE 'beam:torrent:%' OR cache_key LIKE 'beam:user-torrent:%'",Int::class.java))
        `when`(provider.files(anyString(),(eq(a)?:a))).thenReturn(ProviderFiles("UNAVAILABLE"))
        assertEquals(0,json.readTree(call(path).contentAsString).path("streams").size())
        `when`(provider.cached(anyString(),anyList())).thenReturn(CacheAvailability("OK"))
        clearInvocations(provider)
        assertEquals(0,json.readTree(call(path).contentAsString).path("streams").size())
        verify(provider,never()).files(anyString(),anyString())
    }
    @Test fun previousPresentationCacheIsRefreshedToShowActualFilename() {
        val(owner,cfg)=config();val id=cfg["id"].toString()
        val revision=(configs.owned(id,owner.id)["revision"] as Number).toLong()
        cache.put("beam:user-torrent:${owner.id}:$id:movie:tt0133093",
            mapOf("streams" to listOf(mapOf("name" to "beam | 1080p","description" to "Existing movie",
                "url" to "https://cdn.example/existing","behaviorHints" to mapOf("filename" to "existing.mkv")))),
            3600,"streams-v3:movie-v4:discovery-v3:1:$revision:3600",true)
        val result=call(path(owner,cfg))
        assertFalse(result.contentAsString.contains("https://cdn.example/existing"))
        val stream=json.readTree(result.contentAsString).path("streams")[0]
        assertTrue(stream.path("description").asText().endsWith("\nThe.Matrix.1999.1080p.BluRay.x264.mkv"))
        verify(metadata).resolve(request)
    }
    @Test fun providerCacheNamespacesKeepPrivateAndProviderSpecificFactsIsolated() {
        val(owner,cfg)=config();val settings=configs.playbackConfiguration(cfg["id"].toString(),owner.id)
        val caches=ProviderCaches(cache)
        val premiumize=caches.session("premiumize",PlaybackRequest(request,settings),"1","movie-v4",3600)
        val otherConfig=PlaybackConfiguration(settings.id,settings.ownerId,"alternative",settings.revision,settings.name,settings.preferences,
            ProviderCredential { "synthetic" })
        val other=caches.session("alternative",PlaybackRequest(request,otherConfig),"1","movie-v4",3600)
        val files=listOf(ValidatedMedia(a,"The.Matrix.1999.1080p.BluRay.x264","movie.mkv",1000,MediaFacts()))
        premiumize.saveContent(MediaContent(title),files)
        premiumize.saveStreams(listOf(PlayableStream("Beam","Movie","https://cdn.example/private",emptyMap())))
        assertNull(other.content());assertNull(other.streams())
        other.saveContent(MediaContent(title),files)
        other.saveStreams(listOf(PlayableStream("Other","Movie","https://cdn.example/other",emptyMap())))
        assertEquals("https://cdn.example/private",premiumize.streams()!!.single().url)
        val rows=accounts.store.jdbc.queryForList("SELECT cache_key,payload FROM content_cache")
        assertTrue(rows.none { it["payload"].toString().contains("cdn.example") })
        assertTrue(rows.any { it["cache_key"].toString().startsWith("beam:torrent:alternative:") })
    }
    @Test fun upstreamFailureRemainsDistinctFromNoMatchAndNeverPoisonsContentCaches() {
        val(owner,cfg)=config();val path=path(owner,cfg)
        `when`(provider.files(anyString(),anyString())).thenReturn(ProviderFiles("UNAVAILABLE"))
        val failed=call(path)
        assertEquals("UNAVAILABLE",failed.getHeader("X-Beam-Movie-Status"))
        assertEquals(0,json.readTree(failed.contentAsString).path("streams").size())
        assertEquals(0,accounts.store.jdbc.queryForObject("SELECT count(*) FROM content_cache WHERE cache_key LIKE 'beam:torrent:%'",Int::class.java))
        assertEquals(0,accounts.store.jdbc.queryForObject("SELECT count(*) FROM content_cache WHERE cache_key LIKE 'beam:user-torrent:%'",Int::class.java))
    }
    @Test fun configurationChangedDuringProviderWorkCannotReturnOrCacheStalePrivateResults() {
        val(owner,cfg)=config();val id=cfg["id"].toString()
        `when`(provider.cached(anyString(),anyList())).thenReturn(CacheAvailability("OK",setOf(a)))
        `when`(provider.files(anyString(),(eq(a)?:a))).thenAnswer {
            configs.save(owner.id,ConfigurationInput("changed","premiumize",maxFileSizeBytes=500),id)
            ProviderFiles("OK",listOf(ProviderFile("The.Matrix.1999.1080p.BluRay.x264.mkv",1000,"https://cdn.example/old")))
        }
        val response=call(path(owner,cfg))
        assertEquals("CONFIGURATION_CHANGED",response.getHeader("X-Beam-Movie-Status"))
        assertEquals(0,json.readTree(response.contentAsString).path("streams").size())
        assertEquals(0,accounts.store.jdbc.queryForObject("SELECT count(*) FROM content_cache WHERE cache_key LIKE 'beam:user-torrent:%'",Int::class.java))
    }
    @Test fun absoluteDeadlinePreventsPartialCacheWritesBeforeOuterWaiterCancels() {
        val(owner,cfg)=config()
        val completed=java.util.concurrent.CountDownLatch(1)
        `when`(provider.files(anyString(),eq(a)?:a)).thenAnswer {
            completed.countDown()
            ProviderFiles("OK",listOf(ProviderFile("The.Matrix.1999.1080p.BluRay.x264.mkv",1000,"https://cdn.example/ready")))
        }
        `when`(provider.files(anyString(),eq(c)?:c)).thenAnswer {
            assertTrue(completed.await(1,java.util.concurrent.TimeUnit.SECONDS))
            Thread.sleep(30000)
            ProviderFiles("UNAVAILABLE")
        }
        val playback=PlaybackRequest(request,configs.playbackConfiguration(cfg["id"].toString(),owner.id))
        val implementation=context.getBean(PremiumizeStreamProvider::class.java)
        val revision=context.getBean(CandidateDiscovery::class.java).revision()
        val result=io.opentelemetry.context.Context.current()
            .with(ProviderDeadline.KEY,System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(1)).makeCurrent().use {
                // Bypass the outer waiter so expiry is checked even without its cancellation interrupt.
                org.springframework.test.util.ReflectionTestUtils.invokeMethod<StreamResult>(implementation,"resolveRequest",playback,revision)!!
            }
        assertEquals(StreamStatus.TIMEOUT,result.status)
        assertEquals(0,completed.count)
        assertEquals(0,accounts.store.jdbc.queryForObject("SELECT count(*) FROM content_cache WHERE cache_key LIKE 'beam:user-torrent:%' OR cache_key LIKE 'beam:torrent:%'",Int::class.java))
    }
    @Test fun endpointFindsCachedMoviesFiltersAndReusesEncryptedPrivateResults() {
        val (owner,cfg)=config();val path=path(owner,cfg)
        val first=call(path)
        assertEquals("MISS",first.getHeader("X-Beam-User-Cache"))
        val streams=json.readTree(first.contentAsString).path("streams")
        assertEquals(1,streams.size());assertTrue(streams[0].path("url").asText().endsWith("alice-secret/a"))
        verify(provider,never()).files(anyString(),(eq(b)?:b))
        val shared=cache.get("beam:torrent:movie:tt0133093",TorrentEntry::class.java,"movie-v4:discovery-v3:1")!!
        assertEquals(2,shared.candidates.size,"Oversized file remains available to other preferences")
        val rows=accounts.store.jdbc.queryForList("SELECT payload,private_value FROM content_cache")
        assertTrue(rows.none { it["payload"].toString().contains("alice-secret") || it["payload"].toString().contains("cdn.example") })
        assertTrue(rows.any { it["private_value"]==1 && it["payload"].toString().startsWith("v1:") })
        assertEquals("HIT",call(path).getHeader("X-Beam-User-Cache"))
        verify(provider,times(1)).cached(anyString(),anyList());verify(metadata,times(1)).resolve(request)
        configs.save(owner.id,ConfigurationInput("alice","premiumize",maxFileSizeBytes=4000),cfg["id"].toString())
        assertEquals(2,json.readTree(call(path).contentAsString).path("streams").size())
        verify(metadata,times(1)).resolve(request);verify(http,times(1)).get(any(java.net.URI::class.java)?:java.net.URI("http://example"),anyString())
        val (other,otherCfg)=config("bob","bob-secret")
        val otherReply=call(path(other,otherCfg)).contentAsString
        assertTrue(otherReply.contains("bob-secret"));assertFalse(otherReply.contains("alice-secret"))
        call(path.replace(cfg["id"].toString(),otherCfg["id"].toString()),404)
        accounts.store.jdbc.update("UPDATE accounts SET key_hash='rotated' WHERE id=?",owner.id)
        call(path,401)
    }
    @Test fun unavailableAndUncachedResultsNeverBecomeStreamsOrNegativeEntries() {
        val (owner,cfg)=config()
        `when`(provider.cached(anyString(),anyList())).thenReturn(CacheAvailability("OK"))
        assertEquals(0,json.readTree(call(path(owner,cfg)).contentAsString).path("streams").size())
        verify(provider,never()).files(anyString(),anyString())
        assertEquals(0,accounts.store.jdbc.queryForObject("SELECT count(*) FROM content_cache WHERE cache_key LIKE 'beam:user-torrent:%'",Int::class.java))
    }
    @Test fun sixteenHourProviderTtlExpiresAtBoundaryAndPolicyChangesInvalidateLinks() {
        val ttl=PremiumizeCachePolicy(57600).linkCacheTtlSeconds
        cache.put("beam:test",DiscoveryResult("CANDIDATES"),ttl,privateValue=true,now=1000)
        assertEquals(0,cache.cleanupAt(3601000))
        assertNotNull(cache.get("beam:test",DiscoveryResult::class.java,privateValue=true,now=3601001))
        assertNull(cache.get("beam:test",DiscoveryResult::class.java,privateValue=true,now=1000+ttl*1000))
        val(owner,cfg)=config();val path=path(owner,cfg)
        call(path)
        `when`(policy.linkCacheTtlSeconds).thenReturn(ttl)
        assertEquals("MISS",call(path).getHeader("X-Beam-User-Cache"))
        assertEquals("HIT",call(path).getHeader("X-Beam-User-Cache"))
        `when`(policy.linkCacheTtlSeconds).thenReturn(3600)
        assertEquals("MISS",call(path).getHeader("X-Beam-User-Cache"))
    }
    @Test fun expiredPrivateLinksRefreshFromSharedCacheAndManualRefreshKeepsOtherOwners() {
        val(owner,cfg)=config();val requestPath=path(owner,cfg)
        call(requestPath)
        val(other,otherCfg)=config("refreshother","other-secret");val otherPath=path(other,otherCfg)
        call(otherPath)
        val before=accounts.store.jdbc.queryForList("SELECT cache_key,expires_at FROM content_cache WHERE private_value=1")
        assertTrue(before.isNotEmpty())
        // Expiry is checked at read time, without waiting for the cleanup worker.
        accounts.store.jdbc.update("UPDATE content_cache SET expires_at=0 WHERE cache_key LIKE ?","beam:user-torrent:${owner.id}:${cfg["id"]}:%")
        assertEquals("MISS",call(requestPath).getHeader("X-Beam-User-Cache"))
        assertEquals("HIT",call(requestPath).getHeader("X-Beam-User-Cache"))
        val oldConfiguration=configs.playbackConfiguration(cfg["id"].toString(),owner.id)
        configs.refreshStreams(owner.id,cfg["id"].toString())
        assertFalse(configs.isCurrent(oldConfiguration))
        assertEquals("HIT",call(otherPath).getHeader("X-Beam-User-Cache"))
        assertEquals("MISS",call(requestPath).getHeader("X-Beam-User-Cache"))
        assertEquals("HIT",call(requestPath).getHeader("X-Beam-User-Cache"))
        assertThrows(ApiError::class.java) { configs.refreshStreams(other.id,cfg["id"].toString()) }
        assertTrue(accounts.store.jdbc.queryForObject("SELECT count(*) FROM content_cache WHERE cache_key LIKE 'beam:torrent:%'",Int::class.java)!!>0)
    }
    @Test fun fixedExpiryVersionsAndRestartPersistence() {
        cache.put("beam:test",DiscoveryResult("CANDIDATES"),10,now=1000)
        assertNotNull(cache.get("beam:test",DiscoveryResult::class.java,now=10000))
        assertNull(cache.get("beam:test",DiscoveryResult::class.java,now=11000))
        assertNull(cache.get("beam:test",DiscoveryResult::class.java,version="different",now=10000))
        assertNotNull(ContentCache(accounts.store,accounts.secrets).get("beam:test",DiscoveryResult::class.java,now=10000))
        assertEquals(1,cache.cleanupAt(11000))
    }
    @Test fun abbreviatedFallbackStillAppliesUserSizeFiltersAndCachesValidatedIdentity() {
        val (owner,cfg)=config()
        `when`(provider.cached(anyString(),anyList())).thenReturn(CacheAvailability("OK",setOf(a)))
        `when`(provider.files(anyString(),(eq(a)?:a))).thenReturn(ProviderFiles("OK",listOf(
            ProviderFile("The.Matrix.1999.1080p.BluRay.x264/tm_1080.mkv",3000,"https://cdn.example/abbreviated"))))
        assertEquals(0,json.readTree(call(path(owner,cfg)).contentAsString).path("streams").size())
        configs.save(owner.id,ConfigurationInput("larger","premiumize",maxFileSizeBytes=4000),cfg["id"].toString())
        val streams=json.readTree(call(path(owner,cfg)).contentAsString).path("streams")
        assertEquals(1,streams.size());assertEquals("tm_1080.mkv",streams[0].path("behaviorHints").path("filename").asText())
        assertEquals("HIT",call(path(owner,cfg)).getHeader("X-Beam-User-Cache"))
    }
    @Test fun rejectedFileDoesNotBlockCachingAndResolutionCapsApplyBeforePrivateSave() {
        val (owner,cfg)=config()
        `when`(provider.cached(anyString(),anyList())).thenReturn(CacheAvailability("OK",setOf(a,b,c)))
        `when`(provider.files(anyString(),(eq(b)?:b))).thenReturn(ProviderFiles("OK",listOf(ProviderFile("sample.mkv",20,"https://cdn.example/sample"))))
        configs.save(owner.id,ConfigurationInput("filtered","premiumize",maxFileSizeBytes=4000,excludedResolutions=listOf("720p"),maxStreamsPerResolution=1),cfg["id"].toString())
        val path=path(owner,cfg)
        assertEquals(1,json.readTree(call(path).contentAsString).path("streams").size())
        val trace=telemetry.recent.snapshot().first { it.name=="beam.stream" }
        assertEquals("1",trace.attributes["beam.movie.file_rejected"])
        assertEquals("1",trace.attributes["beam.movie.preference_filtered"])
        assertEquals("1",trace.attributes["beam.movie.returned"])
        assertEquals("HIT",call(path).getHeader("X-Beam-User-Cache"))
        configs.save(owner.id,ConfigurationInput("filtered","premiumize","changed-secret",4000,excludedResolutions=listOf("720p"),maxStreamsPerResolution=1),cfg["id"].toString())
        assertTrue(call(path).contentAsString.contains("changed-secret"))
        prowlarr.save(ProwlarrInput("http://other-indexer.example",enabled=true),"TEST")
        assertEquals("MISS",call(path).getHeader("X-Beam-User-Cache"))
        verify(metadata,times(2)).resolve(request)
    }
    @Test fun failedMovieVariantBrieflyCachesPrivateStreamsWithoutSharedDiscovery() {
        val (owner,cfg)=config()
        val bugs=title.copy(title="A Bug's Life",startYear=1998)
        `when`(metadata.resolve(request)).thenReturn(MetadataResolution(ResolutionStatus.FOUND,bugs))
        `when`(http.get(any(java.net.URI::class.java)?:java.net.URI("http://example"),anyString())).thenAnswer {
            val uri=it.arguments[0] as java.net.URI
            if(uri.rawQuery.contains("%27"))response("""[{"title":"A.Bugs.Life.1998.1080p.BluRay.x264","infoHash":"$a"}]""")
            else MetadataHttpResponse(503,byteArrayOf())
        }
        `when`(provider.files(anyString(),(eq(a)?:a))).thenReturn(ProviderFiles("OK",listOf(ProviderFile("A.Bugs.Life.1998.1080p.BluRay.x264.mkv",1000,"https://cdn.example/bugs"))))
        assertEquals(1,json.readTree(call(path(owner,cfg)).contentAsString).path("streams").size())
        assertEquals(1,accounts.store.jdbc.queryForObject("SELECT count(*) FROM content_cache",Int::class.java))
        assertEquals("HIT",call(path(owner,cfg)).getHeader("X-Beam-User-Cache"))
    }
    @Test fun equivalentFilenamesAreDeduplicatedAndDifferentEncodesAreCapped() {
        val (owner,cfg)=config()
        `when`(provider.cached(anyString(),anyList())).thenReturn(CacheAvailability("OK",setOf(a,b,c)))
        `when`(provider.files(anyString(),(eq(b)?:b))).thenReturn(ProviderFiles("OK",listOf(ProviderFile("The Matrix 1999 1080p BluRay x264.mkv",1000,"https://cdn.example/duplicate"))))
        configs.save(owner.id,ConfigurationInput("dedup","premiumize",maxFileSizeBytes=4000),cfg["id"].toString())
        val path=path(owner,cfg)
        assertEquals(2,json.readTree(call(path).contentAsString).path("streams").size())
        `when`(provider.files(anyString(),(eq(b)?:b))).thenReturn(ProviderFiles("OK",listOf(ProviderFile("The.Matrix.1999.1080p.BluRay.x264.mkv",1500,"https://cdn.example/second-encode"))))
        configs.save(owner.id,ConfigurationInput("cap","premiumize",maxFileSizeBytes=4000,maxStreamsPerResolution=1),cfg["id"].toString())
        val streams=json.readTree(call(path).contentAsString).path("streams")
        assertEquals(2,streams.size());assertFalse(streams.toString().contains("second-encode"))
    }
    private fun packFixture() {
        val episodes=listOf(episode.copy(videoId="tt0944947:1:1",episode=1,title="Winter Is Coming"),episode,
            episode.copy(videoId="tt0944947:1:3",episode=3,title="Lord Snow"))
        `when`(metadata.resolve(seriesRequest)).thenReturn(MetadataResolution(ResolutionStatus.FOUND,seriesTitle,episode,seasonEpisodes=episodes))
        `when`(http.get(any(java.net.URI::class.java)?:java.net.URI("http://example"),anyString())).thenAnswer {
            val uri=it.arguments[0] as java.net.URI
            if(uri.rawQuery.contains("S01E02")) response("""[{"title":"Game.of.Thrones.S01E02.720p.WEB.x264","infoHash":"$c"}]""")
            else response("""[{"title":"Game.of.Thrones.S01.1080p.WEB.x264","infoHash":"$a"},
                {"title":"Game.of.Thrones.S01.2160p.WEB.x265","infoHash":"$b"}]""")
        }
        `when`(provider.cached(anyString(),anyList())).thenReturn(CacheAvailability("OK",setOf(a,b,c)))
        for((hash,resolution,size) in listOf(Triple(a,"1080p",1000L),Triple(b,"2160p",3000L))) {
            `when`(provider.files(anyString(),eq(hash)?:hash)).thenAnswer { invocation ->
                ProviderFiles("OK",episodes.map { ep -> ProviderFile("Game.of.Thrones.S01/S01E0${ep.episode}.$resolution.WEB.${if(hash==a) "x264" else "x265"}.mkv",
                    size,"https://cdn.example/${invocation.arguments[0]}/$hash/${ep.episode}") })
            }
        }
        `when`(provider.files(anyString(),eq(c)?:c)).thenAnswer {
            ProviderFiles("OK",listOf(ProviderFile("Game.of.Thrones.S01E02.720p.WEB.x264.mkv",900,"https://cdn.example/${it.arguments[0]}/single/2")))
        }
    }
    @Test fun premiumizeFastTargetIgnoresPackSiblings() {
        packFixture()
        `when`(provider.cached(anyString(),anyList())).thenReturn(CacheAvailability("OK",setOf(a,c)))
        val siblingsReturned=java.util.concurrent.CountDownLatch(1)
        `when`(provider.files(anyString(),eq(a)?:a)).thenAnswer {
            siblingsReturned.countDown()
            ProviderFiles("OK",listOf(1,3).map { number ->
                ProviderFile("Game.of.Thrones.S01/S01E0$number.1080p.WEB.x264.mkv",1000,"https://cdn.example/sibling/$number")
            })
        }
        `when`(provider.files(anyString(),eq(c)?:c)).thenAnswer {
            assertTrue(siblingsReturned.await(3,java.util.concurrent.TimeUnit.SECONDS))
            Thread.sleep(100)
            ProviderFiles("OK",listOf(ProviderFile("Game.of.Thrones.S01E02.720p.WEB.x264.mkv",900,"https://cdn.example/requested")))
        }
        val(owner,cfg)=config()
        configs.save(owner.id,ConfigurationInput("fast","premiumize",maxFileSizeBytes=2000,fastResults=true,targetStreams=1),cfg["id"].toString())
        val streams=json.readTree(call(seriesPath(owner,cfg)).contentAsString).path("streams")
        assertEquals(1,streams.size())
        assertEquals("https://cdn.example/requested",streams[0].path("url").asText())
        assertEquals(0,accounts.store.jdbc.queryForObject("SELECT count(*) FROM content_cache WHERE cache_key LIKE 'beam:user-torrent:%:tt0944947:1:1'",Int::class.java))
    }
    @Test fun packsAccumulateAcrossHashesSeedOtherEpisodesAndIsolateUsers() {
        packFixture()
        val(owner,cfg)=config();val endpoint=seriesPath(owner,cfg)
        val first=call(endpoint);val streams=json.readTree(first.contentAsString).path("streams")
        assertEquals(2,streams.size()) // 2160p pack is cached, but each file exceeds this user's size preference.
        assertTrue(streams.all { it.path("description").asText().startsWith("S01E02") })
        val third="tt0944947:1:3"
        val shared=cache.get("beam:torrent:series:$third",TorrentEntry::class.java,"series-anime-v2:discovery-v3:1")!!
        assertEquals(setOf(a,b),shared.candidates.map { it.infoHash }.toSet())
        assertEquals("Lord Snow",shared.episode!!.title)
        val second=cache.get("beam:torrent:series:tt0944947:1:2",TorrentEntry::class.java,"series-anime-v2:discovery-v3:1")!!
        assertEquals(setOf(a,b,c),second.candidates.map { it.infoHash }.toSet())
        clearInvocations(provider,http,metadata)
        val repeat=call(endpoint.replace(":1:2",":1:3"))
        assertEquals("HIT",repeat.getHeader("X-Beam-User-Cache"))
        val next=json.readTree(repeat.contentAsString).path("streams")
        assertEquals(1,next.size());assertEquals("Lord Snow | 1080p",next[0].path("name").asText())
        verifyNoInteractions(provider,http,metadata)
        val(other,otherCfg)=config("bob","bob-secret")
        val otherResult=call(seriesPath(other,otherCfg).replace(":1:2",":1:3"))
        assertTrue(otherResult.contentAsString.contains("bob-secret"));assertFalse(otherResult.contentAsString.contains("alice-secret"))
        verifyNoInteractions(metadata,http)
        verify(provider).cached(eq("bob-secret")?:"bob-secret",eq(listOf(a,b))?:emptyList())
        val rows=accounts.store.jdbc.queryForList("SELECT payload FROM content_cache WHERE private_value=0")
        assertTrue(rows.none { it["payload"].toString().contains("cdn.example") || it["payload"].toString().contains("secret") })
    }
    @Test fun historyCapturesPackSeedingCacheHitsAndExactReturnedCountsWithoutSecrets() {
        packFixture();val(owner,cfg)=config()
        val initial=call(seriesPath(owner,cfg))
        val repeat=call(seriesPath(owner,cfg).replace(":1:2",":1:3"))
        val entries=history.page(null,10)["entries"] as List<*>
        val hit=entries[0] as SearchHistoryEntry
        val miss=entries[1] as SearchHistoryEntry
        assertTrue(hit.cacheHit);assertTrue(hit.packDerived);assertEquals(1,hit.returnedStreams)
        assertFalse(miss.cacheHit);assertTrue(miss.packDerived);assertEquals(2,miss.returnedStreams)
        assertEquals(3,miss.counts["EPISODES_PREPARED"])
        assertEquals(2,miss.caches["indexer"]?.get("MISS"))
        assertTrue(miss.stages.any { it.stage=="beam.premiumize.directdl" })
        for(response in listOf(initial,repeat)) {
            val root=telemetry.recent.snapshot().single { it.traceId==response.getHeader("X-Beam-Trace-Id") && it.name=="beam.stream" }
            assertEquals(json.readTree(response.contentAsString).path("streams").size().toString(),root.attributes["beam.series.returned"])
        }
        val serialized=json.writeValueAsString(history.page(null,10))
        assertFalse(serialized.contains("secret"));assertFalse(serialized.contains("https://"))
        assertEquals("Game of Thrones",miss.title)
    }
    @Test fun failedPackResolutionBrieflyCachesOnlyRequestedEpisode() {
        packFixture();val(owner,cfg)=config()
        `when`(provider.files(anyString(),eq(b)?:b)).thenReturn(ProviderFiles("UNAVAILABLE"))
        assertEquals(2,json.readTree(call(seriesPath(owner,cfg)).contentAsString).path("streams").size())
        assertEquals(0,accounts.store.jdbc.queryForObject("SELECT count(*) FROM content_cache WHERE cache_key LIKE 'beam:torrent:%'",Int::class.java))
        assertEquals(1,accounts.store.jdbc.queryForObject("SELECT count(*) FROM content_cache WHERE cache_key LIKE 'beam:user-torrent:%'",Int::class.java))
        assertEquals("HIT",call(seriesPath(owner,cfg)).getHeader("X-Beam-User-Cache"))
        verify(provider,times(1)).files(anyString(),eq(b)?:b)
        accounts.store.jdbc.update("UPDATE content_cache SET expires_at=0 WHERE cache_key LIKE 'beam:user-torrent:%'")
        assertEquals("MISS",call(seriesPath(owner,cfg)).getHeader("X-Beam-User-Cache"))
        verify(provider,times(2)).files(anyString(),eq(b)?:b)
    }

    @Test fun packWithoutRequestedEpisodeSeedsOnlyKnownOthersAndPreservesExistingEntries() {
        packFixture();val(owner,cfg)=config()
        val endpoint=seriesPath(owner,cfg)
        `when`(provider.cached(anyString(),anyList())).thenReturn(CacheAvailability("OK",setOf(a)))
        `when`(provider.files(anyString(),eq(a)?:a)).thenReturn(ProviderFiles("OK",listOf(
            ProviderFile("Game.of.Thrones.S01/S01E01.1080p.WEB.x264.mkv",1000,"https://cdn.example/first"),
            ProviderFile("Game.of.Thrones.S01/S01E03.1080p.WEB.x264.mkv",1000,"https://cdn.example/third"))))
        val previous=TorrentEntry(seriesTitle,emptyList(),episode.copy(videoId="tt0944947:1:1",episode=1,title="Preserved"))
        cache.put("beam:torrent:series:tt0944947:1:1",previous,86400,"series-anime-v2:discovery-v3:1")
        assertEquals(0,json.readTree(call(endpoint).contentAsString).path("streams").size())
        assertEquals("Preserved",cache.get("beam:torrent:series:tt0944947:1:1",TorrentEntry::class.java,"series-anime-v2:discovery-v3:1")!!.episode!!.title)
        assertNull(cache.get("beam:torrent:series:tt0944947:1:2",TorrentEntry::class.java,"series-anime-v2:discovery-v3:1"))
        assertEquals("HIT",call(endpoint.replace(":1:2",":1:3")).getHeader("X-Beam-User-Cache"))
        verify(provider,never()).files(anyString(),eq(b)?:b)
        verify(provider,never()).files(anyString(),eq(c)?:c)
    }
    @Test fun failedSeasonSearchBrieflyCachesPrivateEpisodeResults() {
        seriesFixture();val(owner,cfg)=config()
        `when`(http.get(any(java.net.URI::class.java)?:java.net.URI("http://example"),anyString())).thenAnswer {
            val uri=it.arguments[0] as java.net.URI
            if(uri.rawQuery.contains("S01E02"))response("""[{"title":"Game.of.Thrones.S01E02.1080p.BluRay.x264","infoHash":"$a"}]""")
            else MetadataHttpResponse(503,byteArrayOf())
        }
        assertEquals(1,json.readTree(call(seriesPath(owner,cfg)).contentAsString).path("streams").size())
        assertEquals(0,accounts.store.jdbc.queryForObject("SELECT count(*) FROM content_cache WHERE cache_key LIKE 'beam:torrent:%'",Int::class.java))
        assertEquals(1,accounts.store.jdbc.queryForObject("SELECT count(*) FROM content_cache WHERE cache_key LIKE 'beam:user-torrent:%'",Int::class.java))
    }

}
