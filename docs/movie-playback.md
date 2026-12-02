# Movie playback

The movie endpoint is `GET /addon/{beamKey}/{configurationId}/stream/movie/{imdbId}.json`.
Authentication and configuration ownership are checked before every cache lookup. Single episodes now
share the provider-backed playback pipeline (deployed locally); season packs remain excluded. `BEAM_MOVIES_ENABLED=false` disables
movie playback for diagnostics; `BEAM_SERIES_ENABLED=false` does the same for series.

1. Read the configuration's encrypted `User Torrent Cache` entry. A fresh, current entry returns streams.
2. Read shared `Torrent Cache` by movie/IMDb ID. A hit supplies title and validated torrent candidates.
3. Otherwise resolve Cinemeta metadata and read `Indexer Cache` by exact normalized search. On a miss,
   search Prowlarr and save generic candidates before applying any user's preferences.
4. Require matching release title/year and a normalized 40-character v1 infohash. Check all eligible hashes
   with Premiumize `cache/check`. Only explicit Boolean `true` results advance to `transfer/directdl`.
5. Resolve at most 20 cached hashes, with four provider requests in flight globally and a 30-second
   resolution deadline. There is no `transfer/create`, uncached fallback, torrent fetch or video proxy.
6. Select exactly one matching movie file per torrent. Save validated content without links in shared cache.
7. Apply file size, excluded source groups and resolutions, deduplication, ranking and per-resolution cap.
   Return Stremio stream JSON and save its private payload encrypted using the existing master key.

`MovieValidator` is the adapter seam. `BasicMovieValidator` requires normalized exact title/year;
apostrophes between letters are removed consistently (Bug's matches Bugs);
the filename may inherit the year from a verified release. Generic names, conflicting labels,
ambiguous multiple main files, extras and episode releases are rejected. Accepted extensions are
MKV, MP4, M4V and WebM. This validates filenames, not video contents. Alias/fuzzy matching,
audio/language/HDR/edition preference parsing and a comprehensive release parser remain future work.

Source groups are CAM, TELESYNC, TELECINE, SCREENER, WORKPRINT, TV, WEB, DISC and UNKNOWN.
`sourceDetail` preserves labels such as BluRay and WEB-DL. Missing resolution/source uses UNKNOWN;
missing codec/group uses null. The group is retained but not added to the friendly stream label.
Filename sizes come from the selected provider file, not the release package size.

Initial ranking is 2160p, 1080p, 720p, 480p, UNKNOWN; then smaller file size and infohash as a stable tie-break.
This is deterministic ordering, not an assertion that a smaller encode looks better. Duplicate normalized
filenames with equal size, resolution and codec are collapsed. The default cap is three streams per
resolution, configurable from 1 to 20. Known valid files remain shared even when a user's filters exclude them.

## Deferred TODO — next implementation round

- Add `cached_at` to content-cache entries, including User Torrent Cache, to record when
  the current content or playback links were obtained. Set on population/replacement;
  preserve on cache hits and TTL-only changes. This makes link age independent of expiry.
  Backfill existing entries only when their original population time can be reliably inferred;
  otherwise leave it unknown. Recorded 1 December 2026; not implemented yet.

Provider encapsulation is implemented and deployed locally. The application calls
StreamProvider.resolve; Premiumize owns its caches and API sequence. Existing keys and encryption
remain compatible. See [provider architecture](provider-architecture.md).

## Cache policies

| Cache | Key example | Freshness |
|---|---|---|
| User Torrent Cache | `beam:user-torrent:USER_A:CONFIG_A:movie:tt0133093` | Premiumize default: 3,600 seconds; local test: 31,536,000 seconds (365 days) |
| Torrent Cache | `beam:torrent:movie:tt0133093` | 86,400 seconds |
| Indexer Cache | `beam:indexer:prowlarr:movie:the%20matrix%201999:2000:100` | 21,600 seconds |
| IMDb Metadata Cache | `beam:metadata:movie:tt0133093` (logical key; structured SQLite tables) | 604,800 seconds movies; 86,400 series |

All Premiumize configurations use the same provider-level TTL; their links remain isolated.
The local Compose override `BEAM_PREMIUMIZE_LINK_CACHE_TTL_SECONDS=31536000` temporarily retains links
for expiry testing. Remove it or set `3600` and recreate the app to restore the normal default.
Changing the TTL invalidates private entries, starting a fresh link window on the next successful request;
shared discovery caches remain usable. Configuration and Prowlarr revision invalidation still apply.
The admin UI offers separate clear buttons for Metadata Cache, Indexer Cache, Torrent Cache and
User Torrent Cache, across all users. `GET /api/admin/caches` lists stored row counts and link TTL;
`POST /api/admin/caches/{metadata|indexer|torrent|user-torrent}/clear` clears one cache and reports
`deletedRows`. Clearing requires admin authentication, CSRF and recent authentication, and is audited.
Metadata clearing removes titles, episodes and retry records but preserves policy. Other caches remain.
Pause searches and clear all four for a cold request; in-flight requests can repopulate entries.
Premiumize's external Stream Provider Cache cannot be cleared through Beam.
One hour is provisional, not a provider expiry guarantee. Link-expiry recovery and the cache-check/directdl
race remain recorded follow-up work. Successful HTTP range access does not establish a one-hour lifetime.

`content_cache` holds cache_key, payload, expires_at, private_value and version. Shared values are JSON;
private values are AES-GCM ciphertext bound to their cache key. Secrets are never added to cache keys or
generic payloads. Reads do not renew TTL. Expired/mismatched/unreadable rows are misses. Spring removes
up to 500 expired rows every five minutes. No separate worker or Redis is required. New-cache LRU/size
limits are deferred; existing metadata MB/count/LRU controls still apply to metadata only.

Saving a configuration increments its revision atomically; saving Prowlarr increments its revision.
Rows carry an internal version so old work cannot become a valid hit after configuration changes.
The public logical keys remain unchanged. Old versioned rows become misses and expire normally.
Network operations hold no database transaction. Overlapping requests on the same configuration return
BUSY rather than starting duplicate upstream work; a fixed 32-lock stripe set bounds lock memory.
Different configurations can collide on the same stripe and also return BUSY. This is
not a queue or a promise that every simultaneous request will be served.

A shared Torrent Cache hit reuses its retained validated subset; it does not discover
new torrents or automatically fall back to Prowlarr if all retained hashes are now
unavailable. Its TTL is not refreshed by reuse. Changing indexers directly in Prowlarr
does not notify Beam; connection saves through Beam and internal cache versions
provide invalidation. Current movie version is 4. Values above 4 MiB are not stored.

Only non-empty successful discovery is cached. Prowlarr's empty aggregate is EMPTY_UNCONFIRMED,
so the proposed five-minute confirmed-empty policy is not used until a source can prove that outcome.
No empty private/torrent results are cached. A rejected filename can be omitted while other valid files
are cached; a failed provider call prevents caching that incomplete assembled result. Earlier successful
Indexer Cache data remains usable. The work budget means results are not an exhaustive torrent catalogue.

## Configuration payload

```json
{
  "name": "Living room",
  "provider": "premiumize",
  "maxFileSizeBytes": 15000000000,
  "excludedSources": ["CAM", "TELESYNC", "TELECINE", "SCREENER", "WORKPRINT"],
  "excludedResolutions": ["480p", "UNKNOWN"],
  "maxStreamsPerResolution": 3
}
```

For creation, add `providerKey`; omission on an update preserves the existing credential. Browser calls
retain normal session/CSRF protection. The install URL remains the same after preference changes.

New telemetry stages are `beam.premiumize.cache` and `beam.premiumize.directdl`, nested under the stream
trace. They record finite statuses/counts/timing, never credentials or playable URLs. The addon response
has `X-Beam-Movie-Status` and `X-Beam-User-Cache` for diagnostics.

Movies with word-internal apostrophes use two Prowlarr spelling variants, retaining at
most 100 combined candidates. Failure of either query prevents caching the partial
assembled result but does not discard usable streams. See `prowlarr.md` for the query
and cache contract. `observability.md` describes the new stage-by-stage movie counts.

Movie validation also supports a bounded abbreviated-name fallback: a verified release
and matching immediate folder, exactly one eligible video after excluding extras, and
a basename containing the movie's initials with recognised technical/group tokens.
Unknown names, second videos, conflicting facts and missing folder identity still reject.
Normal user filters apply afterwards. Full rules: `movie-validation.html`.
Normal matching runs first and counts matching files. Only zero normal matches enters
the fallback, which instead requires exactly one eligible video in total. Multiple
normal matches remain ambiguous. Fallback initials must be a complete token of at
least two letters; a group prefix must be at least three characters. This is not a
general permission to accept every opaque filename in a single-video torrent.

Primary contracts: [Premiumize API](https://www.premiumize.me/api),
[Stremio stream response](https://stremio.github.io/stremio-addon-sdk/api/responses/stream.html).
BookStack: [movie flow](https://bookstack.example-tailnet.ts.net/link/467),
[cache policy](https://bookstack.example-tailnet.ts.net/link/463),
[validation](https://bookstack.example-tailnet.ts.net/link/471).
