# Beam

Direct LAN HTTPS deployed 2 December 2026: https://beam.example.com -> 192.168.1.10:443.
Compose adds compose.direct-tls.yaml; Spring direct-tls PEM bundle listens on 8443.
acme.sh DNS-01 with Cloudflare renews via beam-acme-renew.timer; install callback validates
and publishes files to /opt/beam/tls. Live certificate rotation verified with no restart.
Tailnet Serve proxies TLS over loopback using https+insecure://127.0.0.1:8443; certificate
validation bypass applies only to that local upstream. Both explicit UI origins are allowed;
generated addon URLs use beam.example.com. See docs/direct-tls.md for recovery.

Full HTTP opt-in is implemented locally, not deployed: see docs/http-only.md and compose.http.yaml.
BEAM_ALLOW_INSECURE_HTTP defaults false. Its cookie policy differs deliberately from addon-only
LAN mode; passwords, MFA, CSRF, authorization and storage encryption still apply.

Current runtime: example-host / Proxmox 192.168.1.20, dedicated LXC 123, /opt/beam/compose.yaml.
See docs/example-host-deployment.md. Laptop source remains the build workspace. Laptop Beam containers
are stopped with restart=no and retain the same tailnet identity; never start both runtimes.
Home deployment uses compose.example-host.yaml and the copied database/key/identity/Prowlarr volumes.
The experimental LAN HTTP overlay was removed on 1 December 2026. /opt/beam/.env now
selects compose.yaml:compose.direct-tls.yaml: no Nginx addon container or LAN port 8080 publication.
LAN addon flags default off; dormant source/tests remain. Tailscale HTTPS is unchanged.

Independent project; do not modify Zora or other sibling services.
BookStack design: https://bookstack.example-tailnet.ts.net/books/beam
Accounts/MFA, multiple Premiumize configurations, connectivity, manifests and metadata/discovery exist.
Movies now use cached-only Premiumize checks/directdl, conservative movie validation, filters and
SQLite content caches. Provider adapters supply link TTLs; Premiumize defaults to one hour.
Compose overrides this to 16 hours (57600 seconds) from 8 December 2026 after the link-expiry probe.
The old 365-day experiment ended after stored links returned HTTP 403. Admin can clear caches.
Shared caches never contain private links. User/configuration link payloads are encrypted at rest.
Local source uses PlaybackService -> StreamProvider; PremiumizeStreamProvider owns its API sequence
and Torrent/User Torrent Cache access. CandidateDiscovery, ContentMatcher and StreamPresentation
separate discovery, matching and presentation. See docs/provider-architecture.md.
Provider refactor and bounded Cinemeta redirects are deployed locally; see docs/verification.md.
Single-episode playback uses SingleEpisodeValidation.
Local season-pack extension is implemented, tested and deployed on 2 December 2026. SeasonPackValidation accepts
explicit single-season releases and maps validated files to known episodes; combined episodes,
multi-season packs and ambiguous duplicate main files remain rejected. See docs/flow-season-pack.html.
Movie cache versions remain compatible. Series cache keys include the full episode ID.
Never initiate uncached provider transfers or fall back to fetching uncached content.
TorBox may attach already-cached content with add_only_if_cached=true; never enable queued mode.
Keep documentation and actual evidence aligned. Never commit credentials, databases,
encryption keys, certificates, installation URLs or recovery passwords.
Keep UI sessions/CSRF separate from Stremio URL-key authentication. Enforce permissions
and ownership on the server. Use SQLite WAL and short transactions.
Run backend security/integration tests and frontend typecheck/build before reporting done.

Brand is lowercase "beam" in all user-visible text (UI, manifest names, stream labels, MFA issuer).
Frontend (redesigned 1 Dec 2026): white theme with neon wisps, hash-routed views. api.ts (fetch,
CSRF, friendly error messages), context.ts, ui.tsx (shared components), auth.tsx, user.tsx,
admin.tsx; tokens in style.css. Fonts are bundled from npm because CSP allows only 'self'. Never
add inline <style> or external assets. Reauthentication is an on-demand dialog that retries the action.

Observability/concurrency deployed to example-host (7 December 2026): SearchHistory persists
encrypted admin-only playback history with 14-day/10000-entry defaults. DiscoveryExecution
uses bounded coroutines for episode/season searches and public-query coalescing. Premiumize
retains four virtual-thread file workers. See docs/search-history-and-concurrency.html and
Vikunja Beam project 18. The initial 48-hour TTL override was reduced to 16 hours on 8 December 2026. HTTPS, cached media range access
and history persistence across restart passed. Cold discovery hit FlareSolverr challenge
timeouts; production speedup is not yet established. See the documentation for evidence.

TorBox deployed 7 December 2026: separate configurations and manifests; cached torrents only.
TorBoxClient owns HTTP, TorBoxStreamProvider owns account reconciliation/attachment, matching
and selected-file link requests. Shared FileDescriptor inputs do not need URLs. Account IDs
and playback links remain encrypted and user/configuration scoped. Link TTL defaults 1800s;
account mapping TTL 86400s. Live TorBox acceptance awaits user credentials. 129 tests passed,
1 skipped; existing Premiumize cache/media range and both HTTPS origins verified after deployment.
See docs/torbox-provider-design.html and BookStack page 492. No aggregation or Usenet yet.

MFA policy deployed to example-host (8 December 2026): Admin ? Security controls
requireAdminMfa and requireUserMfa independently, both default false including existing databases
without a saved policy. MfaPolicy owns persisted settings and reminder dismissal revisions.
Policy changes revoke affected-role browser sessions; saved factors remain when disabled.
Browser login/reauthentication and addon enrolment checks use this policy. Password changes,
CSRF, ownership and encryption remain required. See docs/mfa-policy.md and BookStack 452?456.

Work from 9 December deployed with native on 10 December 2026: ProviderExecution replaces broad provider locks;
matching classes moved to dev.beam.matching with explicit MatchReport outcomes. Configuration
POST refresh-streams invalidates private results via revision and preserves shared data/URLs.
146 tests passed, one optional live test skipped. See docs/provider-concurrency-matching-recovery.md.

Native proof 9 December 2026; deployed to example-host on 10 December 2026: Dockerfile.native builds Linux amd64 with GraalVM 25;
JVM builds remain Java 21. Native tooling is opt-in via -PbeamNative=true. Explicit JSON/collection
hints live in NativeSerializationConfiguration. AOT operator CLI keeps a servlet context with
the connector disabled. Native black-box smoke passed without a JVM or external networking;
see docs/native-build.md. Native image beam-native:20261210 is live; releases remain unpublished. Never start the laptop's
old tailnet stack for these tests. Use isolated native/benchmark containers only.

Native runtime uses compose.native.yaml after the direct-TLS overlay, command -Dorg.sqlite.tmpdir=/run/beam-native -Xmx384m; JAVA_TOOL_OPTIONS is cleared. JVM rollback image beam-app:before-native-20261210 and consistent DB/key/config backup are retained in /opt/beam/backups/before-native-20261210. See docs/native-build.md.

Repository preparation 10 December 2026: MIT licence selected by owner. Native playback confirmed by owner; current limitations are in docs/limitations.md and BookStack 516. Portable compose.release.yaml is native-only with direct TLS and separate volumes. GitHub workflows and Dependabot are prepared locally; no remote, public image or release exists yet. Native candidate workflow is manual and does not publish or deploy. Preserve that distinction in README claims.
