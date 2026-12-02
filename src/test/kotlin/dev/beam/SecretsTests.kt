package dev.beam
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*
import java.nio.file.Files

class SecretsTests {
 @Test fun encryptionBindsContextAndDetectsTampering(){
  val root=Files.createTempDirectory("beam-crypto")
  val s=Secrets(root.resolve("data").toString(),root.resolve("keys/master.key").toString())
  val plain="synthetic-provider-key"
  val first=s.encrypt(plain,"provider:one")
  val second=s.encrypt(plain,"provider:one")
  assertNotEquals(first,second)
  assertFalse(first.contains(plain))
  assertEquals(plain,s.decrypt(first,"provider:one"))
  assertThrows(Exception::class.java){s.decrypt(first,"provider:two")}
  val index=first.length-5
  val changed=first.substring(0,index)+(if(first[index]=='A')"B" else "A")+first.substring(index+1)
  assertThrows(Exception::class.java){s.decrypt(changed,"provider:one")}
  val other=Secrets(root.resolve("otherdata").toString(),root.resolve("otherkeys/master.key").toString())
  assertThrows(Exception::class.java){other.decrypt(first,"provider:one")}
  val restored=Secrets(root.resolve("data").toString(),root.resolve("keys/master.key").toString())
  assertEquals(plain,restored.decrypt(first,"provider:one"))
 }
 @Test fun missingKeyNeverReplacesExistingDatabaseKey(){
  val root=Files.createTempDirectory("beam-missing-key")
  val data=Files.createDirectories(root.resolve("data"))
  Files.write(data.resolve("beam.db"),byteArrayOf(1))
  assertThrows(IllegalArgumentException::class.java){Secrets(data.toString(),root.resolve("keys/master.key").toString())}
  assertFalse(Files.exists(root.resolve("keys/master.key")))
 }
}
