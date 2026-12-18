# Prowlarr connection and indexer setup

Reference settings observed on 13 December 2026, with Nyaa added on 18 December. Request behaviour describes Beam v0.1.3. Reading settings does not prove every indexer is reachable today or that any title is cached by a provider.

Beam uses one administrator-managed Prowlarr connection shared by all users. Supply its reachable base URL and generated API key. Existing Prowlarr installations are supported. The key is encrypted in Beam and is separate from the user's Beam addon key and Premiumize/TorBox credentials.

## Reference indexers

These settings reproduce the reference configuration, not a ranking or a coverage guarantee. IDs belong to each Prowlarr database; select definitions by name and use your own assigned IDs.

| Indexer | Enabled | Saved base URL | Query timeout | FlareSolverr tag |
| --- | --- | --- | --- | --- |
| Knaben | Yes | https://knaben.org/ | 20 seconds | None |
| Internet Archive | Yes | https://archive.org/ | 20 seconds | None |
| Uindex | Yes | https://uindex.org/ | 20 seconds | `beam-flaresolverr` |
| EZTV | Yes | https://eztv.wf/ | 20 seconds | `beam-flaresolverr` |
| Nyaa.si | Yes | https://nyaa.si/ | 15 seconds | None |
| The Pirate Bay | No | https://thepiratebay.org/ | Not overridden | None |

1337x is not configured. Earlier statements that EZTV was unavailable or only Knaben and Internet Archive were enabled describe November, not the current setup. Definitions and domains can change: verify each connection on your installation instead of substituting an unverified mirror.

The FlareSolverr proxy points to `http://flaresolverr:8191/`, uses tag `beam-flaresolverr` and has a 45-second request timeout. Only Uindex and EZTV share the tag. See [FlareSolverr](flaresolverr.md).

## Network and setup

Beam needs private access to Prowlarr's API. Stremio does not. Neither Prowlarr nor FlareSolverr needs an internet-facing endpoint. On one Docker network use `http://prowlarr:9696`; for an existing installation use its reachable address and preserve any URL base path. Container `localhost` is not another container or its host.

The repository `compose.yaml` is a JVM/Tailscale example. `compose.release.yaml` starts only native Beam with direct TLS and expects existing Prowlarr. `compose.flaresolverr.yaml` expects external network `beam_default`; adapt the network or put the services in one Compose project. Do not blindly combine these files.

1. Initialise Prowlarr with its own admin credentials and persistent `/config` storage.
2. Add, test and save the desired indexers above.
3. Configure and test the tagged FlareSolverr proxy.
4. Retrieve Prowlarr's generated API key privately from settings.
5. In Beam's admin UI, save the URL/key, enable the connection and initially choose GENERIC.
6. Verify the connection, then test an actual search separately. `CONNECTED` proves a status API response, not discovery or playback.

A loopback host binding such as `127.0.0.1:9696:9696` keeps the Prowlarr UI off the LAN. Use an SSH tunnel or a deliberately restricted management binding. Do not delete persistent volumes during upgrades.

## Current request path

After authentication and configuration ownership checks, the selected provider can reuse usable content/link caches. If discovery is required, `ProwlarrCandidateDiscovery` resolves Cinemeta metadata and plans:

- Movie: one movie query per enabled torrent indexer; an empty normal search can trigger a category-free fallback. A word-internal apostrophe adds a second spelling variant, sequentially within that search.
- Episode: an episode query and a season query, concurrently by default with bounded execution and coalescing of identical searches.
- A verified external anime mapping can add an absolute-number query; see [mapping and independent-indexer flow](discovery-recovery-anime.md).
- Each planned query checks `Indexer Cache` before Prowlarr. Complete non-empty results are stored for six hours. Empty/failed results are not confirmed negative cache entries.

Single-season packs are implemented. Combined-episode files such as `S05E03E04` and multi-season packs remain unsupported. Search results are candidates: Beam still validates identity, checks provider availability, resolves and validates files, and applies preferences before returning streams.

GENERIC movie queries append the known year. GENERIC series formatting appends season/episode to the metadata title; it does not independently append the series start year. A year may already be in the title. Matching must still prevent same-name programme confusion.

See [requests, payloads and limits](prowlarr-search.md). Relevant source: `CandidateDiscovery.kt`, `DiscoveryExecution.kt`, `Discovery.kt`, `Prowlarr.kt`, `ProviderCaches.kt`, and the matching package.

## Admin API

| Method | Endpoint | Purpose |
| --- | --- | --- |
| GET | `/api/admin/prowlarr` | Read settings and credential-configured flag |
| PUT | `/api/admin/prowlarr` | Save URL, key, enabled state and mode |
| POST | `/api/admin/prowlarr/verify` | Check saved connection through Prowlarr status |

All require admin authentication; mutations require CSRF and recent identity confirmation. Saving and verifying are separate. Omit `apiKey` to retain it; empty keys are invalid. Responses never return it.

```json
{
  "baseUrl": "http://prowlarr:9696",
  "apiKey": "EXAMPLE_PROWLARR_API_KEY",
  "enabled": true,
  "mode": "GENERIC"
}
```

Changing indexers directly in Prowlarr does not invalidate Beam caches. Use Beam's admin cache controls deliberately when comparing changes. Saving Beam's connection increments its revision; a Prowlarr UI change alone does not.

## Evidence boundaries

Historical searches on 29 November returned three and later 103 Big Buck Bunny releases despite `limit=5`. These are separate observations, not expected counts. On 2 December, a Grand Tour query found year-qualified Uindex releases, while EZTV returned a different programme. A green connection test is not correct-content acceptance.

The 13 December inspection read settings only; it performed no fresh indexer search or media playback. Beam does not implement per-indexer partial-result deadlines. Shortening an aggregate HTTP timeout does not recover results from whichever indexer finished first.

References: [Prowlarr API](https://prowlarr.com/docs/api/), [container documentation](https://docs.linuxserver.io/images/docker-prowlarr/), [current limitations](limitations.md).
