# Verification evidence

## Current status: LAN HTTP experiment removed

On 1 December 2026, the example-host LAN addon Nginx container and published port were removed. Active Compose configuration is `compose.yaml` only. LAN addon flags default off, hiding the separate LAN installation URL. Tailscale HTTPS returned HTTP 200 after recreation and its Serve mapping remains intact; LAN port 8080 no longer accepts connections. Existing app image, data/key volumes and Prowlarr were preserved. Dormant source overlay/tests remain for reference; the standalone HTTP-only development option is unchanged. Historical LAN deployment evidence below is not current enablement.

## Stremio: localhost versus home network

Plain HTTP is suitable for localhost/127.0.0.1 development on the same device as Stremio. Across the home network, use HTTPS with a certificate trusted by the client and valid for its hostname. Self-signed certificates are not a dependable Stremio solution. Meshnet and LAN addressing do not remove this requirement.

Beam may use HTTP internally behind an HTTPS reverse proxy. Trusted HTTPS does not require public access to Beam: clients need DNS resolution and access to the private HTTPS endpoint. The HTTP opt-in changes Beam, not Stremio's restrictions.

On 1 December 2026, the LAN manifest returned HTTP 200 with valid JSON and CORS headers from the laptop, but Windows Stremio failed to fetch that same HTTP URL. Scripted success did not prove client installation. Trusted LAN HTTPS for TVs remains to be configured and tested. [Stremio maintainer explanation](https://github.com/Stremio/stremio-features/issues/687).

## Full HTTP opt-in - local verification, 1 December 2026

89 tests passed, one optional live test skipped; frontend and JVM builds passed.
Real HTTP server integration verifies cookies, CSRF/origin rejection, MFA, permissions,
installation URLs and logout. Separate Docker project started on localhost:8080;
anonymous session returned insecureHttp=true. Browser automation unavailable: visual banner
inspection remains unverified. Isolated test container stopped after checking.
Jar SHA-256: 3c2aca232f32b540e0740fada9343fccdc13f33e83371de08fa24af670e61e58.
Not deployed to example-host; existing HTTPS management/addon-only LAN mode unchanged.
See [full HTTP setup](http-only.md).

## Optional LAN addon access - 1 December 2026

Deployed to example-host LXC 123; defaults off, explicitly enabled there. 86 tests passed,
one optional live test skipped; frontend and JVM builds passed. Jar SHA-256:
5e50806b7bbbcdc8fe1a8f7f455a71699288fc58359e9c87df04568341c6ff42.
LAN manifest 200, invalid key 401, wrong configuration 404, mutation 405.
UI/auth/admin/metrics/error paths and encoded/traversal variants blocked; forwarded-header
spoofing did not reach management. LAN responses set no session cookie. Musk returned four
cached streams; media-range HTTP 206. HTTPS session remained 200 with Secure/HttpOnly/Lax.
TV-client installation/playback remains unverified. See [LAN access](lan-addon-access.md).

## example-host migration - 1 December 2026

Same tested jar moved to dedicated unprivileged LXC 123 (2 cores, 1536 MiB RAM, 16 GB).
All four source volumes copied after source shutdown. Accounts, configurations and Prowlarr
connection values compare equal; all 14 original private cache rows preserved exactly.
HTTPS session returned 200 with Secure/HttpOnly/SameSite=Lax and HSTS. Integrity and FK checks pass.
Fresh GOT S01E04 returned four streams, MISS 22105 ms, repeat HIT 39 ms; media range HTTP 206.
Musk's existing four-stream cache remained usable. Full guest backup completed; after stop/start,
GOT and Musk still returned cache hits and media range retrieval passed again.
Laptop containers remain stopped with restart=no. Other guests remained running.
See [deployment/recovery](example-host-deployment.md) and BookStack /link/474.

## Provider refactor and redirect fix deployed - 1 December 2026

Current deployed jar SHA-256: 43af16c07368e990169ab82eb19474d7a2555a96e87ee98d959985cc191e4615.
84 tests passed, one optional live test skipped; frontend and JVM builds passed.
Only app recreated. Previous image: beam-app:before-provider-refactor-20261201.
Stopped-app DB backup: .local/backups/before-provider-refactor-20261201/beam.db.
Configuration/account values compare equal after migration; integrity ok, no foreign-key violations.
Live scripted Blue Murder Motel S01E01 resolves metadata but Prowlarr returns EMPTY_UNCONFIRMED:
zero streams, 2487 ms first request and 1355 ms repeat. Redirect fix verified; availability unresolved.
Existing private caches remain usable: GOT S01E02 five streams; Musk four streams.
Fresh GOT S01E03: seven streams, MISS 3978 ms, repeat HIT 37 ms; 1024-byte media range HTTP 206.
These are scripted API/partial-media checks, not full Stremio playback acceptance.
The undeployed checkpoints below are historical evidence preceding this deployment.

## Cinemeta redirect fix - 1 December 2026 (not deployed)

Blue Murder Motel (tt38772225) failed at metadata resolution: the database recorded UNAVAILABLE.
A direct probe found HTTP 307 from v3-cinemeta.strem.io to cinemeta-live.strem.io; the destination
returned HTTP 200 and eight episodes. The deployed metadata client refuses redirects.
Local source now follows at most three redirects to known Cinemeta HTTPS hosts only, rejecting
untrusted destinations, loops and missing Location. 84 tests passed, one optional test skipped;
test/bootJar and frontend build checks passed. The running container/start time/jar remain unchanged.
No Prowlarr/Premiumize availability or playback success is claimed for this title.

## Provider architecture refactor - 1 December 2026 (not deployed)

81 tests passed; one optional live test skipped (82 total). Gradle test/bootJar succeeded;
frontend typecheck/build passed. Tests cover an alternative provider through addon/configuration
paths, legacy encrypted cache compatibility, provider isolation, revision changes, failure semantics,
registry permissions, schema migration and existing account/movie/episode protections.
Only temporary test databases were migrated. No live provider or playback probes were made.
The live container ID, start time and jar hash remained unchanged from the single-episode build below.
Local refactored jar SHA-256: b03198c6569f85fcfb3a1f10854df3f664fbd6c27bf7757b683b8ec38fe60686.
See [architecture](provider-architecture.md) and [BookStack](https://bookstack.example-tailnet.ts.net/link/473).

## Single-episode playback — 1 December 2026

Implemented and deployed locally: cached-only single-episode series playback through the common
CachedStreams pipeline. Movie keys/cache versions remain compatible; series uses full episode IDs.
Season packs, combined episodes and multiple main videos are rejected. Provider encapsulation and
cached_at remain deferred. No uncached transfers or pack searches were introduced.

72 tests passed, one optional live test skipped; frontend typecheck/build passed. Tests include
wrong-series/year/episode rejection, pack/multi-video rejection, per-user isolation, preference
changes, authentication/ownership, cache reuse and encrypted persistence.
Local/deployed jar SHA-256: `89f9b5866bea2be70b631eb7ccf34df90a1228b3595fef5803fa8ca4ebbf9991`.
Only Beam app restarted; prior jar/image retained locally.

Live scripted Game of Thrones S01E02: five streams in 3,497 ms; repeat cache HIT in 32 ms.
A 1,024-byte range probe returned HTTP 206. Full Stremio episode playback remains user acceptance;
this establishes API resolution and partial media retrieval only.

## Cache testing controls — 1 December 2026

Local app deployed with admin buttons to clear each of the four implemented caches and
a temporary 365-day Premiumize User Torrent Cache TTL. Default remains one hour.
68 backend tests passed, one optional live test skipped; frontend typecheck/build passed.
Tests cover admin/CSRF/recent-auth protections, selective clearing, preserved metadata policy,
reuse past one hour and invalidation when the provider TTL changes.
Local/deployed jar SHA-256: `92d719297063fd4a1cd11c8f49af70b16f64e112d6870605b0c4729b9a9cdc35`.
Scripted Snowdog request: two streams in 1,354 ms, repeat private-cache HIT in 15 ms;
1,024-byte range probe returned HTTP 206. Read-only SQLite snapshot confirmed encrypted
private storage and approximately 365 days remaining. This is not proof of actual provider
link lifetime or a manual admin button click. Refresh/sign in to use the new admin controls.
Only Beam app restarted; rollback jar/image saved locally. No commit, push or remote release.

## Earlier documentation audit

Documentation audited against the deployed build on 1 December 2026. Existing report:
65 tests passed, one optional test skipped; no application code changed or redeployed
for the audit. The owner subsequently confirmed results appear in Stremio after the
fallback deployment; playback of every returned file is not claimed. BookStack movie
flow/rules/cache references and local mirrors are aligned, including a corrected diagram.

Historical investigation before the fallback deployment (1 December 2026): Animal Farm had two
discovery rows with the same hash, so one stream is expected. Snowdog had 15 rows /
11 unique hashes; a fresh Premiumize probe found five cached hashes: two collections,
one RAR-only release, the accepted YTS file, and a matching SONiDO folder whose video
basename `tsats_1080_son.mkv` was rejected by the then-current file-title validation.
Availability took 482 ms; individual file-list calls took 423–768 ms.

Cinemeta still names tt6611324 The Bodyguard (2026); Prowlarr returned zero under that
name but 28 rows for Guarding Stars 2026. The user sees Guarding Stars artwork. This
exposes an alias/renamed-title gap; alternate results were not added to Beam or treated
as verified identity matches. Prowlarr history records TPB taking 20,187 ms for Snowdog,
20,204 ms for The Snowman, 20,281 ms for The Housemaid and 20,095 ms for the first
Bodyguard query. Knaben took 730, 665, 986 and 610 ms respectively. Animal Farm
discovery was fast (349 / 140 ms); its full original Beam duration is unknown.
Later TPB calls and direct container-to-apibay probes were sub-second, so the exact
intermittent delay cause remains open. Internet Archive also logged timeout warnings.
At that investigation checkpoint, gaps were verified aliases, folder-based validation
and diagnosis of the intermittent TPB delay. The later deployment below added the
bounded folder fallback and disabled TPB; aliases and the exact delay cause remain open.

Latest deployment: single abbreviated-video fallback, 1 December 2026. TPB disabled
and readback verified; other indexers unchanged. 65 tests passed, one optional live
Cinemeta test skipped (66 total), frontend typecheck/build up to date. Local/deployed
JAR SHA-256: `8d8773e3a0ef6af690e6e0817439db73af5993176ad3ad42b67c8ddad4dfbb8d`.
Snowdog live HTTPS probe returned two streams including `tsats_1080_son.mkv`:
fresh MISS 2,654 ms, repeat HIT 34 ms. Separate 1,024-byte range probes on both the
ordinary and abbreviated file returned HTTP 206. Scripted evidence, not manual
Stremio playback acceptance. Prior investigation above describes pre-fix behaviour.
Movie cache version 4 invalidates old filename-only/shared/private/discovery entries.
Rollback JAR `.local/backups/before-folder-fallback-20261201.jar`; image
`beam-app:before-folder-fallback-20261201`. Only the app was recreated, no schema change.

Previous deployment: movie search spelling variants and rejection-stage counts, 1 December
2026. 63 tests passed, one optional live Cinemeta test skipped (64 total). Frontend
typecheck/build was up to date. Local/deployed JAR SHA-256:
`ba2783d08627d39aef6eca722a9f9944b0de29c3fc7f5e073fc07516740cc122`.
Scripted authenticated HTTPS A Bug's Life probe: eight streams, cold MISS 24,570 ms,
repeat HIT 37 ms; first link range bytes 0-1023 returned HTTP 206. This is API and
range-read evidence, not new manual Stremio acceptance. Only the app was recreated.
Rollback JAR: `.local/backups/before-movie-variants-20261201.jar`; prior image tagged
`beam-app:before-movie-variants-20261201`. No schema change.

Previous fix: apostrophe normalization, 30 November 2026. 60 tests passed, one optional live
test skipped. A Bug's Life returned four streams (2160p, two 1080p, 720p); repeat HIT 81 ms,
media range HTTP 206. Local/deployed SHA-256:
`3a0f488089a3a56bd2d6cec19fb465e688565671e12d414a35080d05419307d6`.
Earlier build counts and hashes below are historical evidence.


User-reported acceptance: Chris confirmed movies work in Stremio on 30 November 2026.

## Movie deployment ? 30 November 2026

60 backend tests: 59 passed, zero failed, one optional live Cinemeta test skipped.
TypeScript/Vite and JVM build passed. Tests cover movie identity/file selection, provider payloads,
positive-only cache availability, private cache isolation/encryption/expiry, preference and credential
changes, indexer revision changes, deduplication and result caps, alongside existing security tests.

The deployed addon route returned three distinct 1080p streams for tt0133093.
Private-cache MISS took 2,695 ms; repeat HIT took 48 ms. A returned media URL served HTTP 206
for bytes 0?1023. This is a scripted HTTP probe, not interactive Stremio playback or a lifetime test.
tt1254207 returned no eligible streams. Series remains diagnostic.

Local/deployed jar SHA-256: `74dbbb5bd5b697fd757acbf58063e652e9f3101e45b67abe5c4e81ee226df0e8`.
Only Beam app was recreated; restart count zero. Previous jar/image and a stopped-app database
snapshot were retained in the ignored private backups folder. No provider transfers were created.
See [movie implementation and limitations](movie-playback.md).

## Earlier evidence

Audited 29 November 2026 against code, test reports and running containers.

## Automated evidence
41 passing backend tests: eight integration tests, five telemetry tests, five discovery tests, two encryption tests, one Premiumize
response-parser test, ten metadata tests (including the opt-in live Cinemeta probe)
and ten cache-capacity tests.
TypeScript, Vite and JVM build passed after the metadata implementation. Regression checks
require description without title, because Stremio aliases those fields. Tests use synthetic
accounts and mocked provider connectivity. Timeout, stale verification concurrency and all
proposed security acceptance cases are not all covered by this suite.

Metadata tests verify a live series fetch resolves The Kingsroad and a second episode
uses the cache. Synthetic tests cover movies, specials, expiry, retry cooldown, incomplete
responses, direct episode keys, atomic rollback and coalesced concurrent series requests.
This is an application integration test using a temporary SQLite DB, not a new Stremio UI check.
Capacity tests cover MB/count limits, whole-series LRU, UTF-8 accounting, oversize
bypass, migration, persistence, concurrency and retry-table bounding. Admin settings
tests enforce role, CSRF and recent authentication. The admin form builds successfully;
interactive browser acceptance remains separate.
The rebuilt Docker app is running; tailnet session returns 200, invalid-key stream returns 401,
and the container restart count is zero. Only Beam's app was recreated.

## Live and user-reported evidence
Chris reported account/MFA onboarding, real Premiumize account verification and installation of
one configuration. Directly observed in Windows Stremio: Beam source selector and diagnostic
entry for series / tt44974627:1:2 after the duplicate-field fix and refresh; no reinstall required.
Private Tailscale HTTPS at https://beam.example-tailnet.ts.net is verified. Current Docker services:
app, tailscale and prowlarr. Prowlarr 3.1.0.5799 has Forms auth and two enabled public indexers,
Internet Archive and Knaben. An early direct search returned three Knaben results.
Beam now calls Prowlarr after successful metadata resolution. Scripted HTTPS addon
requests returned 8 episode candidates and 2 movie candidates with metadata HIT in
GENERIC mode. Candidate counts are volatile. No playable URLs were emitted.
The admin connection UI, encrypted shared key, two strategies, transport bounds and
diagnostic headers are implemented. Initial 15-second live requests timed out; the
deployed timeout is 30 seconds. Later successful probes took about 1.5 seconds each.
The earlier discovery-only jar matched local SHA-256
`a105305f6631952f95bec4dd250a5b4202302bc3e7b820590141d77680e6987b`.
Database backup preceded deployment; only the Beam app was recreated. Restart count zero.

Current telemetry deployment: 41 tests pass, frontend build passes, and scripted addon
requests return distinct X-Beam-Trace-Id values. Anonymous telemetry/metrics reads return
401. The deployed jar matches `dc86e22e782a02ee48b1640d0ccb60995a64c8b0c1326aa38d1676bb73d46696`.
See [observability](observability.md) for spans, metrics, retention and evidence limits.

Historical checks: Windows JVM localhost HTTPS probe, Windows data/key ACLs and npm audit.
Local certificate trust installation was cancelled; Docker tailnet HTTPS needs no local import.

## Remaining acceptance
Multiple concurrent Stremio configurations, real-client key rotation, full restore/restart,
broader security/concurrency cases, interactive admin telemetry view/Prowlarr form and new Stremio
diagnostic display, TMDB, release matching/deduplication, provider
cache/file workflow, playback, native compilation and homelab deployment.
See BookStack pages 455, 457 and 459. Local Git has no initial commit, remote or published release.
