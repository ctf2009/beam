package dev.beam

import jakarta.servlet.http.HttpServletRequest
import org.springframework.stereotype.Service
import org.springframework.web.bind.annotation.*

data class MfaRequirements(val requireAdminMfa:Boolean=false,val requireUserMfa:Boolean=false)
data class MfaPolicyState(val requireAdminMfa:Boolean,val requireUserMfa:Boolean,val revision:Long)

@Service
class MfaPolicy(private val store:Store) {
    init {
        store.jdbc.execute("""CREATE TABLE IF NOT EXISTS mfa_policy(
            id INTEGER PRIMARY KEY CHECK(id=1), require_admin INTEGER NOT NULL DEFAULT 0,
            require_user INTEGER NOT NULL DEFAULT 0, revision INTEGER NOT NULL DEFAULT 1)""")
        store.jdbc.update("INSERT OR IGNORE INTO mfa_policy(id) VALUES(1)")
        store.jdbc.execute("CREATE TABLE IF NOT EXISTS mfa_reminder_dismissals(account_id TEXT PRIMARY KEY, revision INTEGER NOT NULL)")
    }

    fun current():MfaPolicyState = store.jdbc.queryForObject("SELECT * FROM mfa_policy WHERE id=1") { r,_ ->
        MfaPolicyState(r.getInt("require_admin")!=0,r.getInt("require_user")!=0,r.getLong("revision"))
    }

    fun required(account:Account):Boolean = current().let { if(account.role=="ADMIN")it.requireAdminMfa else it.requireUserMfa }
    fun permitsSession(account:Account,state:LoginState):Boolean = !required(account) || (account.mfaSecret!=null && state.verifiedMfa)

    fun update(requirements:MfaRequirements,actor:String):MfaPolicyState = store.atomic {
        val before=current()
        if(before.requireAdminMfa!=requirements.requireAdminMfa || before.requireUserMfa!=requirements.requireUserMfa) {
            store.jdbc.update("UPDATE mfa_policy SET require_admin=?,require_user=?,revision=revision+1 WHERE id=1",
                requirements.requireAdminMfa,requirements.requireUserMfa)
            if(before.requireAdminMfa!=requirements.requireAdminMfa)store.jdbc.update("UPDATE accounts SET epoch=epoch+1 WHERE role='ADMIN'")
            if(before.requireUserMfa!=requirements.requireUserMfa)store.jdbc.update("UPDATE accounts SET epoch=epoch+1 WHERE role='USER'")
            store.audit(actor,"mfa-policy","MFA_POLICY_CHANGED")
        }
        current()
    }

    fun view(admin:Account):Map<String,Any> {
        val policy=current()
        val dismissed=store.jdbc.queryForList("SELECT revision FROM mfa_reminder_dismissals WHERE account_id=?",admin.id)
            .firstOrNull()?.get("revision") as? Number
        return mapOf("requireAdminMfa" to policy.requireAdminMfa,"requireUserMfa" to policy.requireUserMfa,
            "revision" to policy.revision,"showReminder" to ((!policy.requireAdminMfa || !policy.requireUserMfa) && dismissed?.toLong()!=policy.revision))
    }

    fun dismiss(admin:Account) {
        store.jdbc.update("INSERT INTO mfa_reminder_dismissals(account_id,revision) VALUES(?,?) ON CONFLICT(account_id) DO UPDATE SET revision=excluded.revision",
            admin.id,current().revision)
    }
}

@RestController
class MfaPolicyController(private val auth:AuthController,private val policy:MfaPolicy) {
    @GetMapping("/api/admin/security/mfa")
    fun get(req:HttpServletRequest)=policy.view(auth.account(req,"ADMIN"))

    @PutMapping("/api/admin/security/mfa")
    fun update(@RequestBody requirements:MfaRequirements,req:HttpServletRequest):MfaPolicyState {
        val admin=auth.account(req,"ADMIN",recent=true)
        return policy.update(requirements,admin.id)
    }

    @PostMapping("/api/admin/security/mfa/dismiss-reminder")
    @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    fun dismiss(req:HttpServletRequest)=policy.dismiss(auth.account(req,"ADMIN"))
}
