package dev.beam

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
    @Autowired lateinit var telemetry:BeamTelemetry
    @MockitoBean lateinit var provider:PremiumizeApi
    @MockitoBean lateinit var policy:PremiumizeCachePolicy
    @MockitoBean lateinit var metadata:MetadataResolver
    @MockitoBean lateinit var http:ProwlarrHttp
    private val json=JsonMapper.builder().build()
    private val a="a".repeat(40);private val b="b".repeat(40);private val c="c".repeat(40)
    private val request=VideoRequest.parse("movie","tt0133093")!!
    private val title=TitleMetadata("tt0133093","movie","The Matrix",1999,null,"CINEMETA","tt0133093")
    private fun response(text:String)=MetadataHttpResponse(200,text.toByteArray())
    @BeforeEach fun setup() {
        val jdbc=accounts.store.jdbc
        jdbc.update("DELETE FROM content_cache");jdbc.update("DELETE FROM configurations");jdbc.update("DELETE FROM accounts");jdbc.update("DELETE FROM prowlarr_connection")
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
        `when`(provider.cached(anyString(),anyList())).thenReturn(CacheAvailability("OK",setOf(a,b,c)))
        `when`(provider.files(anyString(),(eq(a)?:a))).thenAnswer { ProviderFiles("OK",listOf(
            ProviderFile("Game.of.Thrones.S01E02.1080p.BluRay.x264.mkv",1000,"https://cdn.example/${it.arguments[0]}/episode-a"))) }
        `when`(provider.files(anyString(),(eq(c)?:c))).thenAnswer { ProviderFiles("OK",listOf(
            ProviderFile("Game.of.Thrones.S01E02.720p.WEB.x264.mkv",3000,"https://cdn.example/${it.arguments[0]}/episode-c"))) }
    }
    private fun seriesPath(owner:Account,cfg:Map<String,Any?>)=path(owner,cfg).replace("movie/tt0133093","series/tt0944947:1:2")
    @Test fun singleEpisodePlaybackSharesPipelineButIsolatesIdentityUsersAndPreferences() {
        seriesFixture()
        val(owner,cfg)=config();val path=seriesPath(owner,cfg)
        val first=call(path);val streams=json.readTree(first.contentAsString).path("streams")
        assertEquals("FOUND",first.getHeader("X-Beam-Series-Status"))
        assertEquals(1,streams.size());assertTrue(streams[0].path("description").asText().contains("S01E02\nThe Kingsroad"))
        assertTrue(streams[0].path("url").asText().contains("alice-secret/episode-a"))
        verify(provider,never()).files(anyString(),(eq(b)?:b))
        assertEquals("HIT",call(path).getHeader("X-Beam-User-Cache"))
        val shared=cache.get("beam:torrent:series:tt0944947:1:2",TorrentEntry::class.java,"single-episode-v1:1")!!
        assertEquals(episode,shared.episode);assertEquals(2,shared.candidates.size)
        assertNull(cache.get("beam:torrent:series:tt0944947:1:3",TorrentEntry::class.java,"single-episode-v1:1"))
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
    @Test fun deployedPrivateCacheFormatRemainsReadableWithoutRemoteCalls() {
        val(owner,cfg)=config();val id=cfg["id"].toString()
        val revision=(configs.owned(id,owner.id)["revision"] as Number).toLong()
        cache.put("beam:user-torrent:${owner.id}:$id:movie:tt0133093",
            mapOf("streams" to listOf(mapOf("name" to "beam | 1080p","description" to "Existing movie",
                "url" to "https://cdn.example/existing","behaviorHints" to mapOf("filename" to "existing.mkv")))),
            3600,"streams-v3:movie-v4:1:$revision:3600",true)
        val result=call(path(owner,cfg))
        assertEquals("HIT",result.getHeader("X-Beam-User-Cache"))
        assertTrue(result.contentAsString.contains("https://cdn.example/existing"))
        verifyNoInteractions(metadata,http)
        verify(provider,never()).cached(anyString(),anyList())
        verify(provider,never()).files(anyString(),anyString())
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
        assertEquals(0,accounts.store.jdbc.queryForObject("SELECT count(*) FROM content_cache WHERE cache_key LIKE 'beam:torrent:%' OR cache_key LIKE 'beam:user-torrent:%'",Int::class.java))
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
    @Test fun endpointFindsCachedMoviesFiltersAndReusesEncryptedPrivateResults() {
        val (owner,cfg)=config();val path=path(owner,cfg)
        val first=call(path)
        assertEquals("MISS",first.getHeader("X-Beam-User-Cache"))
        val streams=json.readTree(first.contentAsString).path("streams")
        assertEquals(1,streams.size());assertTrue(streams[0].path("url").asText().endsWith("alice-secret/a"))
        verify(provider,never()).files(anyString(),(eq(b)?:b))
        val shared=cache.get("beam:torrent:movie:tt0133093",TorrentEntry::class.java,"movie-v4:1")!!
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
    @Test fun longProviderTtlSurvivesOldExpiryAndPolicyChangesInvalidateLinks() {
        val ttl=PremiumizeCachePolicy(31536000).linkCacheTtlSeconds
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
    @Test fun failedMovieVariantReturnsValidStreamsButDoesNotCachePartialDiscovery() {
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
        assertEquals(0,accounts.store.jdbc.queryForObject("SELECT count(*) FROM content_cache",Int::class.java))
        assertEquals("MISS",call(path(owner,cfg)).getHeader("X-Beam-User-Cache"))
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
}
