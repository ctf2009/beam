package dev.beam

import jakarta.servlet.http.HttpServletRequest
import org.springframework.web.bind.annotation.*

enum class ManagedCache(val slug:String,val label:String,val prefix:String?) {
    METADATA("metadata","Metadata Cache",null),
    INDEXER("indexer","Indexer Cache","beam:indexer:"),
    TORRENT("torrent","Torrent Cache (all providers)","beam:torrent:"),
    USER_TORRENT("user-torrent","User Torrent Cache (all providers)","beam:user-torrent:"),
    TORBOX_TORRENT("torbox-torrent","TorBox Torrent Cache","beam:torrent:torbox:"),
    TORBOX_USER_TORRENT("torbox-user-torrent","TorBox User Torrent Cache","beam:user-torrent:torbox:"),
    TORBOX_ACCOUNT("torbox-account-torrent","TorBox Account Torrent Cache","beam:torbox-account-torrent:")
}
data class CacheInventory(val id:String,val name:String,val storedRows:Long,val expiredRows:Long?=null,val payloadBytes:Long?=null)
data class CacheClearResult(val cache:String,val deletedRows:Int)
data class CacheAdministrationStatus(val caches:List<CacheInventory>,val premiumizeLinkTtlSeconds:Long,val providerLinkTtlSeconds:Map<String,Long>)

@RestController
@RequestMapping("/api/admin/caches")
class CacheAdministration(private val auth:AuthController,private val store:Store,
    private val metadata:MetadataCache,private val content:ContentCache,private val premiumize:PremiumizeCachePolicy,private val torbox:TorBoxCachePolicy) {
    @GetMapping fun status(req:HttpServletRequest):CacheAdministrationStatus {
        auth.account(req,"ADMIN")
        val usage=metadata.status().usage
        return CacheAdministrationStatus(ManagedCache.entries.map { cache ->
            if(cache.prefix==null) CacheInventory(cache.slug,cache.label,usage.entries+usage.retryRecords,payloadBytes=usage.payloadBytes)
            else {
                val row=store.jdbc.queryForMap("SELECT count(*) AS entries,coalesce(sum(expires_at<=?),0) AS expired,coalesce(sum(length(CAST(payload AS BLOB))),0) AS bytes FROM content_cache WHERE cache_key LIKE ?",System.currentTimeMillis(),cache.prefix+"%")
                CacheInventory(cache.slug,cache.label,(row["entries"] as Number).toLong(),(row["expired"] as Number).toLong(),(row["bytes"] as Number).toLong())
            }
        },premiumize.linkCacheTtlSeconds,mapOf("premiumize" to premiumize.linkCacheTtlSeconds,"torbox" to torbox.linkCacheTtlSeconds))
    }
    @PostMapping("/{name}/clear") fun clear(@PathVariable name:String,req:HttpServletRequest):CacheClearResult {
        val admin=auth.account(req,"ADMIN",true)
        val cache=ManagedCache.entries.find { it.slug==name } ?: reject(404,"UNKNOWN_CACHE")
        val deleted=if(cache.prefix==null) metadata.clear(admin.id) else store.atomic {
            val count=store.jdbc.update("DELETE FROM content_cache WHERE cache_key LIKE ?",cache.prefix+"%")
            store.audit(admin.id,cache.slug+"-cache","CACHE_CLEARED")
            count
        }
        return CacheClearResult(cache.slug,deleted)
    }
}
