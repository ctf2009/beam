# Single-episode playback

Scope: the baseline below describes deployed individual-episode playback. The local source now has a tested season-pack extension, deployed on 2 December 2026. See [season-pack flow](flow-season-pack.html) for examples, rules and limits. Local series cache compatibility is `series-pack-v1`; the deployed baseline uses `single-episode-v3`. Clairic remains unimplemented.

Local correction on 2 December: episode-title conflicts are now checked and series cache
versions advance to `single-episode-v3`. This change was deployed to example-host on 2 December 2026.
See [series identity validation](series-identity-validation.md) for the Grand Tour regression
and the outstanding policy for names without year or episode title.

Implemented 1 December 2026; enabled by default with `beam.series.enabled=true`.
`BEAM_SERIES_ENABLED=false` restores the diagnostic path for series. Season packs are excluded.

Stremio requests `GET /addon/BEAM_API_KEY/CONFIGURATION_ID/stream/series/tt0944947:1:2.json`.
Authentication and ownership are checked before the provider-backed `PlaybackService` pipeline (deployed locally) runs.
No request body. The response is a Stremio `streams` array with playable URLs, readable series/episode
descriptions, resolution/source/codec/size and filename/video-size hints.

The pipeline shares movie concurrency limits: up to 100 eligible hashes in the cache check,
up to 20 cached candidates resolved, four provider calls in flight globally, 30-second resolution
deadline. No season search, pack expansion, transfers or uncached-download fallback occurs.

## Cache flow

1. `User Torrent Cache`: `beam:user-torrent:USER_ID:CONFIG_ID:series:tt0944947:1:2`.
   Encrypted filtered streams; a valid hit returns immediately. Premiumize's provider-wide local
   expiry-test TTL is 365 days; application default is one hour. Preference/credential changes invalidate it.
2. `Torrent Cache`: `beam:torrent:series:tt0944947:1:2`, 24 hours. Contains title, requested episode,
   and validated candidates (hash, release title, path, size, technical facts). No private URLs.
   A hit skips metadata/discovery but still resolves current-user cached links and filters them.
3. `IMDb Metadata Cache`: require both a fresh series parent and the exact requested episode.
   If required, one Cinemeta series call populates parent and episode rows. Missing episode stops resolution.
4. `Indexer Cache`: e.g. `beam:indexer:prowlarr:series:game%20of%20thrones%20s01e02:5000:100`,
   six hours. On a miss use the configured generic/structured Prowlarr strategy. No pack search.

Shared/indexer series entries use version `single-episode-v3:PROWLARR_REVISION`; private entries use
`streams-v4:single-episode-v3:PROWLARR_REVISION:CONFIG_REVISION:PROVIDER_TTL`.
Movie keys/versions are unchanged. Empty results and incomplete upstream work are not cached as final
content/private entries. Successfully rejected files do not prevent valid candidates being cached.
All existing admin cache-clear buttons cover both movie and episode entries.

## Matching and filtering

- Release must begin with the normalized exact series title, optionally its known start year, followed
  by the requested season/episode marker. Supported forms include `S01E02`, `S1E2` and `1x02`.
- Only season 0â€“9999 and episode 1â€“9999 can resolve. Unsupported numbering yields no playable result.
- Reject season-only/pack/complete/collection releases, combined episodes, wrong series/year/season/episode,
  and conflicting numbering. No fuzzy title or absolute/date-number matching.
- Provider response must contain exactly one main MKV/MP4/M4V/WebM after excluding samples/extras/trailers/
  featurettes and non-video files. Count videos before size/identity validation; an unknown second video
  still rejects the candidate. Raw array length of one is not sufficient.
- The selected file must independently carry the full series title and exact episode marker, have a positive
  size and a valid path. Reject explicit pack/season directories or conflicting episode directory evidence.
  Abbreviated movie-filename fallback is not enabled for episodes.
- Reject conflicting file/release resolution, source or codec. Missing file facts inherit release facts.
- Apply max size to the selected episode, source/resolution exclusions, normalized filename/size/facts
  deduplication and per-resolution limits exactly as for movies. Larger valid files stay in shared cache.

`SingleEpisodeValidation` reuses `BasicFilenameParser` and `StrictEpisodeValidator`. The more general
`EpisodeFileSelector` remains available for future pack work; it does not enable pack playback here.
Provider encapsulation is implemented and deployed locally. PremiumizeStreamProvider owns
cache checks and API calls; see [architecture](provider-architecture.md). `cached_at` remains deferred.

## Diagnostics and acceptance

Responses expose `X-Beam-Series-Status`, `X-Beam-User-Cache` and `X-Beam-Trace-Id`.
Series trace counts use `beam.series.*`; movie counts retain `beam.movie.*`.
See [BookStack walkthrough](https://bookstack.example-tailnet.ts.net/link/468) for requests, payloads and a
rendered sequence diagram, and [verification](verification.md) for live evidence and its limits.
