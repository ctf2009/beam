package dev.beam

import java.net.URI
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class CinemetaRedirectTests {
    private val original = URI("https://v3-cinemeta.strem.io/meta/series/tt38772225.json")
    @Test fun followsKnownCinemetaRedirectAndReturnsMetadata() {
        val called = mutableListOf<URI>()
        val body = "metadata".toByteArray()
        val result = fetchCinemeta(original) { uri ->
            called.add(uri)
            if(uri == original) MetadataHttpResponse(307, byteArrayOf(),
                "https://cinemeta-live.strem.io/meta/series/tt38772225.json")
            else MetadataHttpResponse(200, body)
        }
        assertEquals(2, called.size)
        assertEquals("cinemeta-live.strem.io", called.last().host)
        assertEquals(200, result.status)
        assertArrayEquals(body, result.bytes)
    }
    @Test fun refusesUntrustedDestinationsBeforeSendingAnotherRequest() {
        for(destination in listOf("http://cinemeta-live.strem.io/x", "https://evil.example/x",
            "https://127.0.0.1/x", "https://cinemeta-live.strem.io:8443/x",
            "https://user@cinemeta-live.strem.io/x", "https://cinemeta-live.strem.io.evil.example/x")) {
            var calls=0
            assertThrows(IllegalArgumentException::class.java) {
                fetchCinemeta(original) { calls++;MetadataHttpResponse(307,byteArrayOf(),destination) }
            }
            assertEquals(1,calls)
        }
    }
    @Test fun boundsRedirectChainsRejectsLoopsAndRequiresLocation() {
        var calls=0
        assertThrows(IllegalStateException::class.java) {
            fetchCinemeta(original) { calls++;MetadataHttpResponse(302,byteArrayOf(),"/redirect/$calls") }
        }
        assertEquals(4,calls)
        assertThrows(IllegalArgumentException::class.java) {
            fetchCinemeta(original) { MetadataHttpResponse(307,byteArrayOf(),original.toString()) }
        }
        assertThrows(IllegalStateException::class.java) {
            fetchCinemeta(original) { MetadataHttpResponse(307,byteArrayOf()) }
        }
        assertEquals(403,fetchCinemeta(original) { MetadataHttpResponse(403,byteArrayOf()) }.status)
    }
}
