# Metadata resolution and episode cache

Cinemeta is implemented behind `MetadataAdapter`. TMDB is explicitly deferred.
This module supplies title/episode metadata. The integrated [movie pipeline](movie-playback.md)
now performs discovery and cached Premiumize playback; single episodes now use the same cached-only playback pipeline; season packs remain excluded.

Movie requests may skip metadata on a private/shared torrent cache hit. Otherwise, authenticated
stream requests resolve metadata before discovery. Authentication and configuration ownership
are checked before any metadata network access. Movie IDs must be IMDb title IDs;
series video IDs must contain canonical numeric season and episode components.
Specials (season zero) are supported. Invalid requests return 404.

## Storage

- `metadata_titles`: `(imdb_id, media_type)` primary key, shared programme/movie
  title, years, source/source ID and fetched/expiry times (epoch milliseconds).
  Also tracks last access, payload bytes and episode count for LRU accounting.
  No nested episode data and no raw upstream JSON.
- `metadata_episodes`: full Stremio `video_id` primary key, series foreign key,
  season, episode, optional title/release timestamp. Unique parent/season/episode.
- `metadata_attempts`: parent/type/source key, outcome and retry time. This prevents
  repeated missing-episode or upstream-failure calls across process restarts.
- `metadata_policy`: persisted singleton with capacity/freshness/retry settings.

`tt0944947:1:2` looks up an episode directly and obtains shared information from
its slim `tt0944947` series parent. The implementation reads these two records
under the same in-process parent lock. One Cinemeta series fetch maps all returned
episodes and atomically replaces the parent/episode snapshot. A movie fetch stores
only a title. The external HTTP call happens before the short write transaction.

Missing or malformed videos arrays, inconsistent IDs and duplicate episodes reject
the entire series response. Optional missing names/dates remain null. A validated
explicitly empty videos array is an empty snapshot. Successful refreshes remove
episodes omitted from the new valid snapshot; failed refreshes preserve old rows.

## Initial configurable policies

- `BEAM_METADATA_TTL_SECONDS`: initial series freshness 86400 (24 hours), range 1–31536000.
- `BEAM_METADATA_RETRY_SECONDS`: initial 300 (five minutes), range 1–86400.
- These environment values seed the first policy record only. Thereafter the admin
  UI's saved database policy takes precedence and survives restarts.
- `beam.metadata.source`: CINEMETA; this is currently the only implemented adapter.
- Fresh series/episode hits need no network call. Missing episodes can refresh
  after the parent's cooldown. No substituted episode, stale serving or fallback.
- HTTP: five-second connection timeout, ten-second timeout per request/hop,
  four MiB streamed response-size ceiling per response, no automatic retries.
  Deployed fix: follow at most three redirects, only to HTTPS hosts
  v3-cinemeta.strem.io and cinemeta-live.strem.io, with no userinfo, fragment or
  nonstandard port. Reject loops, missing Location and untrusted destinations.
  The previous build rejected redirects. Blue Murder Motel (tt38772225)
  exposed this: v3 returns 307; the live hostname returns 200 with eight episodes.
- Fixed 64 lock stripes bound lock memory and coalesce same-parent requests within
  one Beam process. SQLite remains the shared metadata store for all users.

Failures stay distinct: NOT_FOUND, RATE_LIMITED, UNAVAILABLE, INVALID_RESPONSE and
MISCONFIGURED. Missing requested episodes return EPISODE_NOT_FOUND internally.
The addon still returns HTTP 200 with its empty/mock list for metadata failures.
It exposes `X-Beam-Metadata-Status` and `X-Beam-Metadata-Cache` (HIT/MISS) for diagnosis.
HIT means a fresh title and requested episode were served without fetching; MISS
also covers failure/cooldown outcomes. Mock descriptions include resolved labels
or metadata failure status and still contain only `description`, never `title`.

## Capacity and eviction

Admin UI defaults: 100 MB and 50,000 total entries. Each movie, series parent and
episode counts as one entry. Both limits apply together. MB means 1,000,000 bytes
of normalised UTF-8 JSON data payload (title/episode models, counted once each).
This is not a hard filesystem quota: SQLite indexes/pages, WAL, cache bookkeeping,
retry records, accounts and audit data are outside the payload budget. JSON bytes
are measured, not additionally stored. Shared database page allocation and reusable
space are displayed separately in the admin UI.

Eviction is LRU by parent: a fresh episode hit promotes its series, and removing a
series cascades to every episode. Freshness does not slide on access. Expired titles
remain until refreshed or evicted under capacity pressure; stale data is not served.
Limits are applied at startup, every successful cache write and policy change.
Settings changes prune immediately and recalculate existing expiry from fetched_at.
The new retry cooldown applies to subsequent attempts; existing deadlines stay as-is.
Retry bookkeeping is independently bounded at 2,000 records, pruned on maintenance
triggers. No periodic title deletion or automatic VACUUM is performed.

A snapshot too large to fit alone is served without caching and does not evict
unrelated titles. Any old copy of that same title is removed. No partial series is
stored. This may cause repeat upstream requests when limits are very small.

GET/PUT `/api/admin/metadata-cache` returns policy plus usage. Only MFA-authenticated
admins can read it. PUT requires CSRF/origin protection and recent authentication,
validates bounds, writes an audit event and applies the settings atomically.
Payload: `{maxSizeMb:100,maxEntries:50000,ttlSeconds:86400,movieTtlSeconds:604800,retrySeconds:300}`.
Bounds: size 1–10000 MB; entries 1–1000000; freshness/retry as above.
Database migration backfills accounting for existing cached metadata.

Full policy and examples: [BookStack capacity reference](https://bookstack.example-tailnet.ts.net/link/463).

## Verification

The default suite uses synthetic metadata. Opt into the real Cinemeta series probe:

```powershell
$env:BEAM_LIVE_METADATA_TEST='true'
./scripts/beam.ps1 build
Remove-Item Env:BEAM_LIVE_METADATA_TEST
```

Tests cover parent/episode mapping, direct key lookup, movies, specials, subsequent
episode cache hits, expiry/failure cooldown, missing-episode refresh, malformed
snapshots, atomic rollback, concurrent lookups and addon authentication boundaries.
The optional live probe uses Game of Thrones and checks a second episode is a hit.

BookStack: [design and cache](https://bookstack.example-tailnet.ts.net/link/460),
[Cinemeta](https://bookstack.example-tailnet.ts.net/link/461),
[TMDB deferred design](https://bookstack.example-tailnet.ts.net/link/462).

Movies have a separate persisted `movieTtlSeconds` setting, initially seven days.
The schema migration updates existing movie expiry from `fetched_at`; series TTL is unchanged.
