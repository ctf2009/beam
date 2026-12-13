# FlareSolverr routing and reference setup

Configuration rechecked through the live Prowlarr API on 13 December 2026. Uindex and EZTV remain enabled with the matching tag; Knaben and Internet Archive remain enabled without it. TPB is disabled and 1337x is absent. This was a settings inspection, not a new search or playback test.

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

See [Prowlarr setup](prowlarr.md) and [current search flow](prowlarr-search.md).

## Reference installation

Installed on the existing Beam reference container without recreating Beam, Tailscale or Prowlarr.
Run independently: `docker compose -f /opt/beam/compose.flaresolverr.yaml up -d`.
Project `beam-helper`, external Docker network `beam_default`, no host port publication.
Prowlarr connects to `http://flaresolverr:8191/`. Memory limit 768 MiB; observed active usage
about 289 MiB; no OOM or restart at verification. Browser challenges add latency.

Prowlarr proxy ID 1 uses tag `beam-flaresolverr` (ID 1), a 45-second solver timeout,
and applies only to matching tagged indexers. Originally added and tested on 2 December; their enabled/tag settings were rechecked on 13 December:

- Uindex, ID 4, https://uindex.org/: enabled, test passed.
- EZTV, ID 5, https://eztv.wf/: enabled, test passed.

Both use a 20-second indexer query timeout and prefer magnet URLs. Existing Internet Archive,
and Knaben remain enabled and untagged. TPB was subsequently disabled at the user's request;
Uindex and EZTV remain enabled. 1337x was not added.

## Historical search evidence ? 2 December 2026

Direct Prowlarr search `The Grand Tour 2026 S01E03`, category 5000:

- Uindex returned five year-qualified candidates: 1080p WEB H264-CAKES,
  1080p HEVC x265-MeGusta, 1080p AV1 10bit-MeGusta, 720p HEVC x265-MeGusta,
  and 1080p WEBRip 6CH x265 HEVC-PSA.
- EZTV returned six results, all for the different programme The Grand-ish Tour.

This verifies connectivity and discovery, not Premiumize availability or playback.
At that historical test, Beam's content/private caches were not cleared and the then-new validator had not yet been deployed. That is not a statement about the current release: movies, episodes and single-season packs are now implemented. Changes to Prowlarr's indexer list still do not automatically invalidate Beam caches.

To stop the helper: `docker compose -f /opt/beam/compose.flaresolverr.yaml down`.
Disable the tagged indexers if stopping it; otherwise their Cloudflare challenges will fail.
The helper uses the upstream latest image tag for this trial; pin a tested digest for a
repeatable deployment. No public endpoint or new proxy for Beam itself was introduced.
