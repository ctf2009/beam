package dev.beam

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*

class LanAddonAccessTests {
    private val path="/addon/"+"a".repeat(43)+"/00000000-0000-0000-0000-000000000001/manifest.json"
    @Test fun defaultIsOffAndEnabledModeOnlyAllowsAddonReads() {
        assertNull(LanAddonAccess().baseUrl)
        assertFalse(LanAddonAccess().permits("GET",path))
        val lan=LanAddonAccess(true,"http://192.168.1.10:8080/")
        assertEquals("http://192.168.1.10:8080",lan.baseUrl)
        assertTrue(lan.permits("GET",path))
        assertTrue(lan.permits("GET",path.replace("manifest.json","stream/series/tt0944947:1:2.json")))
        assertFalse(lan.permits("POST",path))
        for(p in listOf("/","/api/auth/session","/api/admin/users","/actuator/metrics",path+"/../../api/auth/session",path.replace("manifest.json","%2e%2e/api/auth/session")))
            assertFalse(lan.permits("GET",p),p)
    }
    @Test fun requiresExplicitHttpOriginWhenEnabled() {
        for(url in listOf("","https://beam.local","http://user@beam.local","http://beam.local/api","http://beam.local?x=1","http://beam.local#x"))
            assertThrows(Exception::class.java) { LanAddonAccess(true,url) }
    }
}
