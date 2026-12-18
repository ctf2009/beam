# Discovery recovery and anime episode identity

Version 0.1.3 release reference, 18 December 2026. Nyaa must be configured separately in Prowlarr. Upgrading Beam does not add indexers automatically.

## Why these changes exist

A movie can be missing because an indexer classifies it as TV. An anime episode can be missing because Cinemeta asks for a season/episode while releases use absolute numbering. These are separate discovery problems; neither proves a provider lacks cached content.

## What we learned from Comet

Reviewed Comet commit `a3b75ecbefc494747c30ab484ff86c07c61585f0` on 18 December 2026:

- Its [anime mapper](https://github.com/g0ldyy/comet/blob/a3b75ecbefc494747c30ab484ff86c07c61585f0/comet/services/anime.py) uses external datasets for cross-catalogue identity and aliases, persisted in its database.
- Its [media search](https://github.com/g0ldyy/comet/blob/a3b75ecbefc494747c30ab484ff86c07c61585f0/comet/services/media_search.py) applies mapped season/episode offsets to Kitsu requests. This is not a general conversion of Cinemeta IMDb season/episode requests into absolute numbers.
- Its [Prowlarr scraper](https://github.com/g0ldyy/comet/blob/a3b75ecbefc494747c30ab484ff86c07c61585f0/comet/scrapers/prowlarr.py) omits category filters and searches title/season/episode variants. Its Nyaa scraper searches title aliases broadly.

Beam follows the separation of mapping, discovery and matching, with an independently implemented Kotlin adapter. It does not copy Comet code. Beam still accepts IMDb requests; Kitsu request IDs are not added by this change.

## Movie flow

![Movie category recovery](diagrams/movie-category-recovery.png)

1. Stremio requests a movie. Beam authenticates the key and configuration and resolves its Cinemeta title/year when content caches miss.
2. Beam checks the **Indexer Cache**. A fresh entry is reused. On a miss it makes the normal category-filtered search (plus its existing apostrophe variant where applicable).
3. This rule applies independently to each enabled indexer (see the independent-indexer flow below). If all normal variants for that indexer return empty arrays, Beam makes **one** category-free request using the original query. If any variant for that indexer has candidates, or any variant fails, it does not run that fallback. Series searches do not use this category fallback.
4. The per-indexer requests share the query group budget and global concurrency limit. Each response and the merged candidate list are capped at 100. The fallback is inside that deadline, not an extra time budget.
5. All normal validation, provider cached-only checks, file validation and preference filters still apply.

Request (no body; authentication remains an `X-Api-Key` header). The illustrative indexer ID 2 must be discovered from the installation:

```http
GET /api/v1/search?query=The%20Hunger%20Games%3A%20Sunrise%20on%20the%20Reaping%202026&type=search&categories=2000&indexerIds=2&limit=100
```

Observed response: `[]`.

Recovery request:

```http
GET /api/v1/search?query=The%20Hunger%20Games%3A%20Sunrise%20on%20the%20Reaping%202026&type=search&indexerIds=2&limit=100
```

Response excerpt (only relevant fields; not a complete Prowlarr payload):

```json
[{"title":"The.Hunger.Games.Sunrise.on.the.Reaping.2026.CAM.1080p.FR.EN-CinemaCity","indexerId":2,"categories":[{"id":5000,"name":"TV"}]}]
```

Knaben returned six video candidates labelled TV and one soundtrack without the category filter; zero with Movies. CAM/DCPRip labels do not establish eligibility or cache availability. Source exclusions remain configuration-dependent. DCPRip is not yet a recognised source label.

Cache lookup example: `beam:indexer:prowlarr:movie:the%20hunger%20games%3A%20sunrise%20on%20the%20reaping%202026:2000:100`.

The **Indexer Cache** stores the combined discovery operation, including its attempt diagnostics. The key's category describes the initial search. A fallback is retained within that value, not disguised as a category-filtered HTTP response. Successful candidate responses retain the existing six-hour TTL; empty responses are not cached as authoritative absence. The `discovery-v3` version prevents older entries from silently retaining earlier policy.

Limitation: if the initial search returns some candidates, fallback is not attempted even if other results were misclassified or every candidate later fails validation.

## Anime flow

![Anime identity flow](diagrams/anime-identity-flow.png)

![Cold anime request sequence](diagrams/anime-request-sequence.png)

Stremio request (secret values are placeholders):

```http
GET /addon/BEAM_API_KEY/CONFIGURATION_ID/stream/series/tt0388629:19:8.json
```

Cinemeta response excerpt:

```json
{"id":"tt0388629:19:8","season":19,"episode":8,"tvdb_id":6039176,"name":"The Emperor's Daughter! Sanji's Fiancee Pudding!","released":"2017-05-07T14:15:00.000Z"}
```

Beam retains `tvdb_id` in its `EpisodeMetadata` and SQLite **Metadata Cache**. Existing databases gain a nullable `tvdb_id` column; existing series snapshots expire once and refresh lazily. Movie snapshots are unaffected.

The `AnimeMappingAdapter` supplies source facts; `AnimeMappingResolver` corroborates them against Cinemeta. The initial adapter is AniZip. It has no per-series branches or hard-coded episode offsets.

```http
GET https://api.ani.zip/mappings?imdb_id=tt0388629
Accept: application/json
User-Agent: beam/0.1 (anime metadata lookup)
```

Observed response excerpt:

```json
{
  "mappings":{"imdb_id":"tt0388629","type":"TV","thetvdb_id":81797},
  "episodes":{
    "787":{"tvdbId":6039176,"absoluteEpisodeNumber":787,"airDate":"2017-05-07"}
  }
}
```

Beam verifies all of the following before using absolute numbering:

- Source IMDb ID equals the requested series ID.
- A unique source row has the same TVDB episode ID as Cinemeta.
- The air date agrees with Cinemeta's UTC release date.
- The absolute number is positive and unambiguous; duplicate identities/numbers are rejected.
- The episode belongs to the requested series and is not a season-zero special.

TVDB season/episode coordinates from the external source are deliberately not treated as Cinemeta coordinates. An IMDb title match or a shared air date alone is insufficient. Missing episode IDs, inconsistent dates, unavailable sources and ambiguous mappings leave normal discovery intact.

Verified Beam mapping example:

```json
{"videoId":"tt0388629:19:8","tvdbId":6039176,"absoluteNumber":787,"airDate":"2017-05-07","source":"https://api.ani.zip/mappings?imdb_id=tt0388629","verifiedAt":1797555600000,"aliases":["One Piece"]}
```

This is an internal stored value, not an HTTP request. The timestamp is illustrative. The ordinary `One Piece S19E08` and `One Piece S19` searches remain; Beam adds `One Piece 787` only when the requested mapping is verified. Absolute queries use generic search even when the normal configuration uses structured search.

### Anime Mapping Cache

Key: `beam:anime-mapping:anizip:tt0388629`; version: `anizip-v1`.

The shared value contains IMDb identity, source URL, fetch timestamp, bounded aliases, source episode facts and status. It contains no credentials or playback links. Each request rechecks source facts against its current Cinemeta episode metadata.

- Successful source snapshots: 24 hours.
- Not found or unsupported media type: six hours.
- Errors, rate limits or invalid identity: 60 seconds before retry.
- Maximum two concurrent mapping HTTP operations, four-second request timeout and 4 MiB response limit.
- Admin cache controls include **Anime Mapping Cache**.
- `beam.anime.mapping-enabled=false` disables enrichment. Existing cached playback may continue until its own expiry/clear.

The source is queried for regular series on discovery misses, not for movies or season-zero specials. A cold lookup adds latency; subsequent source-cache hits avoid that call. Source outages do not queue downloads or block normal season/episode discovery.

## Filename and pack rules

The same verified mapping drives search and file selection. A result containing the digits somewhere is not enough.

| Filename | Outcome for absolute 787 |
| --- | --- |
| `[Hatsuyuki]_One_Piece_787_[8bit][1280x720] [F217C6C5].mp4` | Eligible for matching; source/size preferences still apply |
| `[Group] One Piece - 787 [1080p].mkv` | Eligible for matching |
| `One Piece - 1014 [1080p][07877D5E].mkv` | Reject: episode is 1014; 787 occurs only in a checksum |
| `One Piece 787 & 788 1080p.mkv` | Reject: combined file is unsupported |
| `Other Show 787 1080p.mkv` | Reject: series identity does not match |
| `787.mkv` | Reject: bare number does not establish series identity |

A leading bracketed release group is allowed. The number must directly follow the complete Cinemeta title or a corroborated source alias. Standard season/episode markers are handled by existing validation, not reinterpreted as absolute numbers. Conflicting upstream IMDb IDs, sample/extra paths, unsafe paths and inconsistent technical facts are rejected.

A bounded absolute-range pack such as `One Piece 787-788 1080p` is supported only when **every number in that range** has a verified mapping within the requested season. Each named file must contain one explicit episode number. Combined files are rejected; duplicate main files for an episode are ambiguous. Only individually verified sibling files can populate their own **Torrent Cache** and **User Torrent Cache** entries. Multi-season or incompletely mapped ranges remain unsupported.

Source mappings travel with validated content in provider caches so shared-cache revalidation can apply the same identity evidence. Cache version changes prevent pre-change entries bypassing new validation. This does not alter provider link TTLs or encryption rules.

## Persistent diagnostics

Admin Search History now includes discovery attempts: query, category (or All), strategy, outcome, candidate count and duration. Cached discovery is labelled separately; stored attempt durations are historical, not new HTTP latency. `beam.anime.mapping` records VERIFIED, UNRESOLVED, source errors or BUSY; `ANIME_VERIFIED_EPISODES` records the number corroborated for the season. Existing file/release rejection counters remain.

History remains encrypted, administrator-only and bounded by existing retention. No credentials, private URLs, raw exception messages or provider file paths are added. Query text is derived from public metadata.

## Indexer setup and observations

Nyaa.si passed Prowlarr's test and is enabled: standard application profile, English-translated anime category, no FlareSolverr tag, 15-second query timeout. This query returned two episode-787 candidates and two checksum false positives in 0.52 seconds. Provider cached availability has not been established.

EZTV returned 198 Doctor Who results in 2.1 seconds on the tested instance. AnimeTosho and 1337x failed DNS resolution and were not added. TPB remains disabled. Prowlarr settings vary per deployment; these are observations, not global availability claims.

## Verification and remaining limits

Live read-only source checks corroborated 1,169 One Piece episodes and 37 Death Note episodes by stable ID and date. A Naruto lookup failed, demonstrating incomplete source coverage. No title-specific implementation follows from these fixtures.

JVM regression tests and frontend build are run for this branch. Tests use synthetic provider responses and disposable databases; live source checks are not end-to-end playback proof. Native runtime and real playback acceptance remain required before claiming deployment readiness.

## Independent indexers: evidence and implemented flow

**Implemented in v0.1.3:** separate indexer requests and preservation of completed results. This is a distinct fix alongside category recovery and anime mapping.

![Independent indexer sequence](diagrams/independent-indexer-sequence.png)

A second deployment running v0.1.1 supplied 16 retained searches on 18 December 2026: five FOUND, five TIMEOUT, four NOT_FOUND and two EMPTY_UNCONFIRMED. These are reported diagnostics, not a direct inspection of that server. A playback-cache miss does not imply every other cache missed.

- Four timeout requests show their own Prowlarr calls reaching roughly 30 seconds. The fifth joined an existing request and waited roughly 15.8 seconds; it did not receive a fresh 30-second budget.
- The report correlates these failures with FlareSolverr failures for EZTV/Uindex. Healthy Knaben results cannot be recovered by Beam from an aggregate response that has not arrived. The history alone does not establish whether Knaben had eligible candidates for every timed-out query.
- One request combined five cached candidates with a failed fresh query, rejected all five, and reported NOT_FOUND. That is incomplete discovery, not proof that no matching release exists.
- Successful requests show Premiumize responding normally. Several failed searches never reached Premiumize, so those requests establish nothing about its availability for the requested title.
- The anime failures had five candidates rejected before provider checks. Mapping and bounded pack matching address supported identities; they do not make every unusual or multi-season pack acceptable.

### Why separate requests help

Prowlarr's [search controller](https://github.com/Prowlarr/Prowlarr/blob/develop/src/Prowlarr.Api.V1/Search/SearchController.cs) accepts selected indexer IDs and awaits the search before returning a JSON array. This is not a progressive stream of completed indexer results.

Beam can issue the following requests separately, using IDs discovered from that installation. IDs below are illustrative, not portable configuration:

```http
GET /api/v1/search?query=One%20Piece%20787&type=search&categories=5000&indexerIds=2&limit=100
X-Api-Key: PROWLARR_API_KEY

GET /api/v1/search?query=One%20Piece%20787&type=search&categories=5000&indexerIds=5&limit=100
X-Api-Key: PROWLARR_API_KEY
```

Both are independent GET requests with no body. Suppose indexer 2 returns candidates after one second while indexer 5 stalls. Beam retains indexer 2's response immediately. At the discovery deadline it cancels outstanding work and passes retained candidates through normal matching and cached-only provider resolution. They are candidates, not guaranteed streams.

### Implemented behaviour

1. Read enabled torrent indexers from `GET /api/v1/indexer`; Prowlarr remains responsible for its indexer capabilities. The in-memory directory is reused for 60 seconds and invalidated by a connection revision change. Do not hard-code operator-specific IDs or expose credentials in history.
2. Bound total concurrent discovery HTTP calls across all users, indexers and query variants to four by default, including directory fetches.
3. Use an eight-second budget per query group, including directory lookup, queued work and category/title variants. Shorten it when the outer discovery deadline is closer, with a 250 ms margin to return retained results. The existing 30-second discovery and 45-second provider-operation limits still apply; queueing consumes their budgets.
4. Collect completed responses independently; isolate individual failures and cancel remaining work at the deadline. Cancellation of Beam's HTTP call does not guarantee that Prowlarr or FlareSolverr stops its own work immediately.
5. Apply the movie category fallback per indexer only after that indexer's normal variants are empty, within the same budget. A healthy indexer can recover misclassified candidates even when another fails.
6. Cache successful nonempty indexer responses separately for six hours, with source/indexer identity, query coordinates, query policy and connection revision in the key/version. Complete aggregates can also use the existing Indexer Cache entry. Partial aggregates, empty responses and failures are not cached.
7. Preserve incomplete-discovery status through matching. If all retained candidates are rejected while another indexer failed, both providers return UNAVAILABLE rather than NOT_FOUND. If streams are found, return FOUND with INCOMPLETE_DISCOVERY recorded in history.
8. Record indexer name/ID, query, category, queue time for acquired work, attempt duration, outcome, cache hit and returned count. Timeouts are group-level observations; their duration can include queueing and is not claimed to be HTTP-only time. History retains up to 100 attempts per request.

Configuration: `beam.discovery.indexer-budget-ms=8000` (100?10000 ms) and `beam.discovery.indexer-concurrency=4` (1?8). A directory failure returns UNAVAILABLE; a directory timeout returns TIMEOUT. Beam does not fall back to an aggregate HTTP call. Only enabled torrent indexers are selected; Usenet is excluded. Directory parsing is bounded to 256 records and 64 selected indexers.

Per-indexer key example (URL encoding shown): `beam:indexer:prowlarr:individual:2:movie%7Ctt0133093%7CThe+Matrix%7C1999%7Cnull%7Cnull%7Cnull`. Version: `independent-v1:CONNECTION_REVISION`. The key encodes media type, IMDb ID, title, year, season, episode and absolute number. It contains no credentials. A failed indexer has no result cache entry, so it is retried while healthy cached results are reused.

Tests cover fast candidates plus a stalled indexer, all failures, all empty, rejected partial candidates in both providers, queued cancellation, per-indexer category recovery, title-variant partial results, and cache reuse without suppressing retries for a failed indexer. Native and real playback verification remain separate acceptance steps.

Limitation: Beam waits until all selected work finishes or the group deadline expires before provider resolution. It does not yet stream candidates into provider checks as they arrive. Under sustained load, queued searches may time out before executing; increasing concurrency can overload Prowlarr/FlareSolverr.
