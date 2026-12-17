package dev.beam

import dev.beam.matching.*

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionTemplate
import java.util.UUID

@Component
@org.springframework.context.annotation.DependsOn("secrets")
class Store(val jdbc:JdbcTemplate, private val tx:TransactionTemplate) {
    init {
        jdbc.execute("PRAGMA journal_mode=WAL")
        jdbc.execute("PRAGMA busy_timeout=5000")
        jdbc.execute("""CREATE TABLE IF NOT EXISTS accounts(
          id TEXT PRIMARY KEY, username TEXT NOT NULL UNIQUE, role TEXT NOT NULL CHECK(role IN ('ADMIN','USER')),
          password_hash TEXT NOT NULL, change_password INTEGER NOT NULL DEFAULT 0, temp_expiry INTEGER,
          mfa_secret TEXT, last_totp INTEGER NOT NULL DEFAULT -1, epoch INTEGER NOT NULL DEFAULT 0,
          key_hash TEXT UNIQUE, key_cipher TEXT,
          CHECK(role != 'ADMIN' OR (key_hash IS NULL AND key_cipher IS NULL)))""")
        jdbc.execute("CREATE UNIQUE INDEX IF NOT EXISTS sole_admin ON accounts(role) WHERE role='ADMIN'")
        jdbc.execute("""CREATE TABLE IF NOT EXISTS configurations(
          id TEXT PRIMARY KEY, owner TEXT NOT NULL REFERENCES accounts(id), name TEXT NOT NULL,
          provider TEXT NOT NULL, secret TEXT NOT NULL,
          revision INTEGER NOT NULL DEFAULT 1, max_size INTEGER, excluded TEXT NOT NULL,
          connection_status TEXT NOT NULL DEFAULT 'UNTESTED', checked_at INTEGER)""")
        val configColumns=jdbc.queryForList("PRAGMA table_info(configurations)").map { it["name"] }
        if("excluded_resolutions" !in configColumns)jdbc.execute("ALTER TABLE configurations ADD COLUMN excluded_resolutions TEXT NOT NULL DEFAULT ''")
        if("per_quality" !in configColumns)jdbc.execute("ALTER TABLE configurations ADD COLUMN per_quality INTEGER NOT NULL DEFAULT 3")
        migrateProviderConstraint()
        if("fast_results" !in configColumns)jdbc.execute("ALTER TABLE configurations ADD COLUMN fast_results INTEGER NOT NULL DEFAULT 0")
        if("target_streams" !in configColumns)jdbc.execute("ALTER TABLE configurations ADD COLUMN target_streams INTEGER NOT NULL DEFAULT 3")
        jdbc.execute("CREATE TABLE IF NOT EXISTS audit(id TEXT PRIMARY KEY,actor TEXT NOT NULL,target TEXT NOT NULL,action TEXT NOT NULL,at INTEGER NOT NULL)")
    }
    /** Registered providers are validated by the application, not a fixed SQL enum. No content/key changes. */
    private fun migrateProviderConstraint() {
        val schema=jdbc.queryForObject("SELECT sql FROM sqlite_master WHERE type='table' AND name='configurations'",String::class.java)?:return
        if(!schema.contains("CHECK(provider='premiumize')"))return
        atomic {
            jdbc.execute("""CREATE TABLE configurations_next(
                id TEXT PRIMARY KEY,owner TEXT NOT NULL REFERENCES accounts(id),name TEXT NOT NULL,
                provider TEXT NOT NULL,secret TEXT NOT NULL,revision INTEGER NOT NULL DEFAULT 1,
                max_size INTEGER,excluded TEXT NOT NULL,connection_status TEXT NOT NULL DEFAULT 'UNTESTED',
                checked_at INTEGER,excluded_resolutions TEXT NOT NULL DEFAULT '',per_quality INTEGER NOT NULL DEFAULT 3)""")
            jdbc.execute("""INSERT INTO configurations_next(id,owner,name,provider,secret,revision,max_size,excluded,
                connection_status,checked_at,excluded_resolutions,per_quality)
                SELECT id,owner,name,provider,secret,revision,max_size,excluded,connection_status,checked_at,
                excluded_resolutions,per_quality FROM configurations""")
            jdbc.execute("DROP TABLE configurations")
            jdbc.execute("ALTER TABLE configurations_next RENAME TO configurations")
            true
        }
    }
    fun account(id:String):Account? = jdbc.query("SELECT * FROM accounts WHERE id=?", { r,_ -> Account(
        r.getString("id"),r.getString("username"),r.getString("role"),r.getString("password_hash"),
        r.getInt("change_password")!=0,r.getObject("temp_expiry")?.let{r.getLong("temp_expiry")},
        r.getString("mfa_secret"),r.getLong("last_totp"),r.getLong("epoch"),r.getString("key_hash"),r.getString("key_cipher"))
    },id).firstOrNull()
    fun username(name:String):Account?=jdbc.queryForList("SELECT id FROM accounts WHERE username=?",name)
        .firstOrNull()?.get("id")?.toString()?.let(::account)
    fun <T:Any> atomic(block:()->T):T = tx.execute { block() }!!
    fun audit(actor:String,target:String,action:String) {
        jdbc.update("INSERT INTO audit VALUES(?,?,?,?,?)",UUID.randomUUID().toString(),actor,target,action,System.currentTimeMillis())
    }
}
data class Account(val id:String,val username:String,val role:String,val passwordHash:String,val changePassword:Boolean,
 val tempExpiry:Long?,val mfaSecret:String?,val lastTotp:Long,val epoch:Long,val keyHash:String?,val keyCipher:String?)
class ApiError(val status:Int,val code:String):RuntimeException(code)
fun reject(status:Int,code:String):Nothing=throw ApiError(status,code)
