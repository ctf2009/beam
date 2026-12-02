package dev.beam

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*
import org.mockito.Mockito.*
import org.springframework.boot.web.server.autoconfigure.ServerProperties
import org.springframework.boot.web.server.servlet.ConfigurableServletWebServerFactory
import org.springframework.boot.web.server.servlet.Session

class TransportPolicyTests {
    @Test fun httpsIsRequiredByDefaultAndHttpRequiresExplicitOptIn() {
        assertEquals("__Host-BEAM_SESSION",TransportPolicy(false,"https://beam.example").cookieName)
        assertThrows(IllegalArgumentException::class.java){TransportPolicy(false,"http://beam.example")}
        assertThrows(IllegalArgumentException::class.java){TransportPolicy(true,"https://beam.example")}
        val http=TransportPolicy(true,"http://beam.local:8080/")
        assertEquals("http://beam.local:8080",http.publicUrl)
        assertEquals("BEAM_SESSION_HTTP",http.cookieName)
        assertFalse(http.expiredCookie().contains("Secure"))
        for(url in listOf("http://user@beam.local","http://beam.local/path","http://beam.local?x=1","http://beam.local#x"))
            assertThrows(IllegalArgumentException::class.java){TransportPolicy(true,url)}
    }
    @Test fun serverCookiePolicyCannotAccidentallyWeakenSecureMode() {
        val factory=mock(ConfigurableServletWebServerFactory::class.java)
        val properties=ServerProperties()
        properties.servlet.session.cookie.secure=false
        properties.servlet.session.cookie.httpOnly=false
        properties.servlet.session.cookie.domain="example.test"
        TransportWebServerPolicy(TransportPolicy(false,"https://beam.example"),properties).customize(factory)
        val captured=org.mockito.ArgumentCaptor.forClass(Session::class.java)
        verify(factory).setSession(captured.capture())
        assertEquals("__Host-BEAM_SESSION",captured.value.cookie.name)
        assertEquals(true,captured.value.cookie.secure)
        assertEquals(true,captured.value.cookie.httpOnly)
        assertNull(captured.value.cookie.domain)
        assertEquals("/",captured.value.cookie.path)
    }
}
