# TorBox execution and account inventory reuse

The implementation below includes request-local shared inventory traversal; release and live verification are tracked separately. TorBox processes bounded candidate chains incrementally: account reconciliation, validated inventory, matching and requested-file links. One candidate may resolve links while another is still fetching inventory. The collector applies ranking, deduplication and caps to collected results.

[Fast results and partial recovery](torbox-fast-results.md) describes the opt-in target and encrypted cache state. With Fast results off, all admitted requested-episode chains settle before optional sibling links use the remaining budget. Fast mode resolves requested links only and cancels/joins remaining work when its target is satisfied.

`BEAM_TORBOX_OPERATION_CONCURRENCY` defaults to **3**, accepts **1–3**, and controls
both candidate workers and the maximum HTTP calls sharing a credential. The HTTP
limit applies across configurations, resolutions and connection checks. Setting 1
provides a sequential comparison. Distinct credentials have distinct gates; Beam
does not infer whether different tokens belong to the same account.

The existing limits remain: two active TorBox resolutions, admission capacity 64,
45 seconds including admission, at most 100 eligible hashes, 20 cached candidates
and link capacity of 100 less retained usable files. Each HTTP timeout is the smaller of eight seconds and the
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
absence** and not permission to attach again.

Each playback resolution creates one lazy account lookup for its admitted cached
hashes. Candidate workers share its cursor and matching rows: each account page is
read at most once, then discarded except for validated matching inventories and
account IDs retained to detect repeated pages.
The scan resumes only when a candidate needs an unseen hash. A short final page
proves absence; hitting a deadline, malformed response, repeated account ID or the
50-page / 10,000-row bound does not. Successful matches already seen remain usable
if a later page fails, while missing hashes share the failure instead of restarting
the scan. A matched candidate can read its validated result immediately, even
while an absent candidate is waiting on a later page. The fair cursor lock is
released between pages; waiting for that lock is interruptible.

For example, an account containing 1,006 torrents requires six pages (offsets 0,
200, 400, 600, 800 and 1000), not five pages for every candidate. A hash in the sixth
page can be returned; an absent hash is only attached after that six-row final
page establishes completion. The previous 1,000-row ceiling rejected all absent
hashes once an account grew past that size.

The lookup belongs only to the current provider request and credential. It is not
persisted or shared across users/configurations, and it retains no download URLs.
A failed scan is memoized for this request only; a later request can retry. An
attachment conflict uses a new authoritative scan. Existing encrypted account-ID
mappings still bypass account listing, and matching list rows still avoid redundant
ID-specific inventory calls. There is no cross-request inventory cache.

Implementation verification: regression tests cover more than 1,000 rows, multiple
candidate workers sharing pages, incomplete/repeated-page refusal, account isolation,
and recovery after a failed request. Live acceptance is recorded separately.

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
allow independent candidates to complete. Ordinary candidate failures can retain independently verified successes in the encrypted private cache with pending work and bounded request-triggered retry. Auth/misconfiguration fails closed and invalidates the private result; timeout or configuration changes prohibit final writes. A 429 stops new calls and preserves permitted partial successes with cooldown. Only fresh complete passes populate shared evidence; completing a private recovery does not. See the [cache rules](torbox-fast-results.md).

## Observability and validation

Search history records the `beam.torbox.queue` stage and counts for HTTP calls,
account pages, peak active calls under the token gate, local/upstream throttling,
cancelled operations/batches, complete/partial cache hits, recovery, reused/expired links, target completion and cache-write suppression. No
credentials, hashes or private URLs are included in those labels.

Tests use disposable databases and fake transports. They cover bounded overlap,
token isolation, ordered assembly, cancellation and permit release, safe account
reconciliation, infected-file exclusion, cached-only attachment, rate cooldowns,
file-ID matching and reuse of fresh account-list inventories. Synthetic timing
comparisons demonstrate scheduler overlap, not a prediction of live TorBox latency.

Live deployment and real Stremio acceptance are separate from local test results.

## Verification

The [v0.1.2 release workflow](https://github.com/ctf2009/beam/actions/runs/49965049924) passed JVM/frontend/Docker checks and all 10 isolated native smoke tests. The JVM suite contains 173 tests, zero failures/errors and one optional live Cinemeta skip. Regression coverage includes requested-episode capacity before sibling pre-seeding and safe shared-cache behavior after private recovery.

Earlier controlled measurements of six synthetic 100 ms calls showed median 618 ms with concurrency 1 and 206 ms with concurrency 3 over five runs. They demonstrate overlap, not live-provider latency or an SLA. Production speed and link expiry still need representative measurements.
