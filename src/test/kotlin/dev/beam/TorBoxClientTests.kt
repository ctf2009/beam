package dev.beam

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.concurrent.Flow
import java.nio.ByteBuffer

class TorBoxClientTests {
    private val hash="a".repeat(40)
    private val secret="private-test-key"
    private class Transport:TorBoxHttp {
        var status=200
        var payload=""
        var retryAfter:String?=null
        val requests=mutableListOf<HttpRequest>()
        override fun send(request:HttpRequest):MetadataHttpResponse {
            requests.add(request);return MetadataHttpResponse(status,payload.toByteArray(),retryAfter=retryAfter)
        }
    }
    private val http=Transport()
    private val client=TorBoxClient(http,TorBoxRateBudget(),TorBoxOperations(BeamTelemetry(io.micrometer.core.instrument.simple.SimpleMeterRegistry())))
    private fun response(data:String){http.payload="""{"success":true,"data":$data}"""}
    private fun body(request:HttpRequest):String {
        val subscriber=HttpResponse.BodySubscribers.ofString(Charsets.UTF_8)
        request.bodyPublisher().get().subscribe(object:Flow.Subscriber<ByteBuffer> {
            override fun onSubscribe(s:Flow.Subscription)=subscriber.onSubscribe(s)
            override fun onNext(b:ByteBuffer)=subscriber.onNext(listOf(b))
            override fun onError(e:Throwable)=subscriber.onError(e)
            override fun onComplete()=subscriber.onComplete()
        })
        return subscriber.body.toCompletableFuture().get()
    }
    @Test fun cachedOnlyAttachmentIsAlwaysMultipartAndNeverQueued() {
        response("""{"hash":"$hash","torrent_id":7}""")
        assertEquals(7,client.attachCached(secret,hash))
        val request=http.requests.single();val form=body(request)
        assertTrue(request.headers().firstValue("Content-Type").get().startsWith("multipart/form-data; boundary="))
        assertTrue(form.contains("name=\"add_only_if_cached\"\r\n\r\ntrue"))
        assertTrue(form.contains("name=\"allow_zip\"\r\n\r\nfalse"))
        assertFalse(form.contains("as_queued"))
        assertEquals("Bearer $secret",request.headers().firstValue("Authorization").get())
        http.status=404
        assertEquals("NOT_FOUND",assertThrows(TorBoxFailure::class.java){client.attachCached(secret,hash)}.status)
        assertEquals(2,http.requests.size) // No unsafe fallback/retry.
    }
    @Test fun queuedOrWrongHashAttachmentCannotBeUsed() {
        response("""{"hash":"$hash","queued_id":7}""")
        assertThrows(TorBoxFailure::class.java){client.attachCached(secret,hash)}
        response("""{"hash":"${"b".repeat(40)}","torrent_id":7}""")
        assertThrows(TorBoxFailure::class.java){client.attachCached(secret,hash)}
    }
    @Test fun batchAvailabilityNormalizesHashesAndRejectsForeignEntries() {
        response("""[{"hash":"${hash.uppercase()}"}]""")
        assertEquals(setOf(hash),client.cached(secret,listOf(hash)))
        assertTrue(body(http.requests.single()).contains(hash))
        response("""[{"hash":"${"b".repeat(40)}"}]""")
        assertEquals("INVALID_RESPONSE",assertThrows(TorBoxFailure::class.java){client.cached(secret,listOf(hash))}.status)
        response("[]");assertTrue(client.cached(secret,listOf(hash)).isEmpty())
    }
    private fun inventory(present:Boolean=true,extra:String="")="""{"id":7,"hash":"$hash","download_present":$present,"download_finished":true,"cached":true,"files":[{"id":0,"name":"Example.S01E01.mkv","size":500,"zipped":false,"infected":false}$extra]}"""
    @Test fun inventoryRequiresReadyMatchingAccountItemAndPreservesZeroFileId() {
        response(inventory());val result=client.inventory(secret,7,hash)
        assertEquals(0,result.files.single().id);assertEquals(500,result.files.single().size)
        response(inventory(false));assertEquals("UNAVAILABLE",assertThrows(TorBoxFailure::class.java){client.inventory(secret,7,hash)}.status)
        response(inventory().replace("\"id\":7","\"id\":9"));assertThrows(TorBoxFailure::class.java){client.inventory(secret,7,hash)}
        response(inventory(extra=",{\"id\":0,\"name\":\"duplicate.mkv\",\"size\":10}"));assertThrows(TorBoxFailure::class.java){client.inventory(secret,7,hash)}
    }
    @Test fun batchLinksAreMatchedByFileIdAndPartialFailuresRemainMissing() {
        response("""[{"file_id":2,"success":false,"url":null},{"file_id":0,"success":true,"url":"https://cdn.example/movie"}]""")
        assertEquals(mapOf(0L to "https://cdn.example/movie"),client.links(secret,7,listOf(0,2)))
        val request=http.requests.single()
        assertTrue(request.uri().query.contains("token=$secret"));assertFalse(request.headers().firstValue("Authorization").isPresent)
        assertEquals("{\"file_ids\":[0,2]}",body(request))
    }
    @Test fun providerCredentialInHttpsCdnUrlIsPreservedForPrivatePlayback() {
        val link="https://nexus-114.japn.tb-cdn.pw/file?token=$secret"
        response("""[{"file_id":0,"success":true,"url":"$link"}]""")
        assertEquals(mapOf(0L to link),client.links(secret,7,listOf(0)))
    }
    @Test fun credentialPermalinksAndUnexpectedOrDuplicateFileIdsAreRejected() {
        for(link in listOf("https://api.torbox.app/v1/api/torrents/requestdl?token=x","http://cdn.example/file","https://user@cdn.example/file")) {
            response("""[{"file_id":0,"success":true,"url":"$link"}]""")
            assertEquals("INVALID_RESPONSE",assertThrows(TorBoxFailure::class.java){client.links(secret,7,listOf(0))}.status)
        }
        response("""[{"file_id":9,"success":true,"url":"https://cdn.example/file"}]""")
        assertThrows(TorBoxFailure::class.java){client.links(secret,7,listOf(0))}
        response("""[{"file_id":0,"success":false},{"file_id":0,"success":false}]""")
        assertThrows(TorBoxFailure::class.java){client.links(secret,7,listOf(0,1))}
    }
    @Test fun rateLimitStopsRepeatedCallsAndHasNoSecretBearingException() {
        http.status=429
        val e=assertThrows(TorBoxFailure::class.java){client.cached(secret,listOf(hash))}
        assertEquals("RATE_LIMITED",e.message)
        assertThrows(TorBoxFailure::class.java){client.cached(secret,listOf(hash))}
        assertEquals(1,http.requests.size)
    }
    @Test fun existingAccountScanFindsHashAndRefusesIncompleteScan() {
        response("["+inventory()+"]");assertEquals(7L,client.findExisting(secret,hash)?.id)
        response("["+(1..200).joinToString(",") { """{"id":$it,"hash":"other"}""" }+"]")
        assertEquals("UNAVAILABLE",assertThrows(TorBoxFailure::class.java){client.findExisting(secret,hash)}.status)
        assertEquals(6,http.requests.size)
    }
    @Test fun connectivitySeparatesIdentityFromPremiumEntitlementAndHandlesBadResponses() {
        response("""{"id":1,"plan":2,"premium_expires_at":"2099-01-01T00:00:00Z"}""")
        assertTrue(client.checkConnection(secret).premiumActive)
        response("""{"id":1,"plan":0}""");assertEquals("CONNECTED",client.checkConnection(secret).status)
        http.status=401;assertEquals("INVALID_CREDENTIALS",client.checkConnection(secret).status)
        http.status=200;http.payload="not json";assertEquals("INVALID_RESPONSE",client.checkConnection(secret).status)
    }
    @Test fun accountListInventoryIsValidatedAndUsedWithoutTargetedRequest() {
        response("["+inventory()+"]")
        val found=client.findExisting(secret,hash)!!
        assertEquals(7,found.id);assertEquals(0,found.files.single().id)
        assertEquals(1,http.requests.size)
        assertTrue(http.requests.single().uri().query.contains("offset=0"))
        response("["+inventory(false)+"]")
        assertEquals("UNAVAILABLE",assertThrows(TorBoxFailure::class.java){client.findExisting(secret,hash)}.status)
        assertEquals(2,http.requests.size) // Not-ready is not absence; no unsafe attach or fallback.
    }
    @Test fun infectedAndZippedFilesAreExcludedFromListedInventoryToo() {
        response("["+inventory(extra=",{\"id\":1,\"name\":\"infected.mkv\",\"size\":10,\"infected\":true},{\"id\":2,\"name\":\"archive.mkv\",\"size\":10,\"zipped\":true}")+"]")
        assertEquals(listOf(0L),client.findExisting(secret,hash)!!.files.map { it.id })
    }
    @Test fun retryAfterIsSharedAndHonoursLongCooldownWithoutWaiting() {
        var now=1_000L
        val budget=TorBoxRateBudget().also { it.now={now} }
        budget.acquire(secret,"mylist");budget.throttle(secret,"mylist","1200")
        now+=700_000 // Beyond idle-window pruning; still blocked.
        assertThrows(TorBoxFailure::class.java){budget.acquire(secret,"mylist")}
        budget.acquire("other-key","mylist");budget.acquire(secret,"checkcached")
        now+=500_000;budget.acquire(secret,"mylist")
        for(value in listOf(null,"broken","-1","Wed, 21 Oct 2015 07:28:00 GMT")) {
            budget.throttle(secret,"mylist",value)
            now+=59_999;assertThrows(TorBoxFailure::class.java){budget.acquire(secret,"mylist")}
            now++;budget.acquire(secret,"mylist")
        }
        budget.throttle(secret,"mylist","0");budget.acquire(secret,"mylist")
        budget.throttle(secret,"mylist","999999999999999999999999")
        now+=1_000_000;assertThrows(TorBoxFailure::class.java){budget.acquire(secret,"mylist")}
    }
    @Test fun responseRetryAfterReachesSharedEndpointBudget() {
        var now=1_000L
        val budget=TorBoxRateBudget().also { it.now={now} }
        val telemetry=BeamTelemetry(io.micrometer.core.instrument.simple.SimpleMeterRegistry())
        try {
            val operations=TorBoxOperations(telemetry)
            val first=TorBoxClient(http,budget,operations)
            val second=TorBoxClient(http,budget,operations)
            http.status=429;http.retryAfter="120"
            assertThrows(TorBoxFailure::class.java){first.cached(secret,listOf(hash))}
            now+=61_000;http.status=200;response("[]")
            assertThrows(TorBoxFailure::class.java){second.cached(secret,listOf(hash))}
            assertEquals(1,http.requests.size)
            now+=59_000;assertTrue(second.cached(secret,listOf(hash)).isEmpty())
            assertEquals(2,http.requests.size)
        } finally { telemetry.close() }
    }

}
