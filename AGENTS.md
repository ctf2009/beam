# Beam

Full HTTP opt-in is implemented locally, not deployed: see docs/http-only.md and compose.http.yaml.
BEAM_ALLOW_INSECURE_HTTP defaults false. Its cookie policy differs deliberately from addon-only
LAN mode; passwords, MFA, CSRF, authorization and storage encryption still apply.

Current runtime: example-host / Proxmox 192.168.1.20, dedicated LXC 123, /opt/beam/compose.yaml.
See docs/example-host-deployment.md. Laptop source remains the build workspace. Laptop Beam containers
are stopped with restart=no and retain the same tailnet identity; never start both runtimes.
Home deployment uses compose.example-host.yaml and the copied database/key/identity/Prowlarr volumes.
The experimental LAN HTTP overlay was removed on 1 December 2026. /opt/beam/.env now
selects compose.yaml only: no Nginx addon container or LAN port 8080 publication.
LAN addon flags default off; dormant source/tests remain. Tailscale HTTPS is unchanged.

Independent project; do not modify Zora or other sibling services.
BookStack design: https://bookstack.example-tailnet.ts.net/books/beam
Accounts/MFA, multiple Premiumize configurations, connectivity, manifests and metadata/discovery exist.
Movies now use cached-only Premiumize checks/directdl, conservative movie validation, filters and
SQLite content caches. Provider adapters supply link TTLs; Premiumize defaults to one hour.
Local Compose temporarily overrides this to 365 days for link-expiry testing. Admin can clear caches.
Shared caches never contain private links. User/configuration link payloads are encrypted at rest.
Local source uses PlaybackService -> StreamProvider; PremiumizeStreamProvider owns its API sequence
and Torrent/User Torrent Cache access. CandidateDiscovery, ContentMatcher and StreamPresentation
separate discovery, matching and presentation. See docs/provider-architecture.md.
Provider refactor and bounded Cinemeta redirects are deployed locally; see docs/verification.md.
Single-episode playback uses SingleEpisodeValidation.
Reject season releases, combined episodes and multiple main videos; season-pack playback is deferred.
Movie cache versions remain compatible. Series cache keys include the full episode ID.
Never create provider transfers or fall back to fetching uncached content.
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
