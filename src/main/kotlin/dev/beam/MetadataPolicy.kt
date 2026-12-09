package dev.beam

import dev.beam.matching.*

import jakarta.servlet.http.HttpServletRequest
import org.springframework.web.bind.annotation.*

data class MetadataPolicy(val maxSizeMb: Int = 100, val maxEntries: Int = 50000,
    val ttlSeconds: Long = 86400, val retrySeconds: Long = 300, val movieTtlSeconds: Long = 604800) {
    fun maxBytes(): Long = maxSizeMb * 1000000L
    fun validate() {
        if (maxSizeMb !in 1..10000 || maxEntries !in 1..1000000 ||
            ttlSeconds !in 1..31536000 || movieTtlSeconds !in 1..31536000 || retrySeconds !in 1..86400)
            reject(400,"INVALID_CACHE_POLICY")
    }
}

data class MetadataUsage(val titles: Long, val episodes: Long, val entries: Long,
    val payloadBytes: Long, val retryRecords: Long, val databaseBytes: Long, val reusableDatabaseBytes: Long)
data class MetadataCacheStatus(val policy: MetadataPolicy, val usage: MetadataUsage)

@RestController
@RequestMapping("/api/admin/metadata-cache")
class MetadataCacheController(private val auth: AuthController, private val cache: MetadataCache) {
    @GetMapping fun status(req: HttpServletRequest): MetadataCacheStatus {
        auth.account(req,"ADMIN")
        return cache.status()
    }
    @PutMapping fun configure(@RequestBody policy: MetadataPolicy, req: HttpServletRequest): MetadataCacheStatus {
        val admin=auth.account(req,"ADMIN",true)
        return cache.configure(policy,admin.id)
    }
}
