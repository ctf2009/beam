package dev.beam

import org.springframework.stereotype.Component
import org.springframework.scheduling.annotation.Scheduled
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinModule

/** JSON key/value storage. Freshness is fixed at insertion; private values use authenticated encryption. */
@Component
class ContentCache(private val store: Store, private val secrets: Secrets) {
    private var clearGeneration=0L
    private class StaleCommit:RuntimeException()
    @Synchronized fun generation()=clearGeneration
    /** Serialise cache clearing and revision-checked multi-entry recovery commits. */
    @Synchronized fun commit(generation:Long,valid:()->Boolean,action:()->Unit):Boolean {
        if(generation!=clearGeneration)return false
        return try { store.atomic {
            if(!valid())false else { action();if(!valid())throw StaleCommit();true }
        } } catch(_:StaleCommit) { false }
    }
    @Synchronized fun clear(prefix:String,actor:String,label:String):Int = store.atomic {
        clearGeneration++
        val count=store.jdbc.update("DELETE FROM content_cache WHERE cache_key LIKE ?",prefix+"%")
        store.audit(actor,label+"-cache","CACHE_CLEARED")
        count
    }
    private val mapper = JsonMapper.builder().addModule(KotlinModule.Builder().build()).build()
    init {
        store.jdbc.execute("""CREATE TABLE IF NOT EXISTS content_cache(
            cache_key TEXT PRIMARY KEY, payload TEXT NOT NULL, expires_at INTEGER NOT NULL,
            private_value INTEGER NOT NULL, version TEXT NOT NULL)""")
        store.jdbc.execute("CREATE INDEX IF NOT EXISTS content_cache_expiry ON content_cache(expires_at)")
    }
    fun <T: Any> get(key: String, type: Class<T>, version: String = "1", privateValue: Boolean = false,
        now: Long = System.currentTimeMillis()): T? {
        val row = store.jdbc.queryForList("SELECT * FROM content_cache WHERE cache_key=? AND expires_at>? AND version=? AND private_value=?",
            key, now, version, if(privateValue) 1 else 0).firstOrNull() ?: return null
        return runCatching {
            val payload = row["payload"].toString()
            mapper.readValue(if(privateValue) secrets.decrypt(payload, "cache:$key") else payload, type)
        }.getOrNull() // An unreadable entry is a miss, never a reason to expose encrypted material.
    }
    @Synchronized fun put(key: String, value: Any, ttlSeconds: Long, version: String = "1", privateValue: Boolean = false,
        now: Long = System.currentTimeMillis()):Boolean {
        require(ttlSeconds in 1..31536000)
        val json = mapper.writeValueAsString(value)
        if(json.toByteArray().size > 4*1024*1024) return false
        val payload = if(privateValue) secrets.encrypt(json,"cache:$key") else json
        store.jdbc.update("""INSERT INTO content_cache VALUES(?,?,?,?,?) ON CONFLICT(cache_key)
            DO UPDATE SET payload=excluded.payload,expires_at=excluded.expires_at,
            private_value=excluded.private_value,version=excluded.version""",
            key,payload,now+ttlSeconds*1000,if(privateValue) 1 else 0,version)
        return true
    }
    /** Preserve a fresh value populated by a concurrent request or another episode's pack. */
    @Synchronized fun <T:Any> putIfAbsent(key:String,value:T,type:Class<T>,ttlSeconds:Long,version:String,privateValue:Boolean=false):Boolean {
        return get(key,type,version,privateValue)==null && put(key,value,ttlSeconds,version,privateValue)
    }
    @Synchronized fun remove(key:String) { store.jdbc.update("DELETE FROM content_cache WHERE cache_key=?",key) }
    @Scheduled(fixedDelay = 300000)
    fun cleanup() { cleanupAt(System.currentTimeMillis()) }
    internal fun cleanupAt(now: Long) = store.jdbc.update("DELETE FROM content_cache WHERE cache_key IN (SELECT cache_key FROM content_cache WHERE expires_at<=? ORDER BY expires_at LIMIT 500)",now)
}
