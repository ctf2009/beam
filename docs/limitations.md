# Current limitations

Updated for v0.1.7, 2 January 2027. The operator has confirmed real playback on earlier native home deployments. This does not establish compatibility with every title or platform, or natural playback acceptance of every subsequent release.

| Area | Current limitation | Next investigation |
| --- | --- | --- |
| Combined episodes | Files such as S05E03E04 are rejected. Separate episode files in single-season packs work. | Verified episode membership, fallback policy and clear labels. |
| Alternative titles | Strict matching can reject the Marvels prefix on Spidey. | Verified aliases tied to the same series identity. |
| Numbering | Catalogues can count stories separately from paired broadcasts. Digits alone do not prove identity. | Explicit evidence or reviewed mappings; retain conservative rejection. |
| Packs | Multi-season packs and ambiguous duplicate main files are excluded. | Broaden supported cases with regression examples. |
| TorBox latency | Account reconciliation, inventory and link requests require more steps. One episode probe took 8.3 seconds versus Premiumize's 3.5 seconds; repeat private-cache hits were about 1 ms. The operator also observes faster Premiumize resolution. | Bounded concurrency, direct fresh account-list-row reuse, partial private recovery and opt-in Fast results shipped in v0.1.2. Request-local account-list scans are shared across candidates; cross-request inventory caching remains unimplemented; representative performance and expiry acceptance remain open. See [execution details](torbox-performance.md). These timings are earlier observations, not general benchmarks. |
| Discovery | Configured indexers, challenges and timeouts determine coverage and cold latency. | Enabled torrent indexers are queried independently, retaining partial results within an eight-second query group budget. From v0.1.7, missing hashes resolve with two workers under a global two-call limit; twenty references are admitted per response. Slow sources can still consume the full budget. Native compilation does not remove network delays. |
| Premiumize latency | Upstream cache checks and per-hash file calls vary with service/network conditions. Fast results can omit a slower, better-quality release. | Retain four global file calls. Opt-in Fast results prioritizes cached candidates using quality hints, then stops after enough validated requested-video streams. It cannot skip discovery or the initial availability check. See [limits and cache policy](premiumize-fast-results.md). |
| Link expiry | Home Premiumize TTL is 16 hours; source default is one hour. TorBox defaults to 30 minutes; the recorded home trial is 16 hours. Neither is a provider guarantee. | Continue expiry observations; refresh cached links when needed. |
| Providers | One provider per configuration/addon. | Aggregation, automatic provider fallback and Usenet remain unimplemented. |
| Metadata | Cinemeta is implemented. | TMDB remains deferred. |
| Native | Linux amd64 validated; executable requires compatible libc/libz. Some JVM GC notification metrics are unavailable. | Validate other architectures and meaningful native runtime metrics. |
| Distribution | Initial packages are prereleases distributed through GitHub Releases. | Only Linux amd64 packages are supplied initially; registry publishing remains deferred. |
| HTTPS | Tested network Stremio installations require trusted HTTPS. | Keep private DNS/DNS-01, tailnet and proxy instructions clear. |

Spidey incident: Stremio requested `tt10862280:5:4`, Kitty Cat Chaos. Eight candidates were rejected before provider checks. A release labelled S05E03E04 also used an alternative title. Its files, availability and numbering correspondence remain unverified. Support would require verified episode membership, a fallback policy and clear combined-episode labels. It is not implemented.

Version 0.1.3 discovery/anime changes: see [Discovery recovery and anime identity](discovery-recovery-anime.md). The implementation adds a bounded movie category fallback and source-corroborated absolute-number matching. It does not add Kitsu request IDs, universal anime coverage or multi-season/combined-file support.
