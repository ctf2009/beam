package dev.beam

import dev.beam.matching.*
import org.springframework.stereotype.Service
import org.springframework.dao.DuplicateKeyException
import java.util.UUID
import java.time.Instant

@Service
class Accounts(val store:Store,val secrets:Secrets) {
    private val dummyHash=secrets.passwords.encode(secrets.randomToken())
    fun validatePassword(p:String){if(p.length !in 15..128)reject(400,"PASSWORD_LENGTH_15_TO_128")}
    fun create(username:String,role:String,password:String,temporary:Boolean,actor:String):Account {
        val name=username.lowercase()
        if(!name.matches(Regex("[a-z0-9._-]{3,32}")))reject(400,"INVALID_USERNAME")
        validatePassword(password)
        val id=UUID.randomUUID().toString();val encoded=secrets.passwords.encode(password)
        val key=if(role=="USER")secrets.randomToken() else null
        try{store.atomic{
            store.jdbc.update("INSERT INTO accounts(id,username,role,password_hash,change_password,temp_expiry,key_hash,key_cipher) VALUES(?,?,?,?,?,?,?,?)",
                id,name,role,encoded,if(temporary)1 else 0,if(temporary)System.currentTimeMillis()+86400000 else null,
                key?.let(secrets::hash),key?.let{secrets.encrypt(it,"beam-key:"+id)})
            store.audit(actor,id,"ACCOUNT_CREATED");true
        }}catch(e:org.springframework.dao.DataAccessException){
            if(store.username(name)!=null || (role=="ADMIN" && store.jdbc.queryForObject("SELECT COUNT(*) FROM accounts WHERE role='ADMIN'",Int::class.java)!!>0))
                reject(409,"ACCOUNT_ALREADY_EXISTS")
            throw e
        }
        return store.account(id)!!
    }
    fun passwordLogin(username:String,password:String):Account {
        val a=store.username(username.lowercase())
        val valid=secrets.passwords.matches(password.take(129),a?.passwordHash?:dummyHash)
        if(a==null || !valid || password.length>128 || (a.tempExpiry!=null && a.tempExpiry<System.currentTimeMillis()))
            reject(401,"AUTHENTICATION_FAILED")
        return a
    }
    fun verifyTotp(a:Account,code:String){
        val secret=a.mfaSecret?:reject(403,"ENROL_MFA")
        val step=secrets.matchingStep(secrets.decrypt(secret,"mfa:"+a.id),code,a.lastTotp)?:reject(401,"MFA_CODE_INVALID")
        if(store.jdbc.update("UPDATE accounts SET last_totp=? WHERE id=? AND last_totp<? AND epoch=? AND mfa_secret=?",
            step,a.id,step,a.epoch,secret)!=1)reject(401,"MFA_CODE_INVALID")
    }
    fun resetMfa(target:Account,actor:String)=store.atomic{
        store.jdbc.update("UPDATE accounts SET mfa_secret=NULL,last_totp=-1,epoch=epoch+1 WHERE id=?",target.id)
        store.audit(actor,target.id,"MFA_RESET");true
    }
    fun temporaryPassword(target:Account,actor:String):Map<String,Any>{
        val temp=secrets.randomToken();val hash=secrets.passwords.encode(temp);val expiry=System.currentTimeMillis()+86400000
        store.atomic{
            store.jdbc.update("UPDATE accounts SET password_hash=?,change_password=1,temp_expiry=?,epoch=epoch+1 WHERE id=?",hash,expiry,target.id)
            store.audit(actor,target.id,"TEMPORARY_PASSWORD_ISSUED");true
        }
        return mapOf("temporaryPassword" to temp,"expiresAt" to Instant.ofEpochMilli(expiry).toString(),"passwordChangeRequired" to true)
    }
    fun changePassword(a:Account,password:String){
        validatePassword(password);val hash=secrets.passwords.encode(password)
        if(store.jdbc.update("UPDATE accounts SET password_hash=?,change_password=0,temp_expiry=NULL,epoch=epoch+1 WHERE id=? AND epoch=?",hash,a.id,a.epoch)!=1)
            reject(401,"SESSION_EXPIRED")
        store.audit(a.id,a.id,"PASSWORD_CHANGED")
    }
    fun rotate(a:Account){
        if(a.role!="USER")reject(403,"ACCESS_DENIED")
        val key=secrets.randomToken()
        store.atomic{
            store.jdbc.update("UPDATE accounts SET key_hash=?,key_cipher=? WHERE id=?",secrets.hash(key),secrets.encrypt(key,"beam-key:"+a.id),a.id)
            store.audit(a.id,a.id,"API_KEY_ROTATED");true
        }
    }
}
