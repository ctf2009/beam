package dev.beam

import jakarta.servlet.http.HttpServletRequest
import org.springframework.web.bind.annotation.*

enum class ManagedCache(val slug:String,val label:String,val prefix:String?) {
    METADATA("metadata","Metadata Cache",null),
    INDEXER("indexer","Indexer Cache","beam:indexer:"),
    TORRENT("torrent","Torrent Cache","beam:torrent:"),
    USER_TORRENT("user-torrent","User Torrent Cache","beam:user-torrent:")
}
data class CacheInventory(val id:String,val name:String,val storedRows:Long)
data class CacheClearResult(val cache:String,val deletedRows:Int)
data class CacheAdministrationStatus(val caches:List<CacheInventory>,val premiumizeLinkTtlSeconds:Long)

@RestController
@RequestMapping("/api/admin/caches")
class CacheAdministration(private val auth:AuthController,private val store:Store,
    private val metadata:MetadataCache,private val content:ContentCache,private val premiumize:PremiumizeCachePolicy) {
    @GetMapping fun status(req:HttpServletRequest):CacheAdministrationStatus {
        auth.account(req,"ADMIN")
        val usage=metadata.status().usage
        return CacheAdministrationStatus(ManagedCache.entries.map { cache ->
            CacheInventory(cache.slug,cache.label,if(cache.prefix==null) usage.entries+usage.retryRecords
                else store.jdbc.queryForObject("SELECT COUNT(*) FROM content_cache WHERE cache_key LIKE ?",Long::class.java,cache.prefix+"%")!!)
        },premiumize.linkCacheTtlSeconds)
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
