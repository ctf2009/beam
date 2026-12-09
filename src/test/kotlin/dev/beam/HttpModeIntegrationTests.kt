package dev.beam

import java.net.CookieManager
import java.net.CookiePolicy
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import tools.jackson.databind.json.JsonMapper

/** Real socket/cookie test: default SSL is disabled by the explicit HTTP mode, not a test override. */
@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties=[
    "beam.allow-insecure-http=true","beam.public-url=http://127.0.0.1:8080"])
class HttpModeIntegrationTests {
    companion object {
        private val dir=Files.createTempDirectory("beam-http-")
        private val key=Files.createTempDirectory("beam-http-key-").resolve("master.key")
        @JvmStatic @DynamicPropertySource fun props(r:DynamicPropertyRegistry) {
            r.add("beam.data-dir"){dir.toString()};r.add("spring.datasource.url"){"jdbc:sqlite:"+dir.resolve("beam.db")}
            r.add("beam.master-key-file"){key.toString()}
        }
    }
    @Value("\${local.server.port}") var port:Int=0
    @Autowired lateinit var accounts:Accounts
    private val json=JsonMapper.builder().build()
    private val client=HttpClient.newBuilder().cookieHandler(CookieManager(null,CookiePolicy.ACCEPT_ALL)).build()
    private var token=""
    private fun request(path:String,method:String="GET",body:Any?=null,csrf:Boolean=true,origin:String="http://127.0.0.1:8080"):HttpResponse<String> {
        val builder=HttpRequest.newBuilder(URI("http://127.0.0.1:$port$path")).header("Origin",origin)
        if(method!="GET") {
            builder.header("Content-Type","application/json")
            if(csrf)builder.header("X-CSRF-TOKEN",token)
        }
        builder.method(method,if(body==null)HttpRequest.BodyPublishers.noBody() else HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)))
        return client.send(builder.build(),HttpResponse.BodyHandlers.ofString())
    }
    private fun refresh():HttpResponse<String> {
        val response=request("/api/auth/session");assertEquals(200,response.statusCode())
        val state=json.readTree(response.body());token=state.path("csrf").path("token").asText()
        assertTrue(state.path("security").path("insecureHttp").asBoolean());return response
    }
    @Test fun httpSessionsRequireCsrfMfaOwnershipAndClearTheCorrectCookieOnLogout() {
        accounts.store.jdbc.update("UPDATE mfa_policy SET require_user=1")
        accounts.create("http-user","USER","a long HTTP test password",false,"TEST")
        val first=refresh()
        val cookie=first.headers().firstValue("Set-Cookie").orElseThrow()
        assertTrue(cookie.startsWith("BEAM_SESSION_HTTP="));assertFalse(cookie.contains("Secure"))
        assertTrue(cookie.contains("HttpOnly"));assertTrue(cookie.contains("SameSite=Lax"))
        assertTrue(first.headers().firstValue("Strict-Transport-Security").isEmpty)
        val login=mapOf("username" to "http-user","password" to "a long HTTP test password")
        assertEquals(403,request("/api/auth/login","POST",login,false).statusCode())
        assertEquals(403,request("/api/auth/login","POST",login,origin="http://unrelated.example").statusCode())
        assertEquals("ENROL_MFA",json.readTree(request("/api/auth/login","POST",login).body()).path("stage").asText())
        assertEquals(401,request("/api/configurations").statusCode())
        refresh()
        val enrol=request("/api/auth/mfa/enrolment","POST",emptyMap<String,String>())
        assertEquals(200,enrol.statusCode());val data=json.readTree(enrol.body())
        val confirmed=request("/api/auth/mfa/enrolment/confirm","POST",mapOf("enrolmentId" to data.path("enrolmentId").asText(),"code" to accounts.secrets.totp(data.path("secret").asText())))
        assertEquals(200,confirmed.statusCode());refresh()
        assertEquals(403,request("/api/admin/users").statusCode())
        val created=request("/api/configurations","POST",mapOf("name" to "HTTP fixture","provider" to "premiumize","providerKey" to "synthetic-key"))
        assertEquals(201,created.statusCode());val id=json.readTree(created.body()).path("id").asText()
        val links=json.readTree(request("/api/configurations/$id/installation").body())
        assertTrue(links.path("manifestUrl").asText().startsWith("http://127.0.0.1:8080/addon/"))
        assertFalse(links.has("installUrl"))
        assertEquals(404,request("/api/configurations/00000000-0000-0000-0000-000000000000/installation").statusCode())
        val logout=request("/api/auth/logout","POST")
        assertEquals(204,logout.statusCode())
        val cleared=logout.headers().firstValue("Set-Cookie").orElseThrow()
        assertTrue(cleared.startsWith("BEAM_SESSION_HTTP="));assertTrue(cleared.contains("Max-Age=0"));assertFalse(cleared.contains("Secure"))
        assertEquals(401,request("/api/configurations").statusCode());refresh()
        assertEquals("VERIFY_MFA",json.readTree(request("/api/auth/login","POST",login).body()).path("stage").asText())
    }
}
