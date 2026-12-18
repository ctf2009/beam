package dev.beam

import dev.beam.matching.*

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*
import org.mockito.Mockito.*
import java.net.URI
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress

class DiscoveryTests {
    @Test fun preservesOnlyWellFormedUpstreamIdentityEvidence() {
        val rows="""[
          {"title":"A","imdbId":44974627,"publishDate":"2016-12-07T06:49:50+01:00"},
          {"title":"B","imdbId":0,"publishDate":"unknown"},
          {"title":"C","imdbId":"tt0944947","publishDate":null},
          {"title":"D","imdbId":-1,"publishDate":"0001-01-01T00:00:00Z"}
        ]"""
        val candidates=source(rows).search(episode).candidates
        assertEquals(ReleaseEvidence("tt44974627","2016-12-07T05:49:50Z"),candidates[0].evidence)
        assertNull(candidates[1].evidence)
        assertEquals("tt0944947",candidates[2].evidence?.imdbId)
        assertNull(candidates[3].evidence?.imdbId)
    }
    @Test fun movieVariantsPreserveOriginalAndDoNotChangeSeriesOrOrdinaryTitles() {
        for(apostrophe in listOf("'","’","ʼ")) {
            val movie=DiscoveryQuery("movie","tt0120623","A Bug${apostrophe}s Life",1998)
            assertEquals(listOf(movie,movie.copy(title="A Bugs Life")),discoveryVariants(movie))
            assertEquals(listOf(movie.copy(type="series")),discoveryVariants(movie.copy(type="series")))
        }
        val movie=DiscoveryQuery("movie","tt0133093","The Matrix",1999)
        assertEquals(listOf(movie),discoveryVariants(movie))
    }
    @Test fun variantResultsAreInterleavedBoundedAndFailuresRemainIncomplete() {
        val config=mock(ProwlarrConfiguration::class.java)
        `when`(config.connection()).thenReturn(ProwlarrConnection(ProwlarrSettings("http://example",true,true,SearchMode.GENERIC),"key"))
        val queries=mutableListOf<String>()
        var failVariant=false
        val source=ProwlarrSearchSource(config,ProwlarrHttp { uri,_ ->
            val original=uri.rawQuery.contains("%27")
            queries.add(uri.rawQuery)
            if(!original && failVariant)MetadataHttpResponse(503,byteArrayOf())
            else MetadataHttpResponse(200,("["+(0 until 100).joinToString(",") {
                """{"title":"${if(original) "Original" else "Variant"} $it","infoHash":"${(if(original) it else it+100).toString(16).padStart(40,'0')}"}"""
            }+"]").toByteArray())
        })
        val query=DiscoveryQuery("movie","tt0120623","A Bug's Life",1998)
        val found=source.search(query)
        assertEquals(2,queries.size);assertTrue(queries[0].contains("1998"));assertTrue(queries[1].contains("A+Bugs+Life+1998"))
        assertEquals(100,found.candidates.size);assertTrue(found.truncated);assertTrue(found.complete)
        assertEquals("Original 0",found.candidates[0].rawTitle);assertEquals("Variant 0",found.candidates[1].rawTitle)
        failVariant=true
        val partial=source.search(query)
        assertEquals("CANDIDATES",partial.status);assertFalse(partial.complete);assertEquals(100,partial.candidates.size)
    }
    @Test fun movieFallbackRunsOnceAfterEmptyVariantsAndRecordsBothAttempts() {
        val config=mock(ProwlarrConfiguration::class.java)
        `when`(config.connection()).thenReturn(ProwlarrConnection(ProwlarrSettings("http://example",true,true,SearchMode.GENERIC),"key"))
        val requests=mutableListOf<URI>()
        val search=ProwlarrSearchSource(config,ProwlarrHttp { uri,_ ->
            requests.add(uri)
            MetadataHttpResponse(200, (if(uri.rawQuery.contains("categories=")) "[]" else """[{"title":"A Bugs Life 1998 1080p"}]""").toByteArray())
        })
        val found=search.search(DiscoveryQuery("movie","tt0120623","A Bug's Life",1998))
        assertEquals(3,requests.size)
        assertEquals("CANDIDATES",found.status)
        assertEquals(listOf(2000,2000,null),found.attempts.map { it.category })
        assertEquals("CATEGORY_FALLBACK",found.attempts.last().strategy)
        assertFalse(requests.last().rawQuery.contains("categories="))
    }
    @Test fun errorsAndNonEmptyMovieResultsNeverTriggerCategoryRecovery() {
        for((status,body) in listOf(401 to "",429 to "",503 to "",200 to "{}",200 to """[{"title":"Candidate"}]""")) {
            val config=mock(ProwlarrConfiguration::class.java)
            `when`(config.connection()).thenReturn(ProwlarrConnection(ProwlarrSettings("http://example",true,true,SearchMode.GENERIC),"key"))
            var calls=0
            val search=ProwlarrSearchSource(config,ProwlarrHttp { _,_ -> calls++;MetadataHttpResponse(status,body.toByteArray()) })
            search.search(DiscoveryQuery("movie","tt0133093","The Matrix",1999))
            assertEquals(1,calls)
        }
    }
    @Test fun seriesNeverUsesCategoryFreeRecovery() {
        val result=source("[]").search(episode)
        assertEquals(1,result.attempts.size)
        assertEquals(5000,result.attempts.single().category)
    }
    private val episode=DiscoveryQuery("series","tt0944947","Game of Thrones",2011,1,2)
    @Test fun strategyFormattingAndSpecials() {
        assertEquals("Game of Thrones S01E02",ProwlarrGenericQueryStrategy().plan(episode).query)
        assertEquals("Game of Thrones {season:1}{episode:2}",ProwlarrStructuredQueryStrategy().plan(episode).query)
        assertEquals("Game of Thrones S00E02",ProwlarrStructuredQueryStrategy().plan(episode.copy(season=0)).query)
        assertEquals("SEASON_ZERO",ProwlarrStructuredQueryStrategy().plan(episode.copy(season=0)).reason)
        assertEquals(SearchMode.GENERIC,ProwlarrStructuredQueryStrategy().plan(episode.copy(title="Show {season:6}")).mode)
        assertEquals("movie",ProwlarrStructuredQueryStrategy().plan(episode.copy(type="movie",season=null,episode=null)).type)
    }
    private fun source(body:String,status:Int=200,enabled:Boolean=true):ProwlarrSearchSource {
        val config=mock(ProwlarrConfiguration::class.java)
        `when`(config.connection()).thenReturn(ProwlarrConnection(ProwlarrSettings("http://example/base",true,enabled,SearchMode.GENERIC),"key"))
        return ProwlarrSearchSource(config,ProwlarrHttp { _,_ -> MetadataHttpResponse(status,body.toByteArray()) })
    }
    @Test fun mappingBoundsAndUnknownValues() {
        val row="""{"title":"Candidate","size":-1,"infoHash":"invalid","downloadUrl":"secret","indexerId":2}"""
        val result=source("["+List(101){row}.joinToString(",")+"]").search(episode)
        assertEquals("CANDIDATES",result.status);assertEquals(100,result.candidates.size);assertTrue(result.truncated)
        assertNull(result.candidates[0].infoHash);assertNull(result.candidates[0].packageSizeBytes)
        assertFalse(result.toString().contains("secret"))
    }
    @Test fun failureAndDisabledOutcomesAreDistinct() {
        assertEquals("EMPTY_UNCONFIRMED",source("[]").search(episode).status)
        assertEquals("INVALID_RESPONSE",source("{}").search(episode).status)
        assertEquals("INVALID_RESPONSE",source("not json").search(episode).status)
        assertEquals("INVALID_RESPONSE",source("[{}]").search(episode).status)
        assertEquals("INVALID_CREDENTIALS",source("",401).search(episode).status)
        assertEquals("RATE_LIMITED",source("",429).search(episode).status)
        assertEquals("DISABLED",source("",enabled=false).search(episode).status)
    }
    @Test fun concurrencyIsBoundedAndFailuresReleaseSlots() {
        val config=mock(ProwlarrConfiguration::class.java)
        `when`(config.connection()).thenReturn(ProwlarrConnection(ProwlarrSettings("http://example",true,true,SearchMode.GENERIC),"key"))
        val entered=java.util.concurrent.CountDownLatch(2);val release=java.util.concurrent.CountDownLatch(1)
        val source=ProwlarrSearchSource(config,ProwlarrHttp { _,_ ->
            entered.countDown();release.await(5,java.util.concurrent.TimeUnit.SECONDS)
            throw java.net.http.HttpTimeoutException("synthetic timeout")
        })
        java.util.concurrent.Executors.newFixedThreadPool(2).use { pool ->
            val jobs=(1..2).map { pool.submit<DiscoveryResult> { source.search(episode) } }
            try {
                assertTrue(entered.await(5,java.util.concurrent.TimeUnit.SECONDS))
                assertEquals("BUSY",source.search(episode).status)
            } finally { release.countDown() }
            jobs.forEach { assertEquals("TIMEOUT",it.get().status) }
            assertEquals("TIMEOUT",source.search(episode).status)
        }
    }
    @Test fun transportUsesHeaderPreservesBasePathAndRefusesRedirectsAndOversizeBodies() {
        val server=HttpServer.create(InetSocketAddress("127.0.0.1",0),0)
        server.createContext("/base/api/v1/search") { exchange ->
            assertEquals("test-key",exchange.requestHeaders.getFirst("X-Api-Key"))
            val body="[]".toByteArray();exchange.sendResponseHeaders(200,body.size.toLong());exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/redirect") { exchange -> exchange.responseHeaders.add("Location","/base/api/v1/search");exchange.sendResponseHeaders(302,-1);exchange.close() }
        server.createContext("/large") { exchange ->
            val body=ByteArray(4*1024*1024+1);exchange.sendResponseHeaders(200,body.size.toLong())
            runCatching { exchange.responseBody.use { it.write(body) } };exchange.close()
        }
        server.start()
        try {
            val client=ProwlarrHttpClient(null);val base="http://127.0.0.1:${server.address.port}"
            assertEquals(200,client.get(URI("$base/base/api/v1/search"),"test-key").status)
            assertEquals(302,client.get(URI("$base/redirect"),"test-key").status)
            assertThrows(Exception::class.java) { client.get(URI("$base/large"),"test-key") }
        } finally { server.stop(0) }
    }
}
