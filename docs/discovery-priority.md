# Bounded hash resolution and Fast results priority

Released in [v0.1.7](https://github.com/ctf2009/beam/releases/tag/v0.1.7), source `ac12cd3`. JVM, frontend and native acceptance passed; deployed endpoint checks passed on 2 January 2027. Natural client playback acceptance remains separate.

![Discovery and Premiumize priority flow](diagrams/discovery-priority.png)

Prowlarr results can contain a download link instead of an infohash. Resolve up to twenty such links using two request-owned workers, subject to the existing global two-call semaphore. Publish completed hashes immediately on the owner thread while retaining original candidate order. Preserve the four-second HTTP timeout, six-hour successful identity cache, discovery deadline, origin validation and cancellation/join behaviour. Failures remain incomplete discovery, never definitive absence.

Premiumize retains four global file calls. In opt-in Fast results mode, release-name hints compatible with source/resolution preferences come first. Higher resolutions lead; each quality receives up to the configured per-resolution cap per round. Ties preserve discovery order. Unknown/conflicting hints and excluded-looking releases are deprioritised, never removed by this ranking step. Package size is not used as episode size. Final file identity validation, filters, deduplication and caps remain authoritative. Full-results ordering is unchanged.

Fast results stops only after enough validated requested-video streams exist. Raw candidates, hashes and pack siblings do not meet the target. Incomplete fast assemblies remain private; no shared preference-specific assembly is written.

## Verification

Test overlapping identity requests, completion before a slow predecessor, stable final ordering, a two-call global maximum across batches, cancellation and worker joining, retained earlier progress, failed identity retries, preference ordering, cap-aware quality diversity, and unchanged full mode. Run JVM/frontend and native acceptance before release; record real resolution measurements separately from fixture tests.

The release passed 223 JVM tests with zero failures and one skipped, frontend
typecheck/build, and isolated native persistence/security/TLS/identity-resolution
checks. The deployed binary hash matched the published executable.

An operational movie probe returned seven Premiumize streams in 10.71 seconds
and nine TorBox streams in 13.71 seconds. Repeats used private caches in 10–20 ms.
Premiumize's availability check took 0.403 seconds and all twenty file calls
succeeded in 0.326–0.917 seconds each. EXT still consumed the eight-second
discovery budget, so this sample does **not** demonstrate a total latency gain
over the preceding 10.46-second Premiumize probe. Cache warming and changing
upstream results also prevent treating those requests as a controlled benchmark.
Fast results was disabled for these probes and remains an operator preference.
