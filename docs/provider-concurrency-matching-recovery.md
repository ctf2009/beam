# Provider concurrency, matching and link recovery

Implemented on 9 December 2026 for Beam #10, #6 and #7; deployed with the native runtime on 10 December 2026. Both providers passed scripted stream/cache/media-range checks; full user acceptance remains separate. See native-build.md for deployment evidence and rollback.

## Provider request execution

`ProviderExecution` replaces whole-request striped locks. Each provider owns its executor: Premiumize permits four distinct resolutions, TorBox two. Up to 64 distinct jobs per provider are admitted; the rest return BUSY. The 45-second deadline starts at job creation and includes queue time. Premiumize still limits directdl calls globally to four and retains its 30-second file-stage deadline.

Identical work is shared using provider, owner, configuration ID/revision, media type, full video ID and discovery revision. Credentials and private links are never shared across these scopes. The first request owns upstream traces. Followers record their own duration/result and COALESCED_PROVIDER_REQUESTS. Cancellation of one waiter does not cancel remaining waiters. Last-waiter departure interrupts unfinished work; failures and completed entries are removed so retries can run.

TorBox uses exact account-credential-digest plus hash locks only around inventory reconciliation/attachment. No striped collisions or full-configuration serialization. Account inventory is checked before `add_only_if_cached=true` attachment; no queued or uncached transfer is enabled. Account mappings remain private and encrypted. The lock serializes reconciliation, but an ambiguous upstream timeout still relies on the next authoritative account lookup/conflict response; it is not a distributed lock across multiple Beam processes.

New stages: `beam.provider.resolve`, `beam.provider.queue`; search history adds COALESCED_PROVIDER_REQUESTS and QUEUED_PROVIDER_REQUESTS. Existing root request counters are preserved. No URL, key or user ID becomes a metrics label.

## Matching module

The `dev.beam.matching` package owns movie, episode and season-pack validation, filename grammar and matching models. Providers call `releaseDecision(expectedContent, torrentCandidate)` and `matchFiles(expectedContent, torrentCandidate, torrentFiles)`.

`MatchReport` has matchedFiles, releaseRejection, inventoryRejection and rejectedFiles (input index and finite reason). Explicit outcomes include INVALID_INFOHASH, DIFFERENT_IMDB_ID, PREDATES_SERIES, RELEASE_NOT_MATCHED, INVALID_FILE_COUNT, DUPLICATE_FILE_PATH, INVALID_FILE_SIZE, NON_VIDEO and FILE_NOT_SELECTED. The last reason is intentionally broad: the existing selector cannot always distinguish ambiguity from another file mismatch. Do not claim more detailed evidence than the selector supplies. Counts appear under MATCH_<reason> in history and beam.matching.rejections in metrics. No raw filenames or links are emitted as labels.

Matching algorithms and cache versions remain unchanged. Model relocation does not add type metadata to persisted JSON.

## Link freshness and recovery

Keep the deployed Premiumize TTL at 57,600 seconds (16 hours); the application default remains 3,600 seconds. The adapter supplies this policy for all its configurations. TorBox remains independently configured at 1,800 seconds. A hit never extends expiry. Expired/version-incompatible private rows are misses before the periodic cleanup runs. Fresh links are obtained through the normal cached-only provider workflow, reusing shared torrent facts when available.

A user's configuration action **Refresh cached links** sends:

```http
POST /api/configurations/CONFIGURATION_ID/refresh-streams
Cookie: EXAMPLE_SESSION
X-CSRF-TOKEN: EXAMPLE_TOKEN

204 No Content
```

USER authentication, ownership, CSRF and rate limiting apply. The operation increments the configuration revision and audits STREAM_LINKS_REFRESH_REQUESTED. It preserves credentials, preferences, ID and install URL. Private links and TorBox account mappings with the old revision become unusable; shared metadata/indexer/torrent data and other configurations are unaffected. Old in-flight work cannot write a compatible stale entry. Reopen the title in Stremio to request new streams.

Media is played directly from the provider. Beam cannot detect or retry a downstream 403 once it has returned the stream response. The user action covers early invalidation; TTL expiry is handled automatically on the next request. Normal cache hits do not issue CDN probes. Shared torrent references that have disappeared from the provider do not currently trigger an alternate discovery search automatically.

## Follow-up: idiomatic Kotlin review

Requested 9 December 2026. Review null handling, scope functions, collection operations, naming and control flow in a separate behaviour-preserving pass. Prefer readable Kotlin over mechanical conversion of every conditional to `let`. Preserve observable cache hit/miss reporting, exception handling, cancellation, ownership and TTL semantics. This is deferred work, not part of the native-build compatibility changes.

## Verification evidence

147 tests: 146 passed, one optional live test skipped. Frontend typecheck/build and packaged build passed. Tests cover distinct work overlap, identity/revision isolation, coalescing, cancellation, retries, bounded admission, exact-key lock collisions, concurrent TorBox attachment, matching reports, CSRF/ownership, fixed 16-hour expiry, refresh and isolation from other configurations.

Read-only live probe on 9 December: 22 unique Premiumize URLs in six stored entries returned 403 twice. Three entries used old 48-hour versions (known ages about 25 and 42 hours); three used retired 365-day versions with unknown creation time. All are incompatible with the deployed 16-hour policy. This does not establish a failure within 16 hours or an exact universal URL lifetime. Redacted evidence: `.local/probes/premiumize-cache-health-20261209.json`. No live cache entries were deleted. Deployment, UI acceptance and real upstream concurrency performance remain pending.
