# Prowlarr requests, payloads and limits

Version 0.1.3 reference, checked against Beam source on 18 December 2026. Credentials and response examples below are illustrative, not live availability evidence.

## Episode and season discovery

Stremio calls Beam for a selected episode:

```http
GET /addon/BEAM_API_KEY/CONFIGURATION_ID/stream/series/tt0944947:1:2.json
```

No request body. Beam authenticates the user and configuration owner. The provider tries its applicable caches first. If discovery is required, Beam resolves Cinemeta metadata and plans episode 1:2 plus season 1. Each plan checks its own `Indexer Cache` entry; a hit skips that Prowlarr call. On both misses:

```http
GET /api/v1/search?query=Game+of+Thrones+S01E02&type=search&categories=5000&indexerIds=2&limit=100
X-Api-Key: EXAMPLE_PROWLARR_API_KEY
Accept: application/json

GET /api/v1/search?query=Game+of+Thrones+S01&type=search&categories=5000&indexerIds=2&limit=100
X-Api-Key: EXAMPLE_PROWLARR_API_KEY
Accept: application/json
```

Both have no body. ID 2 is illustrative: Beam reads enabled torrent indexers from Prowlarr and issues separate requests for each ID, with a shared concurrency limit. The two discovery tasks run concurrently by default. Season search and single-season pack playback are implemented.

Internal cache keys use the lowercase, encoded planned query:

```text
beam:indexer:prowlarr:series:game%20of%20thrones%20s01e02:5000:100
beam:indexer:prowlarr:series:game%20of%20thrones%20s01:5000:100
```

These are cache keys, not HTTP endpoints. A separate stored version combines matcher version and Prowlarr connection revision. Values contain candidate data, not provider credentials or playback URLs. Complete non-empty results have a six-hour TTL.

## Query strategies

| Intent | `type` | Decoded query | Category |
| --- | --- | --- | --- |
| GENERIC movie | `search` | `The Matrix 1999` | 2000 |
| GENERIC episode | `search` | `Game of Thrones S01E02` | 5000 |
| GENERIC season | `search` | `Game of Thrones S01` | 5000 |
| STRUCTURED movie | `movie` | `The Matrix` | 2000 |
| STRUCTURED episode | `tvsearch` | `Game of Thrones {season:1}{episode:2}` | 5000 |
| STRUCTURED season | `tvsearch` | `Game of Thrones {season:1}` | 5000 |

Encode the query; structured directives are part of that string, not separate JSON properties. Season zero and brace-bearing titles fall back to GENERIC, avoiding the observed Prowlarr zero-season formatting issue and reserved syntax. GENERIC uses at least two digits: `S00`, `S01E02`; larger values are not truncated. There is no capability-based AUTO mode.

Word-internal movie apostrophes add a sequential spelling variant:

```http
GET /api/v1/search?query=A+Bug%27s+Life+1998&type=search&categories=2000&indexerIds=2&limit=100
GET /api/v1/search?query=A+Bugs+Life+1998&type=search&categories=2000&indexerIds=2&limit=100
```

Both responses are interleaved and deduplicated by hash/title, with a combined 100-candidate cap for these movie variants. STRUCTURED variants omit the appended movie year. When every normal variant for an indexer is empty, one category-free movie recovery request is allowed within the same eight-second group budget. See [independent-indexer and anime flow](discovery-recovery-anime.md) for partial-result handling, per-indexer cache keys and verified absolute-number searches.

## Response and mapping

Prowlarr returns an array. This fictional example shows one episode release and a season release, not results verified for the earlier title:

```json
[
  {"title":"Example.Series.S01E02.1080p.WEB.H264-GROUP","size":1200000000,"indexerId":4,"protocol":"torrent","infoHash":"1111111111111111111111111111111111111111","imdbId":0,"seeders":20},
  {"title":"Example.Series.S01.1080p.WEB.H264-GROUP","size":12000000000,"indexerId":2,"protocol":"torrent","infoHash":"2222222222222222222222222222222222222222","imdbId":0,"seeders":30}
]
```

Repeated-digit hashes are fake. `ReleaseCandidate` retains source, indexer ID, raw title, package size, normalized hash and usable upstream identity/publication evidence. It does not infer an IMDb match from the requested search. Candidate URLs are not passed through as playable streams.

Hexadecimal v1 hashes are lowercased; supported hashes can also be extracted from `magnetUrl`. Conflicting explicit/magnet hashes are rejected. Missing hashes do not cause a descriptor download. Base32/v2 hashes and torrent descriptor fetching remain unsupported. Beam never calls Prowlarr grab/download endpoints.

After release validation, the provider checks cached availability. Premiumize cache checking precedes `directdl`; its file list is then validated. A pack can map verified files to separate episode IDs. Private links and provider-specific cache handling remain behind the provider interface.

## Filters and bounds

Package size is not selected-file size. A 1.2 GB episode in a 12 GB pack can pass a 2 GB file maximum. Seeders do not prove provider cache availability. A matching episode number does not prove series identity.

```json
{"maxFileSizeBytes":2000000000,"excludedSources":["CAM","TELESYNC"],"excludedResolutions":["480p","UNKNOWN"],"maxStreamsPerResolution":3}
```

This is a supported preferences fragment. The result cap applies to final eligible results, not the first raw candidates; one integer applies to all resolution buckets (default 3, range 1–20). It is an upper bound, not a promise to fill each bucket.

Transport uses a 5-second connect timeout, 30-second HTTP timeout, 4 MiB response cap, two simultaneous slots, disabled redirects and 100 retained candidates per search result. Episode/season results are combined afterwards; 100 is not a guaranteed cap on their combined list.

`DiscoveryExecution` adds a default 30-second budget per task, including permit waiting, and two concurrent tasks with identical-search coalescing. Sequential movie variants run inside that task: the current default is not simply two full 30-second waits added together. Provider work has separate bounds. Cancellation does not prove all remote work stopped, and these are not total Stremio response-time guarantees.

One failed discovery branch can leave useful candidates from another, but makes the combined result incomplete. Complete per-query cache entries can be retained independently. Provider result-cache population checks completeness. Aggregate Prowlarr success cannot establish that every internal indexer succeeded.

## Deferred work and historical context

Per-indexer fan-out with a configurable partial-result deadline remains deferred. Episode/season concurrency is a different feature. Inspect search history before tuning timeouts.

November discovery-only tests returned diagnostics rather than playable streams; they do not describe today's playback flow. November EZTV setup failure is also historical: EZTV and Uindex are now enabled with tagged FlareSolverr. Earlier raw result counts are observations, not assertions for future tests.

Source: `CandidateDiscovery.kt`, `DiscoveryExecution.kt`, `Discovery.kt`, `Prowlarr.kt`. Upstream query-format evidence was checked at Prowlarr commit `67d2bfd4e7dcaf272a3440ec66ab4c5524e93aa8`; recheck installed versions. See [setup](prowlarr.md), [FlareSolverr](flaresolverr.md) and [limitations](limitations.md).
