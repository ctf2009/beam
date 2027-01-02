# Current limitations

Updated for v0.1.3, 18 December 2026. The operator has confirmed real playback on the native home deployment. This does not establish compatibility with every title or platform.

| Area | Current limitation | Next investigation |
| --- | --- | --- |
| Combined episodes | Files such as S05E03E04 are rejected. Separate episode files in single-season packs work. | Verified episode membership, fallback policy and clear labels. |
| Alternative titles | Strict matching can reject the Marvels prefix on Spidey. | Verified aliases tied to the same series identity. |
| Numbering | Catalogues can count stories separately from paired broadcasts. Digits alone do not prove identity. | Explicit evidence or reviewed mappings; retain conservative rejection. |
| Packs | Multi-season packs and ambiguous duplicate main files are excluded. | Broaden supported cases with regression examples. |
| TorBox latency | Account reconciliation, inventory and link requests require more steps. One episode probe took 8.3 seconds versus Premiumize's 3.5 seconds; repeat private-cache hits were about 1 ms. The operator also observes faster Premiumize resolution. | Bounded concurrency, direct fresh account-list-row reuse, partial private recovery and opt-in Fast results shipped in v0.1.2. Request-local account-list scans are shared across candidates; cross-request inventory caching remains unimplemented; representative performance and expiry acceptance remain open. See [execution details](torbox-performance.md). These timings are earlier observations, not general benchmarks. |
| Discovery | Configured indexers, challenges and timeouts determine coverage and cold latency. | v0.1.3 queries enabled torrent indexers independently, retaining partial results within an eight-second query group budget. Native compilation does not remove network delays. |
| Link expiry | Home Premiumize TTL is 16 hours; source default is one hour. TorBox defaults to 30 minutes; the recorded home trial is 16 hours. Neither is a provider guarantee. | Continue expiry observations; refresh cached links when needed. |
| Providers | One provider per configuration/addon. | Aggregation, automatic provider fallback and Usenet remain unimplemented. |
| Metadata | Cinemeta is implemented. | TMDB remains deferred. |
| Native | Linux amd64 validated; executable requires compatible libc/libz. Some JVM GC notification metrics are unavailable. | Validate other architectures and meaningful native runtime metrics. |
| Distribution | Initial packages are prereleases distributed through GitHub Releases. | Only Linux amd64 packages are supplied initially; registry publishing remains deferred. |
| HTTPS | Tested network Stremio installations require trusted HTTPS. | Keep private DNS/DNS-01, tailnet and proxy instructions clear. |

Spidey incident: Stremio requested `tt10862280:5:4`, Kitty Cat Chaos. Eight candidates were rejected before provider checks. A release labelled S05E03E04 also used an alternative title. Its files, availability and numbering correspondence remain unverified. Support would require verified episode membership, a fallback policy and clear combined-episode labels. It is not implemented.

Version 0.1.3 discovery/anime changes: see [Discovery recovery and anime identity](discovery-recovery-anime.md). The implementation adds a bounded movie category fallback and source-corroborated absolute-number matching. It does not add Kitsu request IDs, universal anime coverage or multi-season/combined-file support.
