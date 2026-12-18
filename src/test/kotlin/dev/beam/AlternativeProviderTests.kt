package dev.beam

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.web.context.WebApplicationContext
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity
import java.nio.file.Files

/** A test-only implementation with no Premiumize API dependency. Never registered in production. */
@SpringBootTest(properties=["beam.anime.mapping-enabled=false","server.ssl.enabled=false","beam.lan-addon.enabled=true","beam.lan-addon.url=http://192.168.1.10:8080"])
@Import(AlternativeProviderTests.Fixture::class)
class AlternativeProviderTests {
    companion object {
        private val dir=Files.createTempDirectory("beam-alternative-")
        private val key=Files.createTempDirectory("beam-alternative-key-").resolve("master.key")
        @JvmStatic @DynamicPropertySource fun props(r:DynamicPropertyRegistry) {
            r.add("beam.data-dir") { dir.toString() };r.add("spring.datasource.url") { "jdbc:sqlite:"+dir.resolve("beam.db") }
            r.add("beam.master-key-file") { key.toString() }
        }
    }
    @TestConfiguration class Fixture {
        @Bean fun alternative():StreamProvider=object:StreamProvider {
            override val id="fixture"
            override val displayName="Fixture provider"
            override fun checkConnection(credential:ProviderCredential)=ConnectionResult("CONNECTED")
            override fun resolve(request:PlaybackRequest):StreamResult {
                assertEquals("fixture",request.configuration.providerId)
                assertEquals("fixture-secret",request.configuration.credential.reveal())
                return StreamResult(StreamStatus.FOUND,listOf(PlayableStream("Fixture","Synthetic fixture",
                    "https://example.invalid/synthetic",emptyMap())))
            }
        }
    }
    @Autowired lateinit var context:WebApplicationContext
    @Autowired lateinit var accounts:Accounts
    @Autowired lateinit var configs:Configurations
    @Test fun registeredProviderCanBeConfiguredAndUsedWithoutChangingApplicationOrSchema() {
        val account=accounts.create("fixture-user","USER","a long fixture test password",false,"TEST")
        accounts.store.jdbc.update("UPDATE accounts SET mfa_secret=? WHERE id=?",accounts.secrets.encrypt("EXAMPLE","mfa:"+account.id),account.id)
        val owner=accounts.store.account(account.id)!!
        val config=configs.save(owner.id,ConfigurationInput("Alternative","fixture","fixture-secret"))
        val path=java.net.URI(configs.installation(owner,config["id"].toString())["manifestUrl"]!!).path
        val links=configs.installation(owner,config["id"].toString())
        assertEquals("http://192.168.1.10:8080"+path,links["lanManifestUrl"])
        assertTrue(links["manifestUrl"]!!.startsWith("https://"))
        val mvc=MockMvcBuilders.webAppContextSetup(context).apply<org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder>(springSecurity()).build()
        val response=mvc.perform(get(path.replace("manifest.json","stream/movie/tt0133093.json"))).andReturn().response
        assertEquals(200,response.status);assertEquals("FOUND",response.getHeader("X-Beam-Movie-Status"))
        assertTrue(response.contentAsString.contains("https://example.invalid/synthetic"))
        assertTrue(mvc.perform(get(path)).andReturn().response.contentAsString.contains("Fixture provider"))
        assertEquals(200,mvc.perform(get(path).header("X-Beam-Lan-Addon","true")).andReturn().response.status)
        assertEquals(404,mvc.perform(get("/api/auth/session").header("X-Beam-Lan-Addon","true")).andReturn().response.status)
        assertEquals(401,mvc.perform(get(path.replace(path.split('/')[2],"z".repeat(43))).header("X-Beam-Lan-Addon","true")).andReturn().response.status)
        assertThrows(ApiError::class.java) {
            configs.save(owner.id,ConfigurationInput("Switched","premiumize"),config["id"].toString())
        }
        configs.save(owner.id,ConfigurationInput("Switched","premiumize","replacement-secret"),config["id"].toString())
        val changed=configs.playbackConfiguration(config["id"].toString(),owner.id)
        assertEquals("premiumize",changed.providerId);assertEquals("replacement-secret",changed.credential.reveal())
    }
}
