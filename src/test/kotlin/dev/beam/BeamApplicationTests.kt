package dev.beam

import dev.beam.matching.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Assertions.*
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.web.context.WebApplicationContext
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*
import org.springframework.mock.web.MockHttpSession
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.mockito.Mockito
import org.mockito.BDDMockito.given
import tools.jackson.databind.json.JsonMapper
import java.nio.file.Files

@SpringBootTest(properties=["beam.anime.mapping-enabled=false","server.ssl.enabled=false","beam.movies.enabled=false","beam.series.enabled=false"])
class BeamApplicationTests {
 private val testClientIp="192.0.2."+clientSequence.incrementAndGet()
 companion object {
  private val clientSequence=java.util.concurrent.atomic.AtomicInteger()
  val dir=Files.createTempDirectory("beam-test-")
  val keyDir=Files.createTempDirectory("beam-test-key-")
  @JvmStatic @DynamicPropertySource fun props(r:DynamicPropertyRegistry){
   r.add("beam.data-dir"){dir.toString()};r.add("spring.datasource.url"){"jdbc:sqlite:"+dir.resolve("beam.db")}
   r.add("beam.master-key-file"){keyDir.resolve("master.key").toString()}
  }
 }
 @Autowired lateinit var context:WebApplicationContext
 @Autowired lateinit var history:SearchHistory
 @Autowired lateinit var accounts:Accounts
 @Autowired lateinit var configs:Configurations
 @MockitoBean lateinit var provider:PremiumizeApi
 @MockitoBean lateinit var mockStreams:MockStreams
 @MockitoBean lateinit var metadata:MetadataResolver
 @MockitoBean lateinit var prowlarrHttp:ProwlarrHttp
 @Autowired lateinit var prowlarr:ProwlarrConfiguration
 lateinit var mvc:MockMvc
 val json=JsonMapper.builder().build()
 @BeforeEach fun setup(){
  mvc=MockMvcBuilders.webAppContextSetup(context).apply<org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder>(springSecurity()).build()
  accounts.store.jdbc.update("DELETE FROM configurations");accounts.store.jdbc.update("DELETE FROM accounts")
  accounts.store.jdbc.update("DELETE FROM prowlarr_connection")
  accounts.store.jdbc.update("UPDATE mfa_policy SET require_admin=1,require_user=1,revision=1")
  accounts.store.jdbc.update("DELETE FROM mfa_reminder_dismissals")
  
  given(provider.checkConnection(Mockito.anyString())).willReturn(ConnectionResult("CONNECTED",true))
  given(mockStreams.results(Mockito.anyString(),Mockito.anyString())).willReturn(emptyList())
  given(metadata.resolve((Mockito.any(VideoRequest::class.java) ?: VideoRequest.parse("movie","tt1375666")!!))).willReturn(MetadataResolution(ResolutionStatus.NOT_FOUND))
 }
 inner class Browser{
  var session:MockHttpSession?=null;var token=""
  fun call(path:String,method:String="GET",body:Any?=null,expected:Int=200,csrf:Boolean=true):tools.jackson.databind.JsonNode{
   if(method!="GET" && csrf && token.isEmpty())refresh()
   val builder=when(method){"POST"->post(path);"PUT"->put(path);"DELETE"->delete(path);else->get(path)}
   // Each test is an independent browser network; retain real throttling within the test.
   builder.with { request -> request.remoteAddr=testClientIp;request }
   session?.let{if(!it.isInvalid)builder.session(it)}
   if(method!="GET" && csrf)builder.header("X-CSRF-TOKEN",token)
   if(body!=null)builder.contentType("application/json").content(json.writeValueAsString(body))
   val result=mvc.perform(builder).andReturn()
   assertEquals(expected,result.response.status,method+" "+path+" "+result.response.contentAsString)
   session=result.request.getSession(false) as? MockHttpSession
   return if(result.response.contentAsString.isBlank())json.createObjectNode() else json.readTree(result.response.contentAsString)
  }
  fun refresh():tools.jackson.databind.JsonNode{
   val r=call("/api/auth/session");token=r.path("csrf").path("token").asText();return r
  }
  fun login(name:String,password:String):String{
   refresh();val r=call("/api/auth/login","POST",mapOf("username" to name,"password" to password));refresh()
   return r.path("stage").asText()
  }
  fun enrol(){
   refresh();val r=call("/api/auth/mfa/enrolment","POST",emptyMap<String,String>())
   call("/api/auth/mfa/enrolment/confirm","POST",mapOf("enrolmentId" to r.path("enrolmentId").asText(),"code" to accounts.secrets.totp(r.path("secret").asText())))
   refresh()
  }
 }
 val pass="a long test password for Beam"
 fun onboard(name:String,role:String="USER"):Pair<Browser,Account>{
  val a=accounts.create(name,role,pass,false,"TEST");val b=Browser()
  assertEquals("ENROL_MFA",b.login(name,pass));b.enrol();return b to accounts.store.account(a.id)!!
 }
 @Test fun mfaPolicyDefaultsOffAndSurvivesServiceRecreation(){
  accounts.store.jdbc.update("DELETE FROM mfa_policy")
  val policy=MfaPolicy(accounts.store)
  assertEquals(MfaPolicyState(false,false,1),policy.current())
  policy.update(MfaRequirements(true,false),"TEST")
  assertEquals(MfaPolicyState(true,false,2),MfaPolicy(accounts.store).current())
 }
 @Test fun disabledMfaAllowsPasswordLoginAndAddonButPreservesOwnership(){
  accounts.store.jdbc.update("UPDATE mfa_policy SET require_admin=0,require_user=0")
  val a=accounts.create("nomfa","USER",pass,false,"TEST")
  val b=Browser();assertEquals("AUTHENTICATED",b.login(a.username,pass))
  assertFalse(b.refresh().path("account").path("mfaRequired").asBoolean())
  b.call("/api/admin/security/mfa",expected=403)
  val cfg=configs.save(a.id,ConfigurationInput("Room","premiumize","synthetic"))
  val path=java.net.URI(configs.installation(a,cfg["id"].toString())["manifestUrl"]!!).path
  Browser().call(path)
  (b.session!!.getAttribute("login") as LoginState).authenticatedAt=0
  b.call("/api/account/api-key/rotate","POST",emptyMap<String,String>(),403)
  b.call("/api/auth/reauthenticate","POST",mapOf("password" to pass))
  b.refresh();b.call("/api/account/api-key/rotate","POST",emptyMap<String,String>(),204)
  Browser().call(path,expected=401)
  val temporary=accounts.create("temporary","USER",pass,true,"TEST")
  assertEquals("CHANGE_PASSWORD",Browser().login(temporary.username,pass))
 }
 @Test fun policyRequiresAdminCsrfAndRecentAuthenticationAndInvalidatesAffectedSessions(){
  accounts.store.jdbc.update("UPDATE mfa_policy SET require_admin=0,require_user=0")
  val adminAccount=accounts.create("policyadmin","ADMIN",pass,false,"TEST")
  val userAccount=accounts.create("policyuser","USER",pass,false,"TEST")
  val admin=Browser();val user=Browser()
  assertEquals("AUTHENTICATED",admin.login(adminAccount.username,pass))
  assertEquals("AUTHENTICATED",user.login(userAccount.username,pass))
  val cfg=configs.save(userAccount.id,ConfigurationInput("Room","premiumize","synthetic"))
  val path=java.net.URI(configs.installation(userAccount,cfg["id"].toString())["manifestUrl"]!!).path
  val body=mapOf("requireAdminMfa" to false,"requireUserMfa" to true)
  Browser().call("/api/admin/security/mfa",expected=401)
  user.call("/api/admin/security/mfa","PUT",body,403)
  admin.call("/api/admin/security/mfa","PUT",body,403,false)
  val state=admin.session!!.getAttribute("login") as LoginState
  state.authenticatedAt=0
  admin.call("/api/admin/security/mfa","PUT",body,403)
  state.authenticatedAt=System.currentTimeMillis()
  assertTrue(admin.call("/api/admin/security/mfa").path("showReminder").asBoolean())
  admin.call("/api/admin/security/mfa/dismiss-reminder","POST",expected=204)
  assertFalse(admin.call("/api/admin/security/mfa").path("showReminder").asBoolean())
  admin.call("/api/admin/security/mfa","PUT",body)
  assertTrue(admin.refresh().path("authenticated").asBoolean())
  assertTrue(admin.call("/api/admin/security/mfa").path("showReminder").asBoolean())
  assertEquals("ANONYMOUS",user.refresh().path("stage").asText())
  Browser().call(path,expected=401)
  assertEquals("ENROL_MFA",user.login(userAccount.username,pass));user.enrol()
  Browser().call(path)
  admin.call("/api/admin/security/mfa","PUT",body+("requireAdminMfa" to true))
  assertEquals("ANONYMOUS",admin.refresh().path("stage").asText())
  assertEquals("ENROL_MFA",admin.login(adminAccount.username,pass));admin.enrol()
  assertFalse(admin.call("/api/admin/security/mfa").path("showReminder").asBoolean())
 }
 @Test fun disabledPolicyRetainsAuthenticatorAndReenabledPolicyRequiresIt(){
  val(admin,_)=onboard("toggleadmin","ADMIN");val(user,a)=onboard("toggleuser")
  admin.call("/api/admin/security/mfa","PUT",mapOf("requireAdminMfa" to true,"requireUserMfa" to false))
  assertEquals(a.mfaSecret,accounts.store.account(a.id)!!.mfaSecret)
  assertEquals("ANONYMOUS",user.refresh().path("stage").asText())
  assertEquals("AUTHENTICATED",user.login(a.username,pass))
  user.call("/api/auth/reauthenticate","POST",mapOf("password" to pass));user.refresh()
  admin.call("/api/admin/security/mfa","PUT",mapOf("requireAdminMfa" to true,"requireUserMfa" to true))
  assertEquals("ANONYMOUS",user.refresh().path("stage").asText())
  assertEquals("VERIFY_MFA",user.login(a.username,pass))
  user.call("/api/configurations",expected=401)
  user.call("/api/auth/mfa/verify","POST",mapOf("code" to "invalid"),401)
 }
 @Test fun targetedLinkRefreshRequiresOwnerAndCsrfAndKeepsInstallUrl(){
  val(user,account)=onboard("refreshowner");val(other,_)=onboard("refreshother")
  val cfg=configs.save(account.id,ConfigurationInput("Room","premiumize","synthetic"));val id=cfg["id"].toString()
  val url=user.call("/api/configurations/$id/installation").path("manifestUrl").asText()
  other.call("/api/configurations/$id/refresh-streams","POST",expected=404)
  user.call("/api/configurations/$id/refresh-streams","POST",expected=403,csrf=false)
  val before=configs.playbackConfiguration(id,account.id)
  user.call("/api/configurations/$id/refresh-streams","POST",expected=204)
  assertFalse(configs.isCurrent(before))
  assertEquals(url,user.call("/api/configurations/$id/installation").path("manifestUrl").asText())
 }
 @Test fun searchHistoryIsAdminOnlyAndMutationsRequireCsrfAndRecentMfa(){
  val(admin,_)=onboard("historyadmin","ADMIN");val(user,_)=onboard("historyuser")
  Browser().call("/api/admin/search-history",expected=401)
  user.call("/api/admin/search-history",expected=403)
  user.call("/api/admin/search-history/summary",expected=403)
  admin.call("/api/admin/search-history")
  admin.call("/api/admin/search-history?limit=101",expected=400)
  admin.call("/api/admin/search-history/clear","POST",emptyMap<String,String>(),403,false)
  admin.call("/api/admin/search-history/policy","PUT",mapOf("retentionDays" to 7,"maxEntries" to 100))
  assertEquals(7,history.policy().retentionDays)
  val state=admin.session!!.getAttribute("login") as LoginState
  state.authenticatedAt=System.currentTimeMillis()-301000
  admin.call("/api/admin/search-history/clear","POST",emptyMap<String,String>(),403)
  admin.call("/api/admin/search-history/policy","PUT",mapOf("retentionDays" to 14,"maxEntries" to 100),403)
  state.authenticatedAt=System.currentTimeMillis()
  admin.call("/api/admin/search-history/clear","POST",emptyMap<String,String>())
 }
 @Test fun completeProvisioningConfigurationAndRotation(){
  val(admin,adminAccount)=onboard("admin","ADMIN");assertNull(adminAccount.keyHash)
  assertThrows(ApiError::class.java){accounts.create("anotheradmin","ADMIN",pass,false,"TEST")}
  admin.call("/api/configurations","POST",mapOf("name" to "bad","provider" to "premiumize","providerKey" to "secret"),403)
  val created=admin.call("/api/admin/users","POST",mapOf("username" to "alice"),201);val user=Browser()
  assertEquals("CHANGE_PASSWORD",user.login("alice",created.path("temporaryPassword").asText()))
  user.call("/api/configurations",expected=401)
  user.call("/api/auth/required-password-change","POST",mapOf("newPassword" to pass));user.refresh();user.enrol()
  user.call("/api/admin/users",expected=403)
  val input=mapOf("name" to "Living room","provider" to "premiumize","providerKey" to "test-provider-secret","maxFileSizeBytes" to 15000000000L,"excludedSources" to listOf("CAM"))
  user.call("/api/configurations","POST",input,403,false)
  val c1=user.call("/api/configurations","POST",input,201);val id=c1.path("id").asText()
  val c2=user.call("/api/configurations","POST",input+("name" to "Bedroom"),201)
  assertNotEquals(id,c2.path("id").asText());assertFalse(c1.has("secret"));assertFalse(c1.has("providerKey"))
  user.call("/api/configurations/"+id+"/verify","POST",emptyMap<String,String>())
  Mockito.verify(provider).checkConnection("test-provider-secret")
  assertFalse(configs.owned(id,created.path("id").asText())["secret"].toString().contains("test-provider-secret"))
  val installation=user.call("/api/configurations/"+id+"/installation")
  assertFalse(installation.has("lanManifestUrl"))
  val path=java.net.URI(installation.path("manifestUrl").asText()).path
  assertEquals(404,mvc.perform(get(path).header("X-Beam-Lan-Addon","true")).andReturn().response.status)
  val anon=Browser();val manifest=anon.call(path)
  assertEquals("beam — Living room",manifest.path("name").asText())
  assertEquals(0,anon.call(path.replace("manifest.json","stream/movie/tt1254207.json")).path("streams").size())
  val other=onboard("bob").first;other.call("/api/configurations/"+id+"/installation",expected=404)
  user.call("/api/account/api-key/rotate","POST",emptyMap<String,String>(),204);anon.call(path,expected=401)
  val newPath=java.net.URI(user.call("/api/configurations/"+id+"/installation").path("manifestUrl").asText()).path
  assertNotEquals(path,newPath);assertEquals(manifest.path("id").asText(),anon.call(newPath).path("id").asText())
  assertEquals("wal",accounts.store.jdbc.queryForObject("PRAGMA journal_mode",String::class.java))
 }
 @Test fun recoveryAndReplay(){
  assertEquals("287082",accounts.secrets.totp("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ",1))
  val(admin,_)=onboard("adminreset","ADMIN");val(user,a)=onboard("recoveruser")
  val secret=accounts.secrets.decrypt(a.mfaSecret!!,"mfa:"+a.id)
  assertThrows(ApiError::class.java){accounts.verifyTotp(a,accounts.secrets.totp(secret))}
  user.call("/api/auth/mfa/enrolment","POST",emptyMap<String,String>(),403)
  admin.call("/api/admin/users/"+a.id+"/mfa-reset","POST",emptyMap<String,String>(),204)
  assertEquals("ANONYMOUS",user.refresh().path("stage").asText())
  assertEquals("ENROL_MFA",user.login(a.username,pass))
  user.call("/api/account/api-key/rotate","POST",emptyMap<String,String>(),401);user.enrol()
  assertTrue(user.refresh().path("authenticated").asBoolean())
 }
 @Test fun mockedStreamsStillEnforceKeysOwnershipAndRotation(){
  val(user,a)=onboard("mockowner")
  val(_,other)=onboard("mockother")
  val cfg=configs.save(a.id,ConfigurationInput("Mock room","premiumize","synthetic-key"))
  val otherCfg=configs.save(other.id,ConfigurationInput("Other room","premiumize","synthetic-key"))
  val manifest=java.net.URI(configs.installation(a,cfg["id"].toString())["manifestUrl"]!!).path
  val base=manifest.removeSuffix("manifest.json")
  val fixture=MockStreams(true,"https://beam.example")
  given(mockStreams.enabled).willReturn(true)
  for((type,video) in listOf("movie" to "tt1375666","series" to "tt0944947:1:2")){
   given(mockStreams.results(type,video)).willReturn(fixture.results(type,video))
   val reply=Browser().call(base+"stream/$type/$video.json")
   assertEquals("beam MOCK — no playback",reply.path("streams")[0].path("name").asText())
   assertEquals("https://beam.example/",reply.path("streams")[0].path("externalUrl").asText())
   assertTrue(reply.path("streams")[0].path("description").asText().contains("$type / $video"))
   assertFalse(reply.path("streams")[0].has("title"),"Stremio treats title as a duplicate of description")
  }
  assertTrue(Browser().call(manifest).path("description").asText().contains("mock mode"))
  Browser().call(base.replace(cfg["id"].toString(),otherCfg["id"].toString())+"stream/movie/tt1375666.json",expected=404)
  Browser().call("/addon/"+"x".repeat(43)+"/"+cfg["id"]+"/stream/movie/tt1375666.json",expected=401)
  Browser().call(base+"stream/movie/not-an-id.json",expected=404)
  Browser().call(base+"stream/tv/tt1375666.json",expected=404)
  Browser().call(base+"stream/series/tt0944947.json",expected=404)
  Browser().call(base+"stream/series/tt0944947:1.json",expected=404)
  Browser().call(base+"stream/movie/tt1375666:1:2.json",expected=404)
  Mockito.verify(metadata,Mockito.times(2)).resolve((Mockito.any(VideoRequest::class.java) ?: VideoRequest.parse("movie","tt1375666")!!))
  user.call("/api/account/api-key/rotate","POST",emptyMap<String,String>(),204)
  Browser().call(manifest,expected=401)
  Browser().call(base+"stream/movie/tt1375666.json",expected=401)
  Mockito.verify(provider,Mockito.never()).checkConnection(Mockito.anyString())
  assertTrue(MockStreams(false,"https://beam.example").results("movie","tt1375666").isEmpty())
 }
 @Test fun webSecurityAndCsrf(){
  val b=Browser();val response=mvc.perform(get("/api/auth/session")).andReturn().response
  assertNull(response.getHeader("Access-Control-Allow-Origin"))
  assertEquals("no-referrer",response.getHeader("Referrer-Policy"))
  assertTrue(response.getHeader("Content-Security-Policy")!!.contains("frame-ancestors 'none'"))
  b.call("/api/auth/login","POST",mapOf("username" to "unknown","password" to pass),403,false)
  val(user,a)=onboard("csrfuser");val foreign=Browser();foreign.refresh();user.token=foreign.token
  user.call("/api/auth/logout","POST",emptyMap<String,String>(),403)
  user.refresh()
  val hostile=mvc.perform(post("/api/auth/logout").session(user.session!!)
      .header("X-CSRF-TOKEN",user.token).header("Origin","https://unrelated.example")).andReturn().response
  assertEquals(403,hostile.status)
  user.refresh();user.call("/api/auth/logout","POST",emptyMap<String,String>(),204)
  assertEquals("VERIFY_MFA",user.login(a.username,pass));user.call("/api/configurations",expected=401)
  user.call("/api/auth/mfa/verify","POST",mapOf("code" to "not-a-code"),401)
  val result=mvc.perform(get("/addon/invalid/id/manifest.json")).andReturn().response
  assertEquals(401,result.status);assertEquals("*",result.getHeader("Access-Control-Allow-Origin"))
 }
 @Test fun cacheClearIsSelectiveAndRequiresAdminCsrfAndRecentAuthentication(){
  val(admin,_)=onboard("clearadmin","ADMIN");val(user,_)=onboard("clearuser")
  val cache=context.getBean(ContentCache::class.java)
  accounts.store.jdbc.update("DELETE FROM content_cache")
  for(prefix in listOf("indexer","torrent","user-torrent")) cache.put("beam:$prefix:fixture",mapOf("test" to true),3600)
  Browser().call("/api/admin/caches",expected=401)
  user.call("/api/admin/caches",expected=403)
  user.call("/api/admin/caches/torrent/clear","POST",emptyMap<String,String>(),403)
  admin.call("/api/admin/caches/torrent/clear","POST",emptyMap<String,String>(),403,false)
  assertEquals(8,admin.call("/api/admin/caches").path("caches").size())
  for(name in listOf("indexer","torrent","user-torrent")) {
   assertEquals(1,admin.call("/api/admin/caches/$name/clear","POST",emptyMap<String,String>()).path("deletedRows").asInt())
   assertEquals(0,admin.call("/api/admin/caches/$name/clear","POST",emptyMap<String,String>()).path("deletedRows").asInt())
  }
  admin.call("/api/admin/caches/metadata/clear","POST",emptyMap<String,String>())
  admin.call("/api/admin/caches/unknown/clear","POST",emptyMap<String,String>(),404)
  (admin.session!!.getAttribute("login") as LoginState).authenticatedAt=System.currentTimeMillis()-300001
  admin.call("/api/admin/caches/torrent/clear","POST",emptyMap<String,String>(),403)
 }
 @Test fun providerCatalogRequiresAuthenticatedUserAndListsRegisteredImplementations(){
  Browser().call("/api/providers",expected=401)
  val(admin,_)=onboard("catalogadmin","ADMIN");admin.call("/api/providers",expected=403)
  val(user,a)=onboard("cataloguser")
  val providers=user.call("/api/providers")
  assertEquals(setOf("premiumize","torbox"),providers.toList().map { it.path("id").asText() }.toSet())
  assertThrows(ApiError::class.java) { configs.save(a.id,ConfigurationInput("Unknown","unsupported","key")) }
 }
 @Test fun cachePolicyRequiresAdminCsrfAndRecentAuthentication(){
  val(admin,_)=onboard("cacheadmin","ADMIN")
  val(user,_)=onboard("cacheuser")
  val input=mapOf("maxSizeMb" to 50,"maxEntries" to 10000,"ttlSeconds" to 3600,"retrySeconds" to 120)
  Browser().call("/api/admin/metadata-cache",expected=401)
  user.call("/api/admin/metadata-cache",expected=403)
  user.call("/api/admin/metadata-cache","PUT",input,403)
  admin.call("/api/admin/metadata-cache","PUT",input,403,false)
  val updated=admin.call("/api/admin/metadata-cache","PUT",input)
  assertEquals(50,updated.path("policy").path("maxSizeMb").asInt())
  assertEquals(10000,admin.call("/api/admin/metadata-cache").path("policy").path("maxEntries").asInt())
  admin.call("/api/admin/metadata-cache","PUT",input+("maxEntries" to 0),400)
  val state=admin.session!!.getAttribute("login") as LoginState
  state.authenticatedAt=System.currentTimeMillis()-300001
  admin.call("/api/admin/metadata-cache","PUT",input,403)
 }
 @Test fun prowlarrAdministrationIsProtectedAndSecretIsEncrypted(){
  val(admin,_)=onboard("searchadmin","ADMIN");val(user,_)=onboard("searchuser")
  val input=mapOf("baseUrl" to "http://prowlarr:9696/base","apiKey" to "synthetic-prowlarr-key","enabled" to true,"mode" to "STRUCTURED")
  Browser().call("/api/admin/prowlarr",expected=401)
  user.call("/api/admin/prowlarr",expected=403)
  user.call("/api/admin/prowlarr","PUT",input,403)
  admin.call("/api/admin/prowlarr","PUT",input,403,false)
  val saved=admin.call("/api/admin/prowlarr","PUT",input)
  assertFalse(saved.toString().contains("synthetic-prowlarr-key"))
  assertFalse(accounts.store.jdbc.queryForObject("SELECT secret FROM prowlarr_connection",String::class.java)!!.contains("synthetic-prowlarr-key"))
  admin.call("/api/admin/prowlarr","PUT",input-("apiKey"))
  assertEquals("synthetic-prowlarr-key",prowlarr.connection()!!.key)
  admin.call("/api/admin/prowlarr","PUT",input+("baseUrl" to "http://user:pass@host"),400)
  given(prowlarrHttp.get(java.net.URI("http://prowlarr:9696/base/api/v1/system/status"),"synthetic-prowlarr-key"))
   .willReturn(MetadataHttpResponse(200,"""{"version":"test"}""".toByteArray()))
  assertEquals("CONNECTED",admin.call("/api/admin/prowlarr/verify","POST",emptyMap<String,String>()).path("status").asText())
  admin.call("/api/admin/prowlarr/verify","POST",emptyMap<String,String>(),403,false)
  (admin.session!!.getAttribute("login") as LoginState).authenticatedAt=System.currentTimeMillis()-300001
  admin.call("/api/admin/prowlarr","PUT",input,403)
  admin.call("/api/admin/prowlarr/verify","POST",emptyMap<String,String>(),403)
 }
 @Test fun telemetryIsAdminOnlyAndNeverIncludesAddonSecrets(){
  val(admin,_)=onboard("telemetryadmin","ADMIN");val(user,a)=onboard("telemetryuser")
  Browser().call("/api/admin/telemetry",expected=401)
  user.call("/api/admin/telemetry",expected=403)
  Browser().call("/actuator/metrics",expected=401)
  user.call("/actuator/metrics",expected=403)
  val cfg=configs.save(a.id,ConfigurationInput("Secret room","premiumize","synthetic-private-provider-key"))
  val path=java.net.URI(configs.installation(a,cfg["id"].toString())["manifestUrl"]!!).path.replace("manifest.json","stream/movie/tt1254207.json")
  val response=mvc.perform(get(path)).andReturn().response
  val traceId=response.getHeader("X-Beam-Trace-Id")!!
  assertTrue(Regex("[0-9a-f]{32}").matches(traceId))
  val snapshot=admin.call("/api/admin/telemetry")
  val spans=snapshot.path("spans").filter { it.path("traceId").asText()==traceId }
  assertEquals(setOf("beam.stream","beam.auth","beam.metadata.resolve","beam.discovery"),spans.map { it.path("name").asText() }.toSet())
  val text=snapshot.toString()
  assertFalse(text.contains(path));assertFalse(text.contains("synthetic-private-provider-key"));assertFalse(text.contains("Secret room"))
  assertFalse(text.contains(accounts.secrets.decrypt(a.keyCipher!!,"beam-key:"+a.id)))
  assertFalse(text.contains("tt1254207"))
  val metrics=admin.call("/actuator/metrics")
  assertTrue(metrics.path("names").any { it.asText()=="beam.stage.duration" })
  assertFalse(metrics.path("names").any { it.asText()=="http.server.requests" })
  admin.call("/actuator/env",expected=403)
 }
 @Test fun streamRequestCallsProwlarrOnlyAfterAuthAndResolvedMetadata(){
  val(user,a)=onboard("discoveryuser")
  val cfg=configs.save(a.id,ConfigurationInput("Discovery","premiumize","synthetic-provider-key"))
  val base=java.net.URI(configs.installation(a,cfg["id"].toString())["manifestUrl"]!!).path.removeSuffix("manifest.json")
  val request=VideoRequest.parse("series","tt0944947:1:2")!!
  val resolved=MetadataResolution(ResolutionStatus.FOUND,TitleMetadata("tt0944947","series","Game of Thrones",2011,2019,"CINEMETA","tt0944947"),
   EpisodeMetadata(request.videoId,"tt0944947",1,2,"The Kingsroad",null),true)
  given(metadata.resolve(request)).willReturn(resolved)
  given(mockStreams.results("series",request.videoId)).willReturn(MockStreams(true,"https://beam.example").results("series",request.videoId))
  prowlarr.save(ProwlarrInput("http://prowlarr:9696/base","synthetic-key",true,SearchMode.STRUCTURED),"TEST")
  given(prowlarrHttp.get(java.net.URI("http://prowlarr:9696/base/api/v1/indexer"),"synthetic-key")).willReturn(
   MetadataHttpResponse(200,"""[{"id":2,"name":"Test indexer","enable":true,"protocol":"torrent"}]""".toByteArray()))
  val uri=java.net.URI("http://prowlarr:9696/base/api/v1/search?query=Game+of+Thrones+%7Bseason%3A1%7D%7Bepisode%3A2%7D&type=tvsearch&categories=5000&indexerIds=2&limit=100")
  given(prowlarrHttp.get(uri,"synthetic-key")).willReturn(MetadataHttpResponse(200,"""[{"title":"Example S01E02","size":123,"infoHash":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"}]""".toByteArray()))
  val path=base+"stream/series/${request.videoId}.json"
  val response=mvc.perform(get(path)).andReturn().response
  assertEquals(200,response.status);assertEquals("CANDIDATES",response.getHeader("X-Beam-Discovery-Status"))
  assertEquals("1",response.getHeader("X-Beam-Discovery-Count"))
  assertTrue(response.contentAsString.contains("Candidates are not matched or cache-checked"))
  assertFalse(json.readTree(response.contentAsString).path("streams")[0].has("url"))
  Mockito.verify(prowlarrHttp).get(uri,"synthetic-key")
  Mockito.clearInvocations(prowlarrHttp)
  Browser().call(base+"stream/series/invalid.json",expected=404)
  given(metadata.resolve(request)).willReturn(MetadataResolution(ResolutionStatus.EPISODE_NOT_FOUND))
  assertEquals("METADATA_UNAVAILABLE",mvc.perform(get(path)).andReturn().response.getHeader("X-Beam-Discovery-Status"))
  user.call("/api/account/api-key/rotate","POST",emptyMap<String,String>(),204)
  Browser().call(path,expected=401)
  Mockito.verifyNoInteractions(prowlarrHttp)
 }
}

