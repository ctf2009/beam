package dev.beam
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*

class ProviderTests {
 @Test fun distinguishesHttpSuccessFromProviderSuccess(){
  val p=PremiumizeClient()
  assertEquals("INVALID_CREDENTIALS",p.parseAccountResponse(200,"""{"status":"error","code":"authentication_failed","message":"private detail"}""".toByteArray()).status)
  assertEquals("UNAVAILABLE",p.parseAccountResponse(200,"""{"status":"error","code":"service_down"}""".toByteArray()).status)
  assertEquals("UNAVAILABLE",p.parseAccountResponse(500,"{}".toByteArray()).status)
  assertEquals("UNAVAILABLE",p.parseAccountResponse(200,"not json".toByteArray()).status)
  assertEquals("UNAVAILABLE",p.parseAccountResponse(200,ByteArray(65537)).status)
  assertEquals(ConnectionResult("CONNECTED",false),p.parseAccountResponse(200,"""{"status":"success","premium_until":null}""".toByteArray()))
  val future=System.currentTimeMillis()/1000+10000
  assertEquals(ConnectionResult("CONNECTED",true),p.parseAccountResponse(200,("{\"status\":\"success\",\"premium_until\":"+future+"}").toByteArray()))
 }
}
