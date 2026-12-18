package dev.beam

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*
import org.mockito.Mockito.*
import java.security.MessageDigest
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.net.URI

class TorrentLinkResolverTests {
    private val base="https://prowlarr.example/base"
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
        var calls=0
        val resolver=TorrentLinkResolver(TorrentLinkHttp { _,_ ->
            if(++calls==2)throw InterruptedException()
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
                source.search(DiscoveryQuery("series","tt1234567","Example",2020,1,1),7) { progress.add(it) }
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
