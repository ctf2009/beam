# TorBox fast results and partial recovery

Current as of release [v0.1.2](https://github.com/ctf2009/beam/releases/tag/v0.1.2).

The diagrams show the implemented control flow. Provider calls and limits are described below.

![Fast-results control flow](diagrams/torbox-fast-flow.png)

![First request and repeated request sequence](diagrams/torbox-fast-sequence.png)

TorBox configurations can enable **Fast results** and set **Target streams** (suggested 3). It is off by default. The target applies to the requested movie or episode after validation, user filters, deduplication and per-resolution limits. Fewer available streams are still returned. Fast results may omit a slower, better release.

Configuration API fields:

```json
{"fastResults": true, "targetStreams": 3}
```

These fields are saved alongside the existing configuration fields. Both TorBox and Premiumize support this option; this page describes TorBox's workflow. See [Premiumize fast results](premiumize-fast-results.md) for its separate implementation. Targets must be 1–100 and cannot exceed the theoretical total allowed by the resolution filters and per-resolution cap. Changing settings increments the configuration revision.

TorBox processes bounded candidate chains incrementally: account reconciliation, ready inventory, matching and selected links. Completion of each chain updates the playable result set. Once the target is reached, Beam stops scheduling candidates, cancels and joins remaining owned work, checks the current revision/deadline, caches eligible successes and returns one ordinary Stremio JSON response. There are no detached background jobs or later additions to that response. The credential-wide HTTP limit remains three and the provider request deadline remains unchanged. This does not shorten Prowlarr discovery.

![Requested episode priority in normal mode](diagrams/torbox-requested-first.png)

![Partial-result recovery and shared evidence](diagrams/torbox-partial-cache.png)

## Private cache state

`User Torrent Cache` retains its owner/configuration/episode key, for example:

```text
beam:user-torrent:torbox:USER_ID:CONFIGURATION_ID:series:tt0944947:1:2
```

TorBox uses its own `torbox-results-v1` envelope. Older TorBox entries are misses; Premiumize's payload/version is unchanged. The entire value remains encrypted, including provider URLs and account/file IDs. Shared `Torrent Cache` entries contain no links, tokens or account identifiers.

The private envelope records validated files and their original resolution/expiry times, known candidates, settled hashes, discovery completeness and unfinished candidates. Unfinished candidates retain retry attempts, retry time and completed sibling file IDs so capped pack processing can advance. Each episode cache entry contains its own links, not another episode's URL. Unknown inventory failures conservatively keep affected sibling assemblies partial.

- A complete unexpired hit returns immediately.
- A partial fast-results hit also returns immediately while it supplies the configured target.
- An ordinary partial hit returns its verified successes until recovery is due.
- Actual candidate failures retry on a later request after 30, 60, 120, 240, then 300 seconds. Endpoint rate budgets still honour longer provider Retry-After cooldowns.
- Intentionally unstarted/limited work is not a provider failure and has no error backoff. Recovery prioritises low-attempt pending work, with at most 20 candidates and a link capacity of 100 less retained usable links per pass.
- Expired files are never returned. Recovery cannot extend the lifetime of another cached link. With no usable links for the requested video, resolve normally.
- Incomplete discovery is retried and merged with known candidates; recovered complete discovery does not repeat settled link calls.
- Partial private results do not populate shared assembled caches. Only a fresh complete pass can populate `Torrent Cache`, including validated files excluded by a user's preferences. Recovery completes the private result but does not publish shared evidence: earlier unfiltered matching facts were not persisted. Other configurations can discover their own results instead of inheriting a preference-filtered shared answer.

The cache store's existing 4 MiB payload bound still applies. Oversized entries are not persisted. No negative successful entry is written when no playable file exists.

## Safety and pack behaviour

Authentication/misconfiguration failures fail closed and invalidate the affected private result. Cancellation, deadline expiry and configuration changes prohibit final writes. Actual upstream errors remain distinct from intentional target completion. Native and JVM code use the same rules.

Recovery writes are atomic, revision checked, and guarded against cache clears. An older partial assembly cannot overwrite a newer complete result. No uncached transfer is initiated: TorBox attachment still requires `add_only_if_cached=true` and never queued mode.

In fast mode, only requested-episode links are resolved; optional pack sibling links do not contribute to the target and are not fetched after it is met. With fast mode off, all admitted candidate chains resolve requested-episode links first. Only after that phase settles do optional sibling links use the remaining shared budget (100 minus retained usable links). Validated inventories are reused without another inventory/attachment call. A fast pack cannot spend the budget on siblings while a slower candidate still needs its requested link. Fatal failures prevent the sibling phase. Validated pack siblings continue to receive independent private cache entries; capped sibling work remains pending as LIMIT without error backoff. For example, a pack with 100 siblings and no requested episode must leave capacity for a slower pack containing that episode: one requested link first, then at most 99 siblings. This favours immediate playback over pack pre-seeding when fast mode is enabled.

Search history counters distinguish complete hits, partial hits, recovery, target completion, reused/expired links and unresolved candidates. Repeated target checks do not inflate preference-filter metrics. Private values never become metric labels.

## Verification

17 December 2026: after both review corrections, the full JVM suite completed 173 tests with zero failures/errors and one optional live Cinemeta test skipped. The 22 TorBox pipeline tests include the 100-sibling starvation regression, partial cache recovery, expiry, target cancellation, configuration races and preference validation. The regression verifies 1 requested link plus 99 siblings, no duplicate inventory fetch and accurate pending state for the remaining sibling. A second regression proves that recovering a private result does not hide a previously excluded 2160p release from another configuration.

The [v0.1.2 release workflow](https://github.com/ctf2009/beam/actions/runs/49965049924) passed frontend typecheck/build, JVM checks, Docker packaging and all 10 isolated native smoke checks. These are synthetic/isolated checks; a release build is not evidence of live Stremio playback.
