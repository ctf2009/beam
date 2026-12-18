package dev.beam

import dev.beam.matching.*

import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.beans.factory.annotation.Value
import java.time.Clock
import java.sql.ResultSet
import tools.jackson.databind.json.JsonMapper

@Component
class MetadataCache(private val store: Store,
    @Value("\${beam.metadata.ttl-seconds:86400}") defaultTtl: Long = 86400,
    @Value("\${beam.metadata.retry-seconds:300}") defaultRetry: Long = 300) {
    private val mapper = JsonMapper.builder().build()
    init {
        store.jdbc.execute("""CREATE TABLE IF NOT EXISTS metadata_titles(
            imdb_id TEXT NOT NULL, media_type TEXT NOT NULL CHECK(media_type IN ('movie','series')),
            title TEXT NOT NULL, start_year INTEGER, end_year INTEGER, source TEXT NOT NULL, source_id TEXT NOT NULL,
            fetched_at INTEGER NOT NULL, expires_at INTEGER NOT NULL, PRIMARY KEY(imdb_id,media_type))""")
        store.jdbc.execute("""CREATE TABLE IF NOT EXISTS metadata_episodes(
            video_id TEXT PRIMARY KEY, series_imdb_id TEXT NOT NULL,
            media_type TEXT NOT NULL DEFAULT 'series' CHECK(media_type='series'),
            season INTEGER NOT NULL CHECK(season>=0), episode INTEGER NOT NULL CHECK(episode>=0),
            title TEXT, released_at TEXT, UNIQUE(series_imdb_id,season,episode),
            CHECK(video_id=series_imdb_id || ':' || season || ':' || episode),
            FOREIGN KEY(series_imdb_id,media_type) REFERENCES metadata_titles(imdb_id,media_type) ON DELETE CASCADE)""")
        if(store.jdbc.queryForList("PRAGMA table_info(metadata_episodes)").none { it["name"]=="tvdb_id" }) {
            store.jdbc.execute("ALTER TABLE metadata_episodes ADD COLUMN tvdb_id INTEGER")
            // Refresh old series snapshots lazily so stable episode IDs can be retained.
            store.jdbc.update("UPDATE metadata_titles SET expires_at=0 WHERE media_type='series'")
        }
        store.jdbc.execute("""CREATE TABLE IF NOT EXISTS metadata_attempts(
            imdb_id TEXT NOT NULL, media_type TEXT NOT NULL, source TEXT NOT NULL,
            retry_at INTEGER NOT NULL, outcome TEXT NOT NULL, PRIMARY KEY(imdb_id,media_type,source))""")
        store.jdbc.execute("""CREATE TABLE IF NOT EXISTS metadata_policy(
            id INTEGER PRIMARY KEY CHECK(id=1), max_size_mb INTEGER NOT NULL, max_entries INTEGER NOT NULL,
            ttl_seconds INTEGER NOT NULL, retry_seconds INTEGER NOT NULL)""")
        MetadataPolicy(ttlSeconds=defaultTtl,retrySeconds=defaultRetry).validate()
        store.jdbc.update("INSERT OR IGNORE INTO metadata_policy(id,max_size_mb,max_entries,ttl_seconds,retry_seconds) VALUES(1,100,50000,?,?)",defaultTtl,defaultRetry)
        if(store.jdbc.queryForList("PRAGMA table_info(metadata_policy)").none { it["name"]=="movie_ttl_seconds" }) {
            store.jdbc.execute("ALTER TABLE metadata_policy ADD COLUMN movie_ttl_seconds INTEGER NOT NULL DEFAULT 604800")
            store.jdbc.update("UPDATE metadata_titles SET expires_at=fetched_at+604800000 WHERE media_type='movie'")
        }
        val columns=store.jdbc.queryForList("PRAGMA table_info(metadata_titles)").map { it["name"] }
        if ("last_accessed_at" !in columns) {
            store.atomic {
                store.jdbc.execute("ALTER TABLE metadata_titles ADD COLUMN last_accessed_at INTEGER NOT NULL DEFAULT 0")
                store.jdbc.execute("ALTER TABLE metadata_titles ADD COLUMN payload_bytes INTEGER NOT NULL DEFAULT 0")
                store.jdbc.execute("ALTER TABLE metadata_titles ADD COLUMN episode_count INTEGER NOT NULL DEFAULT 0")
                val keys=store.jdbc.queryForList("SELECT imdb_id,media_type FROM metadata_titles")
                keys.forEach { row ->
                    val key=MetadataKey(row["imdb_id"].toString(),row["media_type"].toString())
                    val title=title(key)!!
                    val episodes=store.jdbc.query("SELECT * FROM metadata_episodes WHERE series_imdb_id=?", { r,_ -> readEpisode(r) },key.imdbId)
                    store.jdbc.update("UPDATE metadata_titles SET last_accessed_at=fetched_at,payload_bytes=?,episode_count=? WHERE imdb_id=? AND media_type=?",
                        payloadSize(MetadataSnapshot(title.title,episodes)),episodes.size,key.imdbId,key.type)
                }
                true
            }
        }
        store.jdbc.execute("CREATE INDEX IF NOT EXISTS metadata_lru ON metadata_titles(last_accessed_at,imdb_id,media_type)")
        maintain(System.currentTimeMillis())
    }
    @Synchronized fun clear(actor: String): Int = store.atomic {
        writerLock()
        val episodes = store.jdbc.update("DELETE FROM metadata_episodes")
        val titles = store.jdbc.update("DELETE FROM metadata_titles")
        val attempts = store.jdbc.update("DELETE FROM metadata_attempts")
        store.audit(actor,"metadata-cache","CACHE_CLEARED")
        episodes + titles + attempts
    }
    @Synchronized fun policy(): MetadataPolicy = store.jdbc.queryForObject("SELECT * FROM metadata_policy WHERE id=1", { r,_ ->
        MetadataPolicy(r.getInt("max_size_mb"),r.getInt("max_entries"),r.getLong("ttl_seconds"),r.getLong("retry_seconds"),r.getLong("movie_ttl_seconds")) })!!

    @Synchronized fun title(key: MetadataKey): CachedTitle? = store.jdbc.query(
        "SELECT * FROM metadata_titles WHERE imdb_id=? AND media_type=?", { r, _ ->
            CachedTitle(TitleMetadata(r.getString("imdb_id"), r.getString("media_type"), r.getString("title"),
                nullableInt(r,"start_year"), nullableInt(r,"end_year"), r.getString("source"), r.getString("source_id")),
                r.getLong("fetched_at"), r.getLong("expires_at"))
        }, key.imdbId, key.type).firstOrNull()
    @Synchronized fun episode(videoId: String): EpisodeMetadata? = store.jdbc.query(
        "SELECT * FROM metadata_episodes WHERE video_id=?", { r, _ ->
            readEpisode(r)
        }, videoId).firstOrNull()
    @Synchronized fun seasonEpisodes(title:TitleMetadata, season:Int, now:Long):List<EpisodeMetadata> {
        val parent=title(MetadataKey(title.imdbId,"series"))?:return emptyList()
        if(parent.title!=title || parent.expiresAt<=now)return emptyList()
        return store.jdbc.query("SELECT * FROM metadata_episodes WHERE series_imdb_id=? AND season=? AND episode>0 ORDER BY episode LIMIT 200",
            { r,_ -> readEpisode(r) },title.imdbId,season)
    }
    private fun readEpisode(r: ResultSet) = EpisodeMetadata(r.getString("video_id"),r.getString("series_imdb_id"),r.getInt("season"),r.getInt("episode"),r.getString("title"),r.getString("released_at"), (r.getObject("tvdb_id") as? Number)?.toLong())

    /** Parent and episode are read consistently with eviction; no network work holds this monitor. */
    @Synchronized fun lookup(request: VideoRequest, source: String, now: Long): Pair<CachedTitle?,EpisodeMetadata?> {
        val title=title(request.key)
        val episode=if(request.key.type=="series") episode(request.videoId) else null
        if(title!=null && title.title.source==source && title.expiresAt>now && (request.key.type=="movie" || episode!=null))
            store.jdbc.update("UPDATE metadata_titles SET last_accessed_at=MAX(last_accessed_at,?) WHERE imdb_id=? AND media_type=?",now,request.key.imdbId,request.key.type)
        return title to episode
    }
    @Synchronized fun retry(key: MetadataKey, source: String, now: Long): String? = store.jdbc.queryForList(
        "SELECT outcome FROM metadata_attempts WHERE imdb_id=? AND media_type=? AND source=? AND retry_at>?",
        key.imdbId,key.type,source,now).firstOrNull()?.get("outcome")?.toString()
    @Synchronized fun recordAttempt(key: MetadataKey, source: String, retryAt: Long, outcome: String, now: Long = System.currentTimeMillis()) = store.atomic {
        writerLock()
        writeAttempt(key,source,retryAt,outcome)
        pruneAttempts(now)
        true
    }
    private fun writeAttempt(key: MetadataKey, source: String, retryAt: Long, outcome: String) {
        store.jdbc.update("""INSERT INTO metadata_attempts VALUES(?,?,?,?,?) ON CONFLICT(imdb_id,media_type,source)
            DO UPDATE SET retry_at=excluded.retry_at,outcome=excluded.outcome""",key.imdbId,key.type,source,retryAt,outcome)
    }
    @Synchronized fun save(snapshot: MetadataSnapshot, now: Long, ttl: Long? = null, cooldown: Long? = null): Boolean = store.atomic {
        writerLock()
        val policy=policy()
        val bytes=payloadSize(snapshot)
        if (snapshot.episodes.size.toLong()+1>policy.maxEntries || bytes>policy.maxBytes()) {
            // Do not evict unrelated data for a snapshot that cannot fit by itself.
            removeTitle(MetadataKey(snapshot.title.imdbId,snapshot.title.type))
            pruneAttempts(now)
            return@atomic false
        }
        val t = snapshot.title
        store.jdbc.update("""INSERT INTO metadata_titles(imdb_id,media_type,title,start_year,end_year,source,source_id,fetched_at,expires_at,last_accessed_at,payload_bytes,episode_count)
            VALUES(?,?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT(imdb_id,media_type)
            DO UPDATE SET title=excluded.title,start_year=excluded.start_year,end_year=excluded.end_year,
            source=excluded.source,source_id=excluded.source_id,fetched_at=excluded.fetched_at,expires_at=excluded.expires_at,
            last_accessed_at=excluded.last_accessed_at,payload_bytes=excluded.payload_bytes,episode_count=excluded.episode_count""",
            t.imdbId,t.type,t.title,t.startYear,t.endYear,t.source,t.sourceId,now,now+(ttl?:(if(t.type=="movie") policy.movieTtlSeconds else policy.ttlSeconds)*1000),now,bytes,snapshot.episodes.size)
        // Only called for a fully validated response; failed parsing never reaches this transaction.
        if (t.type == "series") {
            store.jdbc.update("DELETE FROM metadata_episodes WHERE series_imdb_id=?",t.imdbId)
            snapshot.episodes.forEach { e ->
                store.jdbc.update("""INSERT INTO metadata_episodes(video_id,series_imdb_id,season,episode,title,released_at,tvdb_id)
                    VALUES(?,?,?,?,?,?,?)""",e.videoId,e.seriesImdbId,e.season,e.episode,e.title,e.releasedAt,e.tvdbId)
            }
        }
        writeAttempt(MetadataKey(t.imdbId,t.type),t.source,now+(cooldown?:policy.retrySeconds*1000),"SUCCESS")
        enforceLimits(policy,MetadataKey(t.imdbId,t.type))
        pruneAttempts(now)
        true
    }
    internal fun payloadSize(snapshot: MetadataSnapshot): Long = mapper.writeValueAsBytes(snapshot.title).size.toLong()+
        snapshot.episodes.sumOf { mapper.writeValueAsBytes(it).size.toLong() }

    @Synchronized fun configure(policy: MetadataPolicy, actor: String, now: Long = System.currentTimeMillis()): MetadataCacheStatus {
        policy.validate()
        store.atomic {
            store.jdbc.update("UPDATE metadata_policy SET max_size_mb=?,max_entries=?,ttl_seconds=?,retry_seconds=?,movie_ttl_seconds=? WHERE id=1",
                policy.maxSizeMb,policy.maxEntries,policy.ttlSeconds,policy.retrySeconds,policy.movieTtlSeconds)
            // A new TTL applies to all existing snapshots based on their actual fetch time.
            store.jdbc.update("UPDATE metadata_titles SET expires_at=fetched_at+CASE WHEN media_type='movie' THEN ? ELSE ? END",policy.movieTtlSeconds*1000,policy.ttlSeconds*1000)
            enforceLimits(policy)
            pruneAttempts(now)
            store.audit(actor,"metadata-cache","CACHE_POLICY_UPDATED")
            true
        }
        return status()
    }
    @Synchronized fun maintain(now: Long) = store.atomic {
        writerLock(); enforceLimits(policy()); pruneAttempts(now); true
    }
    private fun writerLock() { store.jdbc.update("UPDATE metadata_policy SET id=id WHERE id=1") }
    private fun removeTitle(key: MetadataKey) {
        store.jdbc.update("DELETE FROM metadata_titles WHERE imdb_id=? AND media_type=?",key.imdbId,key.type)
        store.jdbc.update("DELETE FROM metadata_attempts WHERE imdb_id=? AND media_type=?",key.imdbId,key.type)
    }
    private fun enforceLimits(policy: MetadataPolicy, keep: MetadataKey? = null) {
        val rows=store.jdbc.queryForList("SELECT imdb_id,media_type,payload_bytes,episode_count FROM metadata_titles ORDER BY last_accessed_at,imdb_id,media_type")
        var bytes=rows.sumOf { (it["payload_bytes"] as Number).toLong() }
        var entries=rows.sumOf { (it["episode_count"] as Number).toLong()+1 }
        for(row in rows) {
            if(bytes<=policy.maxBytes() && entries<=policy.maxEntries) break
            val key=MetadataKey(row["imdb_id"].toString(),row["media_type"].toString())
            if(key==keep) continue
            removeTitle(key)
            bytes-=(row["payload_bytes"] as Number).toLong()
            entries-=(row["episode_count"] as Number).toLong()+1
        }
    }
    private fun pruneAttempts(now: Long) {
        store.jdbc.update("DELETE FROM metadata_attempts WHERE retry_at<=?",now)
        // Retry bookkeeping is not title metadata and has its own fixed safety ceiling.
        store.jdbc.update("""DELETE FROM metadata_attempts WHERE rowid IN (
            SELECT rowid FROM metadata_attempts ORDER BY retry_at DESC,rowid DESC LIMIT -1 OFFSET 2000)""")
    }
    @Synchronized fun status(): MetadataCacheStatus {
        val counts=store.jdbc.queryForMap("""SELECT count(*) AS titles,COALESCE(sum(episode_count),0) AS episodes,
            COALESCE(sum(payload_bytes),0) AS bytes FROM metadata_titles""")
        val titles=(counts["titles"] as Number).toLong();val episodes=(counts["episodes"] as Number).toLong()
        val pageSize=store.jdbc.queryForObject("PRAGMA page_size",Long::class.java)!!
        return MetadataCacheStatus(policy(),MetadataUsage(titles,episodes,titles+episodes,(counts["bytes"] as Number).toLong(),
            store.jdbc.queryForObject("SELECT count(*) FROM metadata_attempts",Long::class.java)!!,
            pageSize*store.jdbc.queryForObject("PRAGMA page_count",Long::class.java)!!,
            pageSize*store.jdbc.queryForObject("PRAGMA freelist_count",Long::class.java)!!))
    }
    private fun nullableInt(r: ResultSet, column: String): Int? = r.getObject(column)?.let { r.getInt(column) }
}

@Service
class MetadataResolver(private val cache: MetadataCache, adapters: List<MetadataAdapter>,
    @Value("\${beam.metadata.source:CINEMETA}") source: String) {
    private val adapter = adapters.single { it.source == source }
    internal var clock: Clock = Clock.systemUTC()
    // Fixed stripes bound lock memory. Different episodes of the same parent use the same lock.
    private val locks = Array(64) { Any() }
    fun resolve(request: VideoRequest): MetadataResolution = synchronized(locks[(request.key.hashCode() and Int.MAX_VALUE) % locks.size]) {
        val now = clock.millis()
        val (parent,episode) = cache.lookup(request,adapter.source,now)
        val fresh = parent != null && parent.expiresAt > now && parent.title.source == adapter.source
        if (fresh && (request.key.type == "movie" || episode != null))
            return@synchronized MetadataResolution(ResolutionStatus.FOUND, parent!!.title, episode, true,
                episode?.let { cache.seasonEpisodes(parent.title,it.season,now) }?:emptyList())
        val retry = cache.retry(request.key,adapter.source,now)
        if (retry != null && (fresh || retry != "SUCCESS")) {
            val status = if (retry == "SUCCESS") ResolutionStatus.EPISODE_NOT_FOUND else ResolutionStatus.valueOf(retry)
            return@synchronized MetadataResolution(status, if(fresh) parent!!.title else null)
        }
        when (val result = adapter.fetch(request.key)) {
            is MetadataFetch.Failed -> {
                cache.recordAttempt(request.key,adapter.source,clock.millis()+cache.policy().retrySeconds*1000,result.reason.name,clock.millis())
                MetadataResolution(ResolutionStatus.valueOf(result.reason.name))
            }
            is MetadataFetch.Found -> {
                cache.save(result.snapshot,clock.millis())
                // Serve the fetched value even when the entire series cannot fit the cache,
                // or another concurrent request evicts it before this response is built.
                val selected = if(request.key.type == "series") result.snapshot.episodes.firstOrNull { it.videoId==request.videoId } else null
                MetadataResolution(if(request.key.type == "series" && selected == null) ResolutionStatus.EPISODE_NOT_FOUND
                    else ResolutionStatus.FOUND, result.snapshot.title, selected,seasonEpisodes=
                    result.snapshot.episodes.filter { selected!=null && it.season==selected.season && it.episode>0 }.take(200))
            }
        }
    }
}
