# Bounded hash resolution and Fast results priority

Released in [v0.1.7](https://github.com/ctf2009/beam/releases/tag/v0.1.7), source `ac12cd3`. JVM, frontend and isolated native acceptance passed. These checks do not establish compatibility with every client or upstream service.

![Discovery and Premiumize priority flow](diagrams/discovery-priority.png)

Prowlarr results can contain a download link instead of an infohash. Resolve up to twenty such links using two request-owned workers, subject to the existing global two-call semaphore. Publish completed hashes immediately on the owner thread while retaining original candidate order. From v0.1.8, the per-call HTTP timeout is six seconds to allow Prowlarr request pacing and network overhead. Preserve the six-hour successful identity cache, eight-second discovery group budget, origin validation and cancellation/join behaviour. A longer per-call allowance does not extend the group deadline. Failures remain incomplete discovery, never definitive absence.

Premiumize retains four global file calls. In opt-in Fast results mode, release-name hints compatible with source/resolution preferences come first. Higher resolutions lead; each quality receives up to the configured per-resolution cap per round. Ties preserve discovery order. Unknown/conflicting hints and excluded-looking releases are deprioritised, never removed by this ranking step. Package size is not used as episode size. Final file identity validation, filters, deduplication and caps remain authoritative. Full-results ordering is unchanged.

Fast results stops only after enough validated requested-video streams exist. Raw candidates, hashes and pack siblings do not meet the target. Incomplete fast assemblies remain private; no shared preference-specific assembly is written.

## Verification

Test overlapping identity requests, completion before a slow predecessor, stable final ordering, a two-call global maximum across batches, cancellation and worker joining, retained earlier progress, failed identity retries, preference ordering, cap-aware quality diversity, and unchanged full mode. Run JVM/frontend and native acceptance before release; record real resolution measurements separately from fixture tests.

The release passed 223 JVM tests with zero failures and one skipped, frontend
typecheck/build, and isolated native persistence/security/TLS/identity-resolution
checks. The release workflow verifies that the packaged binary matches the tested executable.

Slow indexers or identity lookups can still consume the entire eight-second
discovery budget. Parallel resolution does not guarantee a shorter response;
cache warming and changing upstream results must be separated from concurrency
effects when measuring performance. Fast results remains opt-in and does not
shorten discovery or the initial provider availability check.

## Search slots and identity slots

Independent indexers share four HTTP search slots by default (configurable from one
to eight). A slot covers a Prowlarr search HTTP call, including its response body.
Release it before parsing candidates or resolving download links. Directory HTTP
requests share the same limit; per-indexer cache hits do not acquire a search slot.
Each title variant or category fallback acquires its own permit.

Missing-hash resolution has its own two-call global limit. A slow detail page must
not prevent another indexer from starting its search. Both stages remain owned by
the same eight-second discovery group: cancellation interrupts queued and active
work, joins identity workers and retains completed progress. Failed or incomplete
results are not cached as a complete discovery response.

Search history queue time is cumulative time waiting for search admission within
that indexer's attempt sequence; it does not include waiting for identity slots.
Attempts contain snapshots of this cumulative value, so do not add them together.
The regression test uses one search slot and two indexers with stalled identity
lookups: both searches must run and both inline hashes must survive the deadline.
