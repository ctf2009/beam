package dev.beam

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*
import org.mockito.Mockito.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class IndependentIndexerTests {
    private val query=DiscoveryQuery("movie","tt0133093","The Matrix",1999)
    private val connection=ProwlarrConnection(ProwlarrSettings("http://example",true,true,SearchMode.GENERIC),"key")
    private fun config()=mock(ProwlarrConfiguration::class.java).also {
        `when`(it.connection()).thenReturn(connection);`when`(it.revision()).thenReturn(1L)
    }
    private fun response(body:String)=MetadataHttpResponse(200,body.toByteArray())
    private fun search(http:ProwlarrHttp,budget:Long=500,parallelism:Int=2):IndependentIndexerSearch {
        val config=config()
        val directory=mock(ProwlarrIndexerDirectory::class.java)
        `when`(directory.list(connection,1)).thenReturn(listOf(SearchIndexer(2,"Fast"),SearchIndexer(5,"Slow")))
        return IndependentIndexerSearch(config,directory,ProwlarrSearchSource(config,http),mock(ContentCache::class.java),budget,parallelism)
    }
    @Test fun twentySecondBudgetStillRespectsTheOuterDeadline() {
        val started=System.nanoTime()
        val context=io.opentelemetry.context.Context.current().with(DiscoveryDeadline.KEY,
            started+TimeUnit.MILLISECONDS.toNanos(600))
        val result=context.makeCurrent().use {
            search(ProwlarrHttp { _,_->Thread.sleep(10000);response("[]") },20000).search(query)
        }
        assertFalse(result.complete)
        assertEquals("TIMEOUT",result.status)
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started)<3000)
        assertThrows(IllegalArgumentException::class.java) {
            search(ProwlarrHttp { _,_->response("[]") },20001)
        }
    }
    @Test fun completedCandidatesSurviveSlowIndexerAndCancellationStopsItsWorker() {
        val cancelled=CountDownLatch(1)
        val result=search(ProwlarrHttp { uri,_ ->
            if(uri.rawQuery.contains("indexerIds=5")) {
                try { Thread.sleep(10000) } catch(e:InterruptedException) { cancelled.countDown();throw e }
            }
            response("""[{"title":"The Matrix 1999","infoHash":"${"a".repeat(40)}"}]""")
        }).search(query)
        assertEquals("CANDIDATES",result.status);assertFalse(result.complete)
        assertEquals(1,result.candidates.size)
        assertEquals("TIMEOUT",result.attempts.single { it.indexerId==5 }.outcome)
        assertTrue(cancelled.await(2,TimeUnit.SECONDS))
    }
    @Test fun emptyFastIndexerCanRecoverCategoryWhileOtherIndexerFails() {
        val calls=java.util.concurrent.CopyOnWriteArrayList<String>()
        val result=search(ProwlarrHttp { uri,_ ->
            calls.add(uri.rawQuery)
            if(uri.rawQuery.contains("indexerIds=5"))MetadataHttpResponse(503,byteArrayOf())
            else response(if(uri.rawQuery.contains("categories="))"[]" else """[{"title":"The Matrix 1999"}]""")
        },2000).search(query)
        assertEquals("CANDIDATES",result.status);assertFalse(result.complete)
        assertEquals(1,calls.count { !it.contains("categories=") })
        assertEquals(2,result.attempts.count { it.indexerId==2 })
    }
    @Test fun allEmptyIsDistinctFromAllFailed() {
        val empty=search(ProwlarrHttp { _,_->response("[]") },2000).search(query)
        assertEquals("EMPTY_UNCONFIRMED",empty.status);assertTrue(empty.complete)
        val failed=search(ProwlarrHttp { _,_->MetadataHttpResponse(503,byteArrayOf()) },2000).search(query)
        assertEquals("UNAVAILABLE",failed.status);assertFalse(failed.complete)
    }
    @Test fun completedTitleVariantSurvivesAnotherVariantStalling() {
        val result=search(ProwlarrHttp { uri,_ ->
            if(!uri.rawQuery.contains("%27"))Thread.sleep(10000)
            response("""[{"title":"A Bugs Life 1998"}]""")
        }).search(query.copy(title="A Bug's Life",year=1998))
        assertEquals("CANDIDATES",result.status);assertFalse(result.complete)
        assertEquals(1,result.candidates.size)
        assertTrue(result.attempts.any { it.outcome=="TIMEOUT" })
    }
    @Test fun queuedIndexersAreCancelledWithoutExceedingGlobalConcurrency() {
        val active=AtomicInteger();val maximum=AtomicInteger()
        val source=search(ProwlarrHttp { _,_->
            val count=active.incrementAndGet();maximum.accumulateAndGet(count,::maxOf)
            try { Thread.sleep(10000);response("[]") } finally { active.decrementAndGet() }
        },300,1)
        java.util.concurrent.Executors.newFixedThreadPool(2).use { workers ->
            val results=(1..2).map { workers.submit<DiscoveryResult> { source.search(query) } }.map { it.get(3,TimeUnit.SECONDS) }
            assertTrue(results.all { !it.complete });assertEquals(1,maximum.get());assertEquals(0,active.get())
        }
    }
    @Test fun stalledIdentitiesDoNotHoldTheOnlySearchSlot() {
        val config=config()
        val cache=mock(ContentCache::class.java)
        val directory=mock(ProwlarrIndexerDirectory::class.java)
        `when`(directory.list(connection,1)).thenReturn(listOf(SearchIndexer(2,"First"),SearchIndexer(5,"Second")))
        val identitiesEntered=CountDownLatch(2)
        val identitiesCancelled=CountDownLatch(2)
        val searches=AtomicInteger()
        val resolver=TorrentLinkResolver(TorrentLinkHttp { _,_->
            identitiesEntered.countDown()
            try { Thread.sleep(10000);response("unused") }
            catch(error:InterruptedException) { identitiesCancelled.countDown();throw error }
        },cache,config)
        val http=ProwlarrHttp { uri,_->
            searches.incrementAndGet()
            val id=if(uri.rawQuery.contains("indexerIds=2"))2 else 5
            val hash=if(id==2)"a".repeat(40) else "b".repeat(40)
            response("""[
                {"title":"The Matrix 1999","infoHash":"$hash"},
                {"title":"The Matrix 1999 pending","indexerId":$id,"downloadUrl":"http://example/$id/download?link=one"}
            ]""")
        }
        val result=IndependentIndexerSearch(config,directory,ProwlarrSearchSource(config,http,resolver),cache,1500,1).search(query)
        assertEquals(2,searches.get())
        assertEquals(0L,identitiesEntered.count)
        assertTrue(identitiesCancelled.await(2,TimeUnit.SECONDS))
        assertEquals(setOf("a".repeat(40),"b".repeat(40)),result.candidates.mapNotNull { it.infoHash }.toSet())
        assertFalse(result.complete)
    }
    @Test fun directoryFailureDoesNotFallBackToAnUnboundedAggregateCall() {
        var searches=0
        val http=ProwlarrHttp { uri,_->
            if(uri.path.endsWith("/search"))searches++
            MetadataHttpResponse(503,byteArrayOf())
        }
        val config=config()
        val source=IndependentIndexerSearch(config,ProwlarrIndexerDirectory(http),ProwlarrSearchSource(config,http),mock(ContentCache::class.java),500,2)
        assertEquals("UNAVAILABLE",source.search(query).status);assertEquals(0,searches)
    }
    @Test fun directoryUsesOnlyEnabledTorrentIndexersAndCachesByRevision() {
        var calls=0
        val directory=ProwlarrIndexerDirectory(ProwlarrHttp { _,_->calls++;response("""[
            {"id":2,"name":"Enabled","enable":true,"protocol":"torrent"},
            {"id":3,"name":"Disabled","enable":false,"protocol":"torrent"},
            {"id":4,"name":"Usenet","enable":true,"protocol":"usenet"}]""") })
        assertEquals(listOf(SearchIndexer(2,"Enabled")),directory.list(connection,1))
        directory.list(connection,1);assertEquals(1,calls)
        directory.list(connection,2);assertEquals(2,calls)
    }
}
