# Prowlarr development dependency
Verified 29 November 2026. Start with `docker compose up -d prowlarr`.
UI: http://localhost:9696, host binding 127.0.0.1 only. Forms login is configured.
Beam calls http://prowlarr:9696 when discovery is needed. Movies can bypass it through
private/shared content caches or the Indexer Cache; see [movie playback](movie-playback.md).
Observed version: 3.1.0.5799. Compose uses lscr.io/linuxserver/prowlarr:latest (mutable).
Persistent config: separate beam_prowlarr-config volume. Never use down -v.

Internet Archive (id 1) and Knaben (id 2) are enabled. EZTV failed validation and was not enabled.
An initial Big Buck Bunny search returned three Knaben results; a later combined search
returned 103 releases despite limit=5. Result counts are time-sensitive and limits do not
reliably cap the aggregate response. No grab/download was requested.
API calls use X-Api-Key; retrieve the generated key through Prowlarr settings, never commit it.

Product contract: reachable base URL and API key, shared across all Beam users, admin-managed.
No per-user indexer permissions. Existing Prowlarr instances use the same adapter.
Deployment/exposure is not Beam's responsibility. SearchSource is implemented.

Sanitised payloads and next design questions: https://bookstack.example-tailnet.ts.net/link/459

## Structured/generic search probes

Verified on 29 November 2026 against the running instance. Both modes use GET
`/api/v1/search` and X-Api-Key authentication, with no JSON request body.

| Intent | type | Decoded query |
| --- | --- | --- |
| Structured episode | tvsearch | Game of Thrones {season:1}{episode:2} |
| Generic episode | search | Game of Thrones S01E02 |
| Structured season | tvsearch | Game of Thrones {season:1} |
| Generic season | search | Game of Thrones S01 |
| Structured movie | movie | Big Buck Bunny |

Use a query encoder for the brace directives. The manual JSON endpoint does not expose
separate season/episode properties in its request model. Test TV requests used category
5000 and Knaben instance ID 2; movie requests used category 2000. Discover actual IDs.

Verified Knaben comparison: 8 identical episode hashes; 76 identical season hashes;
two identical movie hashes. Generic S1E2 returned zero; structured 01/02 returned the
same eight hashes as structured 1/2. Generic S00E01 returned zero while structured
season zero returned 99 broad results, including other seasons. The source formatter
drops episode terms for season zero. Internet Archive hit an upstream timeout and was
temporarily disabled by Prowlarr; its comparison is inconclusive.

A Prowlarr SearchSource adapter and separate structured/generic query strategies now
share HTTP/auth/response mapping. GENERIC is the initial default; STRUCTURED is an
admin option. Structured season-zero or brace-bearing titles use generic formatting.
No AUTO mode, capability routing, automatic retries or season-pack searches yet.

Source inspected: Prowlarr commit 67d2bfd4e7dcaf272a3440ec66ab4c5524e93aa8.
Full payloads, evidence, limitations and strategy diagram:
https://bookstack.example-tailnet.ts.net/link/464

## Implemented request path

Stremio request -> validate current key/onboarding/configuration ownership -> validate
video ID -> resolve metadata -> DiscoveryService -> ProwlarrSearchSource -> query
strategy -> GET /api/v1/search -> bounded candidate mapping -> diagnostic counts.
Missing metadata/episode, invalid key or wrong ownership never reaches Prowlarr.

On a discovery miss, ordinary movies and episodes make one search; movies with
word-internal apostrophes make two sequential spelling-variant searches using Prowlarr-selected eligible
indexers, no explicit indexerIds, TV category 5000 or movie category 2000 and limit=100.
The strategy supports season formatting but the stream path never issues that intent.
GENERIC movies append the known year; STRUCTURED movies retain the title-only query.

Candidate fields are source, indexerId, rawTitle, packageSizeBytes and infoHash. Hexadecimal
v1 hashes are normalized to lowercase, including supported magnetUrl extraction. Candidate
URLs are dropped. Movies persist non-empty discovery in Indexer Cache and continue through
validation and Premiumize. Single episodes now continue through cached-only provider resolution; season packs remain excluded.

## Shared admin settings and limits

GET /api/admin/prowlarr reads settings. PUT saves baseUrl, optional apiKey, enabled and
mode. POST /api/admin/prowlarr/verify checks saved settings via GET system/status.
All require full admin authentication; mutations additionally require CSRF and recent
identity confirmation. Omit apiKey to retain it. Empty keys are invalid. Responses
only expose credentialConfigured, never the key. Save and verify are separate actions.

The prowlarr_connection singleton stores base_url, encrypted secret, enabled and mode;
AES-GCM context prowlarr:1. Updates are audited. Network calls occur outside transactions.
Base paths are preserved; URL user-info, query/fragment, encoded paths and dot segments
are rejected. Private hosts and HTTP are intentional. Redirects are disabled.
Local operator provisioning: `java -jar beam.jar prowlarr configure BASE_URL`, key over
stdin, never an argument. This enables GENERIC mode and is protected by server OS access.

Bounds: 5-second connect timeout, 30-second HTTP request timeout, 4 MiB body cap while
receiving, two concurrent calls across search/verify (excess returns BUSY), 100 retained
candidates. More candidates set truncated=true; oversize bodies fail the request.
Metadata latency is additional. No retries or pagination. Movies use a six-hour Indexer Cache.

Statuses: CANDIDATES, EMPTY_UNCONFIRMED, NOT_CONFIGURED, DISABLED,
METADATA_UNAVAILABLE, INVALID_QUERY, INVALID_RESPONSE, INVALID_CREDENTIALS,
RATE_LIMITED, BUSY, TIMEOUT, UNAVAILABLE. Aggregate empty/nonempty responses cannot
prove every indexer succeeded. A valid connection test returns CONNECTED.

## Acceptance and next design boundary

### Current movie filters

The complete flow, cache rules and supported configuration payload are in
[movie playback](movie-playback.md). Identity/hash validation precedes Premiumize cache/check;
source/resolution/size preferences follow exact file validation so the shared cache is not
restricted by the first user's preferences. Deduplication and deterministic ranking precede
the per-resolution cap. `maxStreamsPerResolution` is one integer applied to each bucket,
default 3, range 1–20; different per-bucket limits are not implemented.

### Historical discovery verification (29 November 2026)

35 backend tests pass including live Cinemeta, plus frontend typecheck/build. Live
scripted HTTPS requests through deployed Beam returned 8 candidates for tt0944947:1:2
and 2 for movie tt1254207, with metadata HIT in GENERIC mode and no playable URLs.
Counts are volatile. An initial 15-second timeout failed; deployed timeout is 30 seconds.
Successful follow-up calls took about 1.5 seconds, not a performance guarantee.
Sanitised evidence: .local/probes/beam-discovery-live.json (ignored).
New admin controls and diagnostic display still need interactive acceptance.

Movies now implement identity matching, cache availability, file selection, filters and links.
Remaining work includes season-pack playback, provider cache-race verification, expired-link
recovery and new-cache capacity budgets. See [current evidence](verification.md).


## Deferred: indexer evaluation and discovery deadlines

Parked by Chris on 29 November 2026 for later consideration. Documentation only;
no indexer/timeout changes or fan-out implementation authorised by this decision.
Matching and the cached-only provider workflow remain the next design work.

Observed metrics maxima: stream 20.405 seconds, discovery 20.210 seconds, Prowlarr
HTTP 20.185 seconds. These point to upstream waiting but aggregate maxima do not prove
the same request or identify the indexer. A read-only installed API check found
`baseSettings.queryTimeout=20` on both Internet Archive and Knaben.

Inspected Prowlarr revision 67d2bfd4e7dcaf272a3440ec66ab4c5524e93aa8 dispatches
indexers concurrently and awaits Task.WhenAll. The manual search request model has no
global partial-results deadline parameter. Shortening Beam's combined HTTP timeout
loses that response rather than recovering fast indexer results. Advanced per-indexer
timeout validation allows 10–300 seconds; it applies when no explicit request timeout
exists. Retries/multiple requests mean this is not a strict whole-search deadline.

Later shortlist (not a verified best ranking): retain Knaben as baseline; evaluate
1337x for general coverage, EZTV for TV (earlier setup validation failed), YTS for
smaller movies and Nyaa.si if anime is relevant. Consider keeping Internet Archive for
archive content/testing outside everyday TV/movie searches. These alternatives are
present in installed definitions, not locally tested or newly enabled.

Evaluate repeated latency, failures, match quality and additional unique usable hashes;
eventually measure additional Premiumize-cached eligible files, not raw result totals.

Proposed future design: separate single-indexer calls through Prowlarr with bounded
concurrency, retaining completed results until all finish or a configurable discovery
deadline expires. A five-second example is illustrative, not an agreed default.
At the deadline pass collected candidates downstream and mark unfinished work partial.
Metadata/provider work needs separate budgets. Cancelling Beam's wait may not cancel
Prowlarr's upstream work: define bounded outstanding work, cancellation, late-result
handling, rate limits, per-user/global budgets and partial/empty/error semantics before
building. Do not silently introduce background caching or automatic retries.

Detailed proposal and pinned source links:
https://bookstack.example-tailnet.ts.net/link/464

The Pirate Bay is temporarily disabled as of 1 December 2026 at the owner's request.
Its saved configuration is retained. Knaben and Internet Archive remain enabled;
Internet Archive has also logged timeouts, so this does not guarantee fast discovery.

Current movie GENERIC queries include the metadata year (for example `The Matrix 1999`).
STRUCTURED movie queries retain the title-only form. Successful non-empty movie discovery is
cached for six hours; empty aggregate results remain unconfirmed and are not cached.
The historical probes above describe the query format and results at their recorded time.

Movies with word-internal straight/curly/modifier apostrophes now search both the original
title and the apostrophe-free spelling, sequentially. Other titles and series retain one
query. The two lists are interleaved, deduplicated by hash/title and capped at 100 combined
candidates. Each call retains its 30-second timeout; affected cold searches can therefore
take roughly twice that time. Structured mode uses the same variants without adding year.
The original query key holds the combined Indexer Cache value. `complete=false` marks a
call-level failure: usable streams can be returned, but no partial indexer/shared/private
result is saved. `truncated` includes the combined cap. Current movie cache version 4
also invalidates results predating the abbreviated-file fallback (version 3 introduced
search variants). This does not expose per-indexer failures hidden by Prowlarr.

Changing indexer enablement directly in Prowlarr does not automatically invalidate Beam
caches. Saving connection settings through Beam increments its revision. The deployment
that disabled TPB also bumped the movie cache version, forcing fresh discovery.
