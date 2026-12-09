package dev.beam

import dev.beam.matching.*

import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import java.nio.ByteBuffer

@Component
class Secrets(@Value("\${beam.data-dir}") dir:String,
 @Value("\${beam.master-key-file}") keyFile:String) {
    private val random=SecureRandom()
    val passwords=Argon2PasswordEncoder(16,32,1,19456,2)
    private val key:ByteArray
    init {
        val path=Path.of(keyFile)
        require(!path.toAbsolutePath().normalize().startsWith(Path.of(dir).toAbsolutePath().normalize())){"Master key must be outside the database directory"}
        Files.createDirectories(Path.of(dir))
        Files.createDirectories(path.parent)
        if(Files.getFileStore(path.parent).supportsFileAttributeView("posix"))
            Files.setPosixFilePermissions(path.parent,java.nio.file.attribute.PosixFilePermissions.fromString("rwx------"))
        if(!Files.exists(path)){
            require(!Files.exists(Path.of(dir,"beam.db"))){"Master key missing for existing database; restore the key from backup."}
            try { Files.write(path,ByteArray(32).also(random::nextBytes),java.nio.file.StandardOpenOption.CREATE_NEW) }
            catch(_:java.nio.file.FileAlreadyExistsException){}
        }
        key=Files.readAllBytes(path)
        if(Files.getFileStore(path).supportsFileAttributeView("posix"))
            Files.setPosixFilePermissions(path,java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"))
        require(key.size==32){"Invalid master key"}
    }
    fun randomToken():String=Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(random::nextBytes))
    fun hash(s:String):String=Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(s.toByteArray()))
    fun encrypt(s:String,context:String):String {
        val iv=ByteArray(12).also(random::nextBytes);val c=Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE,SecretKeySpec(key,"AES"),GCMParameterSpec(128,iv))
        c.updateAAD(context.toByteArray())
        return "v1:"+Base64.getEncoder().encodeToString(iv+c.doFinal(s.toByteArray()))
    }
    fun decrypt(s:String,context:String):String {
        require(s.startsWith("v1:")){"Unsupported encrypted value"}
        val b=Base64.getDecoder().decode(s.removePrefix("v1:"));val c=Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE,SecretKeySpec(key,"AES"),GCMParameterSpec(128,b.copyOfRange(0,12)))
        c.updateAAD(context.toByteArray())
        return String(c.doFinal(b.copyOfRange(12,b.size)))
    }
    private val alphabet="ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
    fun newTotpSecret():String {
        val out=StringBuilder();var buffer=0;var bits=0
        ByteArray(20).also(random::nextBytes).forEach{
            buffer=(buffer shl 8) or (it.toInt() and 255);bits+=8
            while(bits>=5){bits-=5;out.append(alphabet[(buffer shr bits) and 31])}
        }
        return out.toString()
    }
    private fun decode32(s:String):ByteArray {
        var buffer=0;var bits=0;val out=java.io.ByteArrayOutputStream()
        s.forEach{buffer=(buffer shl 5) or alphabet.indexOf(it);bits+=5
            if(bits>=8){bits-=8;out.write((buffer shr bits) and 255)}}
        return out.toByteArray()
    }
    fun totp(secret:String,step:Long=System.currentTimeMillis()/30000):String {
        val m=Mac.getInstance("HmacSHA1");m.init(SecretKeySpec(decode32(secret),"HmacSHA1"))
        val h=m.doFinal(ByteBuffer.allocate(8).putLong(step).array());val offset=h.last().toInt() and 15
        return ((ByteBuffer.wrap(h,offset,4).int and 0x7fffffff)%1000000).toString().padStart(6,'0')
    }
    fun matchingStep(secret:String,code:String,last:Long=-1):Long? {
        if(!code.matches(Regex("[0-9]{6}")))return null
        val now=System.currentTimeMillis()/30000
        return (now-1..now+1).firstOrNull{it>last && MessageDigest.isEqual(totp(secret,it).toByteArray(),code.toByteArray())}
    }
}
