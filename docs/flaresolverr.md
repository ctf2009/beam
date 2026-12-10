# FlareSolverr trial — 2 December 2026

## Does every request go through it?

No. For a saved indexer, Prowlarr selects this helper only when indexer/proxy tags match.
It tries the normal indexer HTTP request first. Only a detected Cloudflare challenge causes
a solver request. Prowlarr then retries the original request with the returned cookies and
user-agent; the helper is not an always-on relay for every page. The user-agent is cached by
host, but another challenge can require another solve. Explicit proxy connection tests also
call the helper directly, independently of this normal search flow.

Only Uindex and EZTV carry the matching tag. Knaben and Internet Archive are untagged;
TPB is disabled. Beam's API, Cinemeta, Premiumize API calls and video playback do not use
FlareSolverr. It does not replace Beam's TLS endpoint or fix arbitrary DNS/TLS failures.

Canonical documentation: https://bookstack.example-tailnet.ts.net/link/459

## Installation and evidence

Installed on the existing Beam reference container without recreating Beam, Tailscale or Prowlarr.
Run independently: `docker compose -f /opt/beam/compose.flaresolverr.yaml up -d`.
Project `beam-helper`, external Docker network `beam_default`, no host port publication.
Prowlarr connects to `http://flaresolverr:8191/`. Memory limit 768 MiB; observed active usage
about 289 MiB; no OOM or restart at verification. Browser challenges add latency.

Prowlarr proxy ID 1 uses tag `beam-flaresolverr` (ID 1), a 45-second solver timeout,
and applies only to matching tagged indexers. Added and tested:

- Uindex, ID 4, https://uindex.org/: enabled, test passed.
- EZTV, ID 5, https://eztv.wf/: enabled, test passed.

Both use a 20-second indexer query timeout and prefer magnet URLs. Existing Internet Archive,
and Knaben remain enabled and untagged. TPB was subsequently disabled at the user's request;
Uindex and EZTV remain enabled. 1337x was not added.

Direct Prowlarr search `The Grand Tour 2026 S01E03`, category 5000:

- Uindex returned five year-qualified candidates: 1080p WEB H264-CAKES,
  1080p HEVC x265-MeGusta, 1080p AV1 10bit-MeGusta, 720p HEVC x265-MeGusta,
  and 1080p WEBRip 6CH x265 HEVC-PSA.
- EZTV returned six results, all for the different programme The Grand-ish Tour.

This verifies connectivity and discovery, not Premiumize availability or playback.
Beam's existing content/private caches were not cleared, and its new local validator was
not deployed. Changes to Prowlarr's indexer list do not automatically invalidate Beam caches.

To stop the helper: `docker compose -f /opt/beam/compose.flaresolverr.yaml down`.
Disable the tagged indexers if stopping it; otherwise their Cloudflare challenges will fail.
The helper uses the upstream latest image tag for this trial; pin a tested digest for a
repeatable deployment. No public endpoint or new proxy for Beam itself was introduced.
