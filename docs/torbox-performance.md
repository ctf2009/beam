# TorBox execution and account inventory reuse

The newer [fast-results and partial-recovery implementation](torbox-fast-results.md)
adds incremental candidate-to-link processing and a TorBox-specific private cache
envelope. The stage-1 batch diagram below records the earlier baseline; incomplete
results are no longer universally suppressed by the newer implementation.

TorBox resolves up to three candidates concurrently after its cached-hash check.
Each candidate keeps its own ordered account lookup, cached-only attachment (if
absent), and inventory validation. After file matching and preference filtering,
independent per-torrent link batches can overlap. Results are assembled in original
candidate order, regardless of HTTP completion order.

`BEAM_TORBOX_OPERATION_CONCURRENCY` defaults to **3**, accepts **1–3**, and controls
both candidate workers and the maximum HTTP calls sharing a credential. The HTTP
limit applies across configurations, resolutions and connection checks. Setting 1
provides a sequential comparison. Distinct credentials have distinct gates; Beam
does not infer whether different tokens belong to the same account.

The existing limits remain: two active TorBox resolutions, admission capacity 64,
45 seconds including admission, at most 100 eligible hashes, 20 cached candidates
and 100 selected files. Each HTTP timeout is the smaller of eight seconds and the
remaining request budget. Cancellation interrupts blocking HTTP/lock waits and
waits for owned child workers to exit. Exact private request coalescing is unchanged.

![TorBox candidate execution](diagrams/torbox-operations.png)

## Account-list entry versus targeted inventory

On an account-mapping cache miss, Beam scans the account list for the candidate
hash. A matching row already contains files and readiness flags. Beam validates
that row with the same parser as a targeted inventory response and uses it
directly. It does **not** immediately fetch the same torrent again by ID.

| Starting state | Calls after cached-hash confirmation |
| --- | --- |
| Cached account ID exists | Targeted inventory; match/select files; request links |
| No cached ID; hash found in fresh account list | Validate that list entry; match/select files; request links |
| Hash absent from a completed account scan | Cached-only attachment; targeted inventory; match/select files; request links |
| Cached ID returns 404 | Remove stale mapping; reconcile through account list as above |
| Attachment returns conflict | Reconcile once through a new account scan; reuse the validated matching entry |

A not-ready or malformed matching row is a candidate failure, **not proof of
absence** and not permission to attach again. A scan is bounded to five pages of
200 torrents; reaching the bound without proving absence still fails safely.
Each candidate currently performs its own scan. Sharing one account scan across
all candidates is separate work; there is no new cross-request inventory cache.

The account/hash lock is acquired before any HTTP permit and remains narrow to
reconciliation. No worker holds an HTTP permit while waiting for that lock.
Account mappings remain encrypted and user/configuration scoped. The gate's token
digest exists only in memory and is never a metric label, cache key or log field.

## File selection and safety

Beam filters infected/zipped files, matches the remaining video filenames against
metadata, then applies preferences and result caps. `file_ids: [2]` requests the
file whose **id is 2**, not the third element of `files[]`. IDs are scoped to the
account torrent specified by `torrent_id`; returned URLs are associated by file
ID, not response order. Multiple files can be release extras rather than episodes.

Attachments always retain `add_only_if_cached=true`, `allow_zip=false`, `seed=3`
(do not seed), and never use queued mode. An account-list hit skips attachment.
An attachment timeout has an ambiguous outcome and is not automatically retried.

## Rate limits and failures

The local ceiling remains 240 calls per endpoint and credential per 60-second
window. On HTTP 429, Beam honours nonnegative integer `Retry-After` seconds, with
a 60-second fallback when absent or malformed. Very large values saturate safely;
long cooldowns survive idle-window cleanup. Calls check the shared endpoint budget
after obtaining a permit, so callers already waiting do not ignore a new cooldown.
There is no automatic retry or sleeping with an HTTP permit held.

Authentication/entitlement errors, rate limiting, timeout and configuration changes
stop new candidate work and cancel sibling workers. Ordinary candidate failures
allow independent candidates to complete. Successful link results already obtained
can still be returned, but incomplete assembled results are not written to shared
or private playback caches. Existing TTLs and completeness rules are unchanged.

## Observability and validation

Search history records the `beam.torbox.queue` stage and counts for HTTP calls,
account pages, peak active calls under the token gate, local/upstream throttling,
cancelled operations/batches and incomplete assembled-cache suppression. No
credentials, hashes or private URLs are included in those labels.

Tests use disposable databases and fake transports. They cover bounded overlap,
token isolation, ordered assembly, cancellation and permit release, safe account
reconciliation, infected-file exclusion, cached-only attachment, rate cooldowns,
file-ID matching and reuse of fresh account-list inventories. Synthetic timing
comparisons demonstrate scheduler overlap, not a prediction of live TorBox latency.

Live deployment and real Stremio acceptance are separate from local test results.

## Local verification (17 December 2026)

The full JVM suite passed. After the final cache-write cancellation checks, all
38 focused TorBox/provider execution tests passed again. The frontend typecheck
and build passed. One existing 200 ms discovery timing test initially timed out
under concurrent native compilation; the full rerun passed without that load.

Five runs of six synthetic 100 ms calls gave median 618 ms with concurrency 1 and
206 ms with concurrency 3 on the development machine. The observed p95 values
were 1920 ms and 207 ms respectively; the sequential outlier occurred during
concurrent build activity. This is scheduler evidence, not a TorBox service SLA.

The final Linux amd64 native build passed all 10 isolated acceptance checks with
external networking disabled, including login/CSRF, both provider manifests,
encrypted cache readback, history, TLS reload and restart persistence. These checks
use fixture cache entries, not live TorBox resolution. The native binary SHA-256 is
`f8078c027bb1a9bf2ab096b9f8f79b6f55c89b56ff1c4fb986df0b0a3b4bed22`.
No live deployment or real-provider acceptance is implied by these tests.
