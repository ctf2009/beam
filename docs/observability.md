# Metrics and request traces

Implemented locally on 29 November 2026. Sign in as admin, open **Metrics and request
traces**, click **Refresh metrics and traces**, then expand a request. Try another
title in Stremio and refresh. Only new requests are recorded; earlier delays cannot
be explained retrospectively. BookStack: https://bookstack.example-tailnet.ts.net/link/457

```text
beam.stream                         stream controller operation
  beam.auth                         key/onboarding/configuration access
  beam.metadata.resolve             lookup/refresh/mapping, cache HIT or MISS
    beam.cinemeta.http              only on an actual Cinemeta HTTP call
  beam.discovery                    orchestration/mapping/discovery outcome
    beam.prowlarr.http              only on an actual Prowlarr HTTP call
  beam.premiumize.cache              movie provider availability check
  beam.premiumize.directdl           movie file/link resolution (may run concurrently)
```

A span measures a stage; parents include children, so do not sum every duration.
Root time excludes response serialization, Tailscale transit and Stremio rendering.
`X-Beam-Trace-Id` correlates an addon response with the viewer. Standalone Prowlarr
verification creates an HTTP root span. No per-indexer, SQL or cache-lock spans exist.
A long Prowlarr span identifies the boundary; consult Prowlarr history/health to identify
the indexer. Metadata MISS includes failed/retry-suppressed resolution, not just fetches.

## Metrics and access

- `beam.stage.duration`: timers by fixed stage and allowlisted outcome. Count/mean
  since restart, recent maximum and approximate rolling p95. UI units are milliseconds;
  Actuator specifies its baseUnit. Rolling values can return zero after expiry.
- `beam.metadata.requests`: HIT/MISS counters since restart.
- Attributes: outcome, cache result, candidate count/mode and outbound HTTP status.
  Candidate counts remain before matching, filtering and provider checks.
- Movie root spans additionally record `beam.movie.*` counts: candidates, missing_hash,
  release_rejected, eligible_hashes, provider_cached, files_requested, file_rejected,
  provider_failed, validated_files, preference_filtered, duplicate_or_capped and returned.
  These describe stages, not exact regex rejection reasons. A successful directdl span
  adds `beam.file.validation=ACCEPTED|REJECTED`. No filenames or links are recorded.
  Private cache hits bypass these stages, so they do not repeat these counts.
- Actuator also exposes available JVM/process/connection-pool metrics.

Full admin session including MFA required:

```text
GET /api/admin/telemetry
GET /actuator/metrics
GET /actuator/metrics/beam.stage.duration
GET /actuator/metrics/beam.metadata.requests
```

These read-only routes need no CSRF header. Anonymous and ordinary users are denied;
addon keys do not grant access. Only Actuator metrics are exposed, no env/config/heap
endpoints. No extra port or public collector was added.

## Retention and privacy

OpenTelemetry explicit spans are sampled locally at 100%. A bounded exporter retains
at most 1,000 completed spans for up to 30 minutes, pruned on export/read. The UI shows
the latest 30 root spans. Eviction can leave partial older traces; active spans appear
only at completion. Restart clears both traces and metrics. There is no persistent
store, OTLP export or Grafana/Tempo/Jaeger stack in this iteration.

No URLs, query text, titles, IMDb IDs, user/configuration IDs, headers, bodies, keys,
provider secrets or exception messages/stacks are attached to explicit spans. Automatic
HTTP server observations are disabled. No Java agent is installed. Labels are finite;
incoming trace/baggage headers are not trusted or propagated. A future collector can
reuse the explicit instrumentation.

## Historical evidence — initial telemetry deployment, 29 November 2026

At that checkpoint, 41 backend tests passed including live Cinemeta, plus frontend typecheck/build. Tests
cover parentage, concurrent isolation, retention, exception-text exclusion, outbound
HTTP spans without URLs/headers, admin-only APIs and disabled automatic HTTP metrics.
Scripted deployed addon probes returned 200 with distinct trace IDs and metadata HIT;
episode/movie diagnostic candidate counts were 8/2 (volatile). Probe elapsed times were about
1.2/1.7 seconds, not an inspected admin-view stage breakdown. Anonymous live telemetry
and metrics requests returned 401. Later screenshots and user feedback confirmed the
admin metrics display; current movie build evidence is in verification.md.

Jar SHA-256: `dc86e22e782a02ee48b1640d0ccb60995a64c8b0c1326aa38d1676bb73d46696`.
Only app recreated; old jar retained under ignored .local/backups. No schema change.
Container restart count zero after deployment.

References: https://opentelemetry.io/docs/languages/java/sdk/ and
https://docs.spring.io/spring-boot/reference/actuator/metrics.html

A private movie-cache HIT skips metadata, discovery and provider stages. A shared torrent
HIT skips metadata/discovery but performs current provider checks and file validation.
Movie headers are X-Beam-Movie-Status and X-Beam-User-Cache. Single episodes use
X-Beam-Series-Status and X-Beam-User-Cache, with stage counts under beam.series.*.
Metadata/discovery-only headers apply when the corresponding playback path is disabled.
