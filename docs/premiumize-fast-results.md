# Premiumize latency, fast results and partial caching

Premiumize requires one cache-check request followed by separate `directdl`
requests for cached hashes. Slow provider responses therefore affect both the
initial check and each bounded batch of file lookups. More host RAM does not
remove upstream latency.

The implementation adds the existing opt-in **Fast results** configuration to
Premiumize. The default remains off. In fast mode, at most four candidate tasks
are admitted at a time, subject to the existing service-wide four-call limit.
Completions are consumed as they arrive. Only playable files for the requested
movie or episode count towards the target, after size/source/resolution filters,
deduplication and per-resolution caps. Pack siblings never satisfy the target.
When enough streams are ready, remaining owned work is cancelled and joined;
there is no detached background search. The final response contains at most the
configured target, and can omit a slower, better-quality release.

The normal cache check, cached-only policy and limit of twenty candidate file
lookups are unchanged. Fast results does not shorten discovery or the initial
provider cache check, and it does not retry timed-out upstream calls invisibly.

From v0.1.7, fast mode orders cached candidates before admitting those twenty
lookups. Source/resolution hints compatible with preferences come first, followed
by higher resolutions in rounds of the configured per-resolution cap. Ties retain
discovery order. Unknown, conflicting or excluded-looking hints do not remove
candidates; final file validation and filters remain authoritative. A pack's total
size is not treated as an episode size. Full-results ordering is unchanged. See
the [rendered discovery and priority flow](discovery-priority.md).

Successful complete responses retain the configured private link TTL. A fast
response that meets its target may also retain that TTL because it satisfies
the configured request. Other nonempty partial responses are cached privately
for at most sixty seconds (or the shorter configured link TTL), then retried on
the next request. Empty/error responses are never cached as successful results.
Partial discovery or intentionally unfinished candidate work must not publish
shared `Torrent Cache` assemblies: doing so would hide undiscovered candidates
from later requests or other users. Preference changes still invalidate private
results through the configuration revision.

Search history counts actual file lookups, intentional target completion,
cancelled/unstarted work and short partial-cache writes separately. Repeated
target checks do not inflate filter/deduplication counters. Existing full-mode
pack preparation remains; fast mode caches only the requested episode privately.

Validation: 29 movie/series pipeline tests and 24 TorBox pipeline tests pass,
along with the frontend typecheck/build. Regression coverage includes out-of-order
completion, cancellation and joining, preference filtering and deduplication,
pack siblings not satisfying the requested-episode target, private partial-cache
expiry retrying failed indexers and failed provider calls, configuration changes,
absolute deadline expiry without a cancellation interrupt, and no negative-cache writes. These are local automated tests, not a measured
live provider speed guarantee.
