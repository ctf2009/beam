package dev.beam

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*
import org.mockito.Mockito.*
import java.security.MessageDigest
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.net.URI
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class TorrentLinkResolverTests {
    private val base="https://prowlarr.example/base"
    @Test fun pacedResponseCanCompleteBeyondFourSeconds() {
        val server=HttpServer.create(InetSocketAddress("127.0.0.1",0),0)
        server.createContext("/7/download") { exchange ->
            Thread.sleep(4250)
            exchange.responseHeaders.add("Location","magnet:?xt=urn:btih:"+"a".repeat(40))
            exchange.sendResponseHeaders(302,-1);exchange.close()
        }
        server.start()
        try {
            val response=TorrentLinkHttpClient().get(URI("http://127.0.0.1:${server.address.port}/7/download?link=paced"),"key")
            assertEquals(302,response.status)
        } finally { server.stop(0) }
    }
    @Test fun transportCancellationDoesNotWaitForItsHttpTimeout() {
        val entered=CountDownLatch(1);val release=CountDownLatch(1)
        val server=HttpServer.create(InetSocketAddress("127.0.0.1",0),0)
        server.createContext("/7/download") { exchange ->
            entered.countDown();release.await(10,TimeUnit.SECONDS);exchange.close()
        }
        server.start()
        val failure=AtomicReference<Throwable?>()
        val worker=Thread {
            try { TorrentLinkHttpClient().get(URI("http://127.0.0.1:${server.address.port}/7/download?link=blocked"),"key") }
            catch(error:Throwable) { failure.set(error) }
        }
        try {
            worker.start();assertTrue(entered.await(3,TimeUnit.SECONDS))
            worker.interrupt();worker.join(2000)
            assertFalse(worker.isAlive)
            assertInstanceOf(InterruptedException::class.java,failure.get())
        } finally { release.countDown();worker.interrupt();worker.join(2000);server.stop(0) }
    }
    @Test fun transportReturnsMagnetRedirectWithoutFollowingIt() {
        val server=HttpServer.create(InetSocketAddress("127.0.0.1",0),0)
        val hash="a".repeat(40)
        server.createContext("/7/download") { exchange ->
            assertEquals("key",exchange.requestHeaders.getFirst("X-Api-Key"))
            exchange.responseHeaders.add("Location","magnet:?xt=urn:btih:$hash")
            exchange.sendResponseHeaders(302,-1);exchange.close()
        }
        server.start()
        try {
            val response=TorrentLinkHttpClient().get(URI("http://127.0.0.1:${server.address.port}/7/download?link=x"),"key")
            assertEquals(302,response.status)
            assertEquals(hash,TorrentIdentity.hash("",response.location!!))
        } finally { server.stop(0) }
    }
    @Test fun confinesRequestsToConfiguredIndexerAndStripsCredential() {
        val result=TorrentLinkResolver.reference(base,7,"$base/7/download?apikey=secret&link=abc&file=Example")
        assertEquals("$base/7/download?link=abc&file=Example",result.toString())
        for(url in listOf("https://evil.example/base/7/download?link=x", "$base/8/download?link=x",
            "$base/api/v1/system/shutdown?x=1", "$base/7/%64ownload?link=x", "$base/7/download?link=x#fragment",
            "https://user@prowlarr.example/base/7/download?link=x"))
            assertNull(TorrentLinkResolver.reference(base,7,url),url)
    }
    @Test fun resolvesMagnetWithoutFollowingExternalRedirectAndCachesOnlyHash() {
        val cache=mock(ContentCache::class.java);val config=mock(ProwlarrConfiguration::class.java)
        `when`(config.revision()).thenReturn(1L)
        val connection=ProwlarrConnection(ProwlarrSettings(base,true,true,SearchMode.GENERIC),"private-key")
        val hash="0123456789abcdef0123456789abcdef01234567"
        var calls=0
        val resolver=TorrentLinkResolver(TorrentLinkHttp { uri,key ->
            calls++;assertFalse(uri.toString().contains("secret"));assertEquals("private-key",key)
            MetadataHttpResponse(302,byteArrayOf(),"magnet:?xt=urn:btih:$hash")
        },cache,config)
        assertEquals(hash,resolver.resolve(connection,7,"$base/7/download?apikey=secret&link=abc"))
        assertEquals(1,calls)
        val external=TorrentLinkResolver(TorrentLinkHttp { _,_ -> MetadataHttpResponse(302,byteArrayOf(),"https://evil.example") },cache,config)
        assertNull(external.resolve(connection,7,"$base/7/download?link=abc"))
    }
    @Test fun hashesExactInfoBytesAndRejectsMalformedOrV2OnlyPayloads() {
        val info="d4:name7:Example12:piece lengthi16384e6:pieces20:abcdefghijklmnopqrste"
        val torrent="d4:info${info}e".toByteArray()
        val expected=MessageDigest.getInstance("SHA-1").digest(info.toByteArray()).joinToString("") { "%02x".format(it) }
        assertEquals(expected,TorrentMetainfo.hash(torrent))
        for(value in listOf("<html>error</html>","d4:infodee", "d4:infode4:infodee",String(torrent)+"junk",String(torrent).dropLast(1)))
            assertNull(TorrentMetainfo.hash(value.toByteArray()))
    }
    @Test fun interruptionPropagatesAndReleasesCapacity() {
        val cache=mock(ContentCache::class.java);val config=mock(ProwlarrConfiguration::class.java)
        val resolver=TorrentLinkResolver(TorrentLinkHttp { _,_ -> throw InterruptedException() },cache,config)
        val connection=ProwlarrConnection(ProwlarrSettings(base,true,true,SearchMode.GENERIC),"key")
        try { assertThrows(InterruptedException::class.java) { resolver.resolve(connection,7,"$base/7/download?link=x") } }
        finally { Thread.interrupted() }
    }
    @Test fun discoveryPreservesInlineAndResolvedHashesWhenAnotherResolutionIsInterrupted() {
        val config=mock(ProwlarrConfiguration::class.java);val cache=mock(ContentCache::class.java)
        val connection=ProwlarrConnection(ProwlarrSettings(base,true,true,SearchMode.GENERIC),"key")
        `when`(config.connection()).thenReturn(connection)
        val hash="0123456789abcdef0123456789abcdef01234567"
        val published=CountDownLatch(1)
        val resolver=TorrentLinkResolver(TorrentLinkHttp { uri,_ ->
            if(uri.rawQuery.contains("two")) {
                check(published.await(3,TimeUnit.SECONDS));throw InterruptedException()
            }
            MetadataHttpResponse(302,byteArrayOf(),"magnet:?xt=urn:btih:$hash")
        },cache,config)
        val rows="""[
            {"title":"Missing first","indexerId":7,"downloadUrl":"$base/7/download?link=one"},
            {"title":"Missing second","indexerId":7,"downloadUrl":"$base/7/download?link=two"},
            {"title":"Inline last","indexerId":7,"infoHash":"${"a".repeat(40)}"}
        ]"""
        val source=ProwlarrSearchSource(config,ProwlarrHttp { _,_ -> MetadataHttpResponse(200,rows.toByteArray()) },resolver)
        val progress=mutableListOf<DiscoveryResult>()
        try {
            assertThrows(InterruptedException::class.java) {
                source.search(DiscoveryQuery("series","tt1234567","Example",2020,1,1),7) {
                    progress.add(it)
                    if(it.candidates.count { c -> c.infoHash!=null }==2)published.countDown()
                }
            }
            assertEquals(1,progress.first().candidates.count { it.infoHash!=null })
            assertEquals(2,progress.last().candidates.count { it.infoHash!=null })
            assertFalse(progress.last().complete)
        } finally { Thread.interrupted() }
    }
    @Test fun failedResolutionLeavesDiscoveryIncompleteForRetry() {
        val config=mock(ProwlarrConfiguration::class.java);val cache=mock(ContentCache::class.java)
        `when`(config.connection()).thenReturn(ProwlarrConnection(ProwlarrSettings(base,true,true,SearchMode.GENERIC),"key"))
        val resolver=TorrentLinkResolver(TorrentLinkHttp { _,_ -> MetadataHttpResponse(503,byteArrayOf()) },cache,config)
        val source=ProwlarrSearchSource(config,ProwlarrHttp { _,_ -> MetadataHttpResponse(200,
            """[{"title":"Example","indexerId":7,"downloadUrl":"$base/7/download?link=x"}]""".toByteArray()) },resolver)
        val result=source.search(DiscoveryQuery("series","tt1234567","Example",2020,1,1),7)
        assertEquals("CANDIDATES",result.status)
        assertFalse(result.complete)
        assertNull(result.candidates.single().infoHash)
    }
    @Test fun laterHashPublishesBeforeSlowFirstHashWhileFinalOrderIsStable() {
        val config=mock(ProwlarrConfiguration::class.java);val cache=mock(ContentCache::class.java)
        val connection=ProwlarrConnection(ProwlarrSettings(base,true,true,SearchMode.GENERIC),"key")
        `when`(config.connection()).thenReturn(connection)
        val secondPublished=CountDownLatch(1)
        val resolver=TorrentLinkResolver(TorrentLinkHttp { uri,_ ->
            val first=uri.rawQuery.contains("one")
            if(first)check(secondPublished.await(3,TimeUnit.SECONDS))
            MetadataHttpResponse(302,byteArrayOf(),"magnet:?xt=urn:btih:"+(if(first)"a" else "b").repeat(40))
        },cache,config)
        val rows="""[{"title":"First","indexerId":7,"downloadUrl":"$base/7/download?link=one"},
            {"title":"Second","indexerId":7,"downloadUrl":"$base/7/download?link=two"}]"""
        val source=ProwlarrSearchSource(config,ProwlarrHttp { _,_ -> MetadataHttpResponse(200,rows.toByteArray()) },resolver)
        val result=source.search(DiscoveryQuery("movie","tt1234567","Example",2020),7) {
            if(it.candidates[1].infoHash!=null)secondPublished.countDown()
        }
        assertTrue(result.complete)
        assertEquals(listOf("a".repeat(40),"b".repeat(40)),result.candidates.map { it.infoHash })
    }
    @Test fun batchesShareTwoHttpSlotsAndCancellationJoinsEveryWorker() {
        val config=mock(ProwlarrConfiguration::class.java);val cache=mock(ContentCache::class.java)
        val connection=ProwlarrConnection(ProwlarrSettings(base,true,true,SearchMode.GENERIC),"key")
        val entered=CountDownLatch(2);val release=CountDownLatch(1)
        val active=AtomicInteger();val peak=AtomicInteger();val cancelled=CountDownLatch(2)
        val resolver=TorrentLinkResolver(TorrentLinkHttp { _,_ ->
            val n=active.incrementAndGet();peak.accumulateAndGet(n,::maxOf);entered.countDown()
            try { release.await();MetadataHttpResponse(503,byteArrayOf()) }
            finally { active.decrementAndGet() }
        },cache,config)
        val parents=(0..1).map { batch -> Thread {
            try { resolver.resolveBatch(connection,(0..3).map {
                TorrentIdentityRequest(it,7,"$base/7/download?link=$batch-$it")
            }) { _,_ -> fail("Cancelled work must not publish") } }
            catch(_:InterruptedException) { cancelled.countDown() }
        }.also { it.start() } }
        try {
            assertTrue(entered.await(3,TimeUnit.SECONDS));assertEquals(2,active.get())
            parents.forEach { it.interrupt() };parents.forEach { it.join(3000) }
            assertTrue(parents.none { it.isAlive });assertEquals(0,active.get())
            assertEquals(2,peak.get());assertEquals(0L,cancelled.count)
            assertTrue(mockingDetails(cache).invocations.none { it.method.name == "put" })
        } finally { release.countDown();parents.forEach { it.interrupt();it.join(3000) } }
    }
    @Test fun cancelledSecondSpellingRetainsItsInlineHashDespiteFullFirstSpelling() {
        val config=mock(ProwlarrConfiguration::class.java);val cache=mock(ContentCache::class.java)
        `when`(config.connection()).thenReturn(ProwlarrConnection(ProwlarrSettings(base,true,true,SearchMode.GENERIC),"key"))
        val resolver=TorrentLinkResolver(TorrentLinkHttp { _,_ -> throw InterruptedException() },cache,config)
        val source=ProwlarrSearchSource(config,ProwlarrHttp { uri,_ ->
            val body=if(uri.rawQuery.contains("%27"))
                (0 until 100).joinToString(",","[","]") { """{"title":"Original $it","infoHash":"${it.toString(16).padStart(40,'0')}"}""" }
            else """[{"title":"Variant inline","infoHash":"${"f".repeat(40)}"},
                {"title":"Variant pending","indexerId":7,"downloadUrl":"$base/7/download?link=x"}]"""
            MetadataHttpResponse(200,body.toByteArray())
        },resolver)
        var last:DiscoveryResult?=null
        try {
            assertThrows(InterruptedException::class.java) {
                source.search(DiscoveryQuery("movie","tt0120623","A Bug's Life",1998),7) { last=it }
            }
            assertEquals(100,last!!.candidates.size)
            assertTrue(last!!.candidates.any { it.rawTitle=="Variant inline" })
        } finally { Thread.interrupted() }
    }
}
