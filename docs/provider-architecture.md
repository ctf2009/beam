# Provider and playback architecture

Current as of [v0.1.2](https://github.com/ctf2009/beam/releases/tag/v0.1.2). Premiumize and TorBox implement the same provider contract. Both support movies, single episodes and explicit single-season packs through common matchers. Combined episodes, multi-season packs, aggregation, Usenet and Clairic integration remain outside the implemented scope.

[TorBox execution](torbox-performance.md) and [fast results / partial recovery](torbox-fast-results.md) describe its provider-specific rules. Premiumize retains its existing cache-completeness policy; the TorBox partial-cache extension must not be generalized to every provider.

## The boundary Beam calls

The addon controller authenticates the Beam key, checks configuration ownership and parses the Stremio ID. PlaybackService selects a registered provider from the saved configuration, checks that the configuration is current, and asks it to resolve cached streams. It checks the configuration again before returning the result.

```kotlin
interface StreamProvider {
    val id: String
    val displayName: String
    fun checkConnection(credential: ProviderCredential): ConnectionResult
    fun resolve(request: PlaybackRequest): StreamResult
}
```

These are Kotlin calls inside Beam, not additional HTTP endpoints. PlaybackRequest contains the parsed video and typed configuration: provider, owner/configuration IDs, revision, preferences and a lazy credential handle. It does not require Premiumize endpoint names or expose database maps. Credentials are decrypted only when needed and are not part of shared cache entries.

StreamResult contains a Beam status, streams and whether the private cache supplied them. Each stream contains name, description, URL and behaviorHints. StreamProvider must return only verified cached content; it must never initiate an uncached download.

## Why this interface

| Option | Consequence |
| --- | --- |
| Expose checkCache and directDownload on every provider | Makes all providers imitate Premiumize's API and leaves sequencing/caching in the application. Rejected. |
| Provider resolves links from already discovered candidates | Hides HTTP calls but forces discovery before provider short-circuit caches, or leaks those caches back to the caller. Rejected. |
| Provider resolves the requested cached streams | Provider owns its API sequence and content caches, while using shared discovery/matching/presentation components as needed. Selected. |

A future provider can make one call, several calls or use different caches. It need not use ProviderCaches or PremiumizeApi. TorBox is implemented behind the same contract; Real-Debrid is not.

## Responsibilities in the source

| Component / interface | Responsibility |
| --- | --- |
| AddonController | Stremio HTTP/authentication, manifest and response mapping. |
| PlaybackService / PlaybackConfigurations | Typed application entry and configuration revision checks. |
| StreamProviders | Register providers, reject duplicate IDs, advertise available providers. |
| StreamProvider / PremiumizeStreamProvider / TorBoxStreamProvider | Connection verification and complete cached-stream resolution; provider owns orchestration. |
| CandidateDiscovery / ProwlarrCandidateDiscovery | Resolve metadata, choose search strategy, consult/populate Indexer Cache, discover candidates. |
| MetadataAdapter | Existing Cinemeta adapter boundary; TMDB remains deferred. |
| SearchSource and Prowlarr search strategies | Existing indexer/source and generic/structured query boundaries. |
| ContentMatcher / MovieContentMatcher / SingleEpisodeContentMatcher | Select the matching rules by media type; preserve conservative movie/episode validation and supported single-season pack matching. |
| StreamPresentation | File-size/source/resolution filters, deduplication, ranking, caps and friendly labels. |
| PremiumizeApi / PremiumizeClient | Provider-specific HTTP transport and payload parsing. Never called by PlaybackService. |
| ProviderCaches / ProviderCacheSession | Optional typed storage helper used inside Premiumize; shared facts and encrypted private streams. |
| PremiumizeCachePolicy | One private-link TTL policy for all Premiumize configurations. |
| ContentCache | SQLite JSON storage, encryption, freshness/version checks and cleanup. |

## One request, from Stremio to the provider

Stremio selects The Matrix (1999), using an installed configuration:

```http
GET /addon/BEAM_KEY/CONFIG_ID/stream/movie/tt0133093.json
```

There is no request body. Beam authenticates the key and loads CONFIG_ID. If its provider is premiumize, PlaybackService calls PremiumizeStreamProvider.resolve with that movie, configuration and preferences.

1. Premiumize reads **User Torrent Cache**. A current hit returns the saved private streams without Cinemeta, Prowlarr or Premiumize HTTP.
2. On a miss it reads **Torrent Cache**. A hit supplies validated title/file facts; skip metadata and discovery, but confirm provider availability and obtain this user's links.
3. If both miss, CandidateDiscovery resolves metadata through **IMDb Metadata Cache** / Cinemeta and candidates through **Indexer Cache** / Prowlarr.
4. Premiumize validates candidate releases and sends eligible hashes to cache/check. Only explicit cached hits advance.
5. Premiumize calls transfer/directdl separately for selected cached hashes, then matches files using the movie or single-episode matcher. Shared facts contain no playback URLs.
6. StreamPresentation applies current preferences and constructs the final streams. Provider saves complete usable content and encrypted private results. Partial upstream failures may return valid streams but do not populate a complete assembled result.
7. PlaybackService checks that the configuration is still current. The controller returns Stremio JSON.

Illustrative response (fake URL):

```json
{"streams":[{"name":"Beam · 1080p","description":"The Matrix (1999)\nBluRay · 2.00 GB","url":"https://example.invalid/private-movie","behaviorHints":{}}]}
```

For an episode, the input is /stream/series/tt0944947:1:2.json. The single-episode matcher requires the correct series and S01E02. Explicit single-season packs are supported and each file is checked against known episode metadata. Combined episodes, multi-season packs and ambiguous duplicate main files remain rejected.

## Cache ownership and compatibility

Provider calls, content-cache reads/writes and private-link TTL are behind StreamProvider. Metadata and indexer caching stay behind discovery. The application does not construct cache keys or dictate remote call counts.

Premiumize's existing keys, JSON shapes, encryption context and versions are preserved:
- Torrent Cache: beam:torrent:movie:tt0133093
- User Torrent Cache: beam:user-torrent:USER_ID:CONFIG_ID:movie:tt0133093
- Episode equivalents use series:tt0944947:1:2.

Premiumize shared facts retain 24 hours. Its private policy defaults to 3,600 seconds; deployments can override it. The old 365-day experiment is retired. Reads do not extend expiry. Private versioning includes configuration revision and TTL. Shared/indexer versions retain movie-v4 or single-episode-v1 plus discovery revision.

The optional helper isolates other providers with an additional provider segment, for example beam:torrent:fixture:movie:tt0133093. Premiumize keeps its legacy namespace to preserve existing entries. Cross-provider sharing is deliberately not assumed. The helper currently supplies a 24-hour shared policy; a future provider can use different internal storage/policy without changing StreamProvider.

No credentials are stored separately in these cache values. Private playback URLs may themselves be bearer credentials and therefore remain encrypted and user/configuration scoped. Never reconstruct another user's URL by appending a key.

## Outcomes and concurrency

FOUND means usable streams. NOT_FOUND means no eligible streams survived. Upstream failures are not proof of absence: if all file-resolution calls fail, return UNAVAILABLE with an empty streams array. This corrects the previous NOT_FOUND diagnostic in that case. Unknown upstream status maps to UNAVAILABLE.

Other typed outcomes cover invalid responses, missing configuration, disabled playback, timeouts, rate limits and configuration changes. These remain diagnostic statuses; the Stremio response shape stays {"streams":[...]}.

Premiumize preserves the existing 100 eligible hashes / 20 resolved cached candidates / four simultaneous file calls / 45-second end-to-end resolution deadline. Revision checks prevent returning streams for a configuration changed during resolution. Provider-call failures prevent caching an incomplete assembled result; a rejected file alone does not discard valid candidates.

## Configuration and extension

GET /api/providers is a browser-session endpoint restricted to fully authenticated user accounts. It returns the registered providers:

```json
[{"id":"premiumize","name":"Premiumize"},{"id":"torbox","name":"TorBox"}]
```

The UI uses this list. Configuration creation validates against the registry. Switching provider requires a replacement credential; existing encrypted credentials are never silently reused for a different provider. Connectivity checks use StreamProvider.checkConnection.

The old SQLite configurations table constrained provider to premiumize. A transactional, idempotent migration removes that constraint while preserving all columns, values, encrypted credentials and account foreign keys. The live migration completed after a stopped-app backup. Account and configuration values were preserved; integrity and foreign-key checks passed.

To add a provider: implement and register StreamProvider, map its API/errors into Beam models, choose its internal caching and credential handling, and test cached-only behaviour, isolation and configuration changes. The UI/registry and database require no new provider enum entry. Aggregation and Usenet capability differences still need design.

## Verification and remaining work

Tests exercise the public addon/configuration path with a synthetic alternative provider, preserved legacy encrypted private cache entries, cross-provider isolation, configuration changes during resolution, partial failures, the schema migration, existing authentication/MFA/CSRF and movie/episode rules. These tests use temporary databases and synthetic provider responses, not live playback.

The v0.1.2 release includes both providers, supported single-season packs, native packages and TorBox partial-result recovery. Request-local account-list reuse is implemented. Cross-request inventory caching, aggregation and Usenet remain unimplemented. Release tests are separate from sustained live playback and expiry acceptance.


## Stremio result naming and layout (deployed 2 December 2026)

Heading: movie title or episode name from metadata plus ` | Resolution` when known. Series names are omitted. If the episode name is missing, use `Episode`. Episodes prefix the details line with `S01E03` and a middle-dot separator. Details: known source, codec and decimal GB size to two decimal places, separated by middle dots. Unknown source/codec and unknown resolution are omitted, without empty separators. Bottom line: actual selected basename, with no folders or added label. Stremio controls wrapping.

Resolution, source and codec are parsed from the filename with compatible release-name fallback; movie abbreviation matching may also use folder facts. Size comes from the provider, readable title from Cinemeta metadata. No video-content inspection is performed. Missing episode names are not invented.

Real response example for `tt44974627:1:3`:

```text
It's OK to Be Kei | 1080p
S01E03 · H.265 · 1.15 GB
The.Grand.Tour.2026.S01E03.1080p.HEVC.x265-MeGusta.mkv
```

The source field is absent because it was unknown. The heading maps to `name`; details and filename map to `description`, separated by a newline. `behaviorHints.filename` contains the same basename, and `videoSize` contains the actual bytes. Playback URL remains separate and private. Premiumize uses assembled response format `streams-v8`; TorBox uses `torbox-results-v1` and formats validated saved files on retrieval. Shared caches and filtering are unchanged by this display rule.


## TorBox execution and private state

TorBox implements the existing StreamProvider contract as a separate configuration/install.
TorBoxClient owns strict API response validation and process-local rate budgeting.
TorBoxStreamProvider owns cached-only account attachment, fresh inventory validation,
common matching, preference filtering before link generation, and provider-scoped caches.
FileDescriptor is the link-free matching input; ProviderFile adds a resolved private URL.
TorBox account mappings and playback links are encrypted and isolated by user/configuration.
`TorBoxResultCache` owns encrypted file results, original link expiry and pending recovery state. `TorBoxAccountCache` owns hash-to-account-ID mappings, not inventory. `TorBoxOperations` supplies bounded candidate workers and a credential-wide HTTP gate. There is no cross-request inventory cache.

`ProviderExecution` allows four active Premiumize resolutions and two TorBox resolutions, with admission capacity 64 per provider and a 45-second deadline including admission. Exact private identities coalesce; different episodes are not serialized by a whole-configuration lock. The identity includes provider, owner, configuration, revision, media type, full video ID and discovery revision. A full admission queue can still return BUSY.

Normal TorBox mode resolves requested-episode links across admitted candidates before optional sibling pre-seeding. Fast results is TorBox-only and off by default. It requests no sibling links and cancels/joins remaining work when the target is reached. Recovery retains private successes without extending existing link expiry and does not promote preference-filtered earlier evidence into the shared cache. See the [full cache rules and examples](torbox-fast-results.md).
