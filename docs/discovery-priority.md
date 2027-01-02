# Bounded hash resolution and Fast results priority

Implemented for 0.1.7. JVM and frontend validation passed; native and deployment acceptance pending.

![Discovery and Premiumize priority flow](diagrams/discovery-priority.png)

Prowlarr results can contain a download link instead of an infohash. Resolve up to twenty such links using two request-owned workers, subject to the existing global two-call semaphore. Publish completed hashes immediately on the owner thread while retaining original candidate order. Preserve the four-second HTTP timeout, six-hour successful identity cache, discovery deadline, origin validation and cancellation/join behaviour. Failures remain incomplete discovery, never definitive absence.

Premiumize retains four global file calls. In opt-in Fast results mode, release-name hints compatible with source/resolution preferences come first. Higher resolutions lead; each quality receives up to the configured per-resolution cap per round. Ties preserve discovery order. Unknown/conflicting hints and excluded-looking releases are deprioritised, never removed by this ranking step. Package size is not used as episode size. Final file identity validation, filters, deduplication and caps remain authoritative. Full-results ordering is unchanged.

Fast results stops only after enough validated requested-video streams exist. Raw candidates, hashes and pack siblings do not meet the target. Incomplete fast assemblies remain private; no shared preference-specific assembly is written.

## Verification

Test overlapping identity requests, completion before a slow predecessor, stable final ordering, a two-call global maximum across batches, cancellation and worker joining, retained earlier progress, failed identity retries, preference ordering, cap-aware quality diversity, and unchanged full mode. Run JVM/frontend and native acceptance before release; record real resolution measurements separately from fixture tests.
