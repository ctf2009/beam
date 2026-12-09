package dev.beam
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*

class TransportOriginTests {
    @Test fun onlyExplicitHttpsOriginsAreAccepted() {
        val p=TransportPolicy(false,"https://beam.example.com","https://beam.example-tailnet.ts.net")
        assertTrue(p.acceptsOrigin("https://beam.example.com"))
        assertTrue(p.acceptsOrigin("https://beam.example-tailnet.ts.net"))
        assertFalse(p.acceptsOrigin("https://beam.example-tailnet.ts.net.evil.test"))
        assertFalse(p.acceptsOrigin("http://beam.example-tailnet.ts.net"))
        assertFalse(p.acceptsOrigin("https://beam.example.com:444"))
        listOf("http://example.com","https://example.com/path","https://user@example.com","https://example.com?x=1").forEach {
            assertThrows(IllegalArgumentException::class.java) { TransportPolicy(false,"https://beam.example.com",it) }
        }
    }
}
