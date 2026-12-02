# Beam

Hosting example: [private HTTPS with Cloudflare DNS and Meshnet](docs/private-https-example.md).
This is a documented approach, not a deployed configuration.

Optional [full HTTP quick start](docs/http-only.md) is implemented locally, with an explicit opt-in
and persistent insecure-mode warning. HTTPS remains the default; this change is not deployed to example-host.

**Runtime now runs on the example-host, LXC 123**, at https://beam.example-tailnet.ts.net.
The laptop containers are stopped and retain the same tailnet identity: do not start them
alongside the home server. See [deployment and recovery](docs/example-host-deployment.md).

The experimental [LAN addon HTTP access](docs/lan-addon-access.md) was removed from example-host after Windows Stremio rejected its plain HTTP URL.
Stremio access across the home network requires trusted HTTPS; localhost HTTP is for development.

Provider/playback refactor and Cinemeta redirect fix deployed locally on 1 December 2026.
See [provider architecture](docs/provider-architecture.md) for interfaces, cache ownership and migration.

Local Stremio addon. Iteration 1 provides a basic React/TypeScript UI, Kotlin/Spring Boot,
admin-managed users, mandatory authenticator MFA, multiple Premiumize configurations,
account connectivity verification, and installable manifests.
The local Docker setup enables cached movie and single-episode playback.
Beam now resolves Cinemeta title/episode metadata and caches slim parent records plus
episodes keyed by full Stremio video ID. See [metadata reference](docs/metadata.md).
Authenticated stream requests now call Prowlarr after metadata resolution, using a shared
admin-configured connection and generic/structured strategies. Movies now return validated cached
Premiumize streams with per-configuration filters and encrypted private link caching. Single-episode
series playback uses the same pipeline; season packs are excluded. See [episode playback](docs/single-episode-playback.md),
[movie playback](docs/movie-playback.md) and [Prowlarr setup](docs/prowlarr.md).
The admin UI now includes stage metrics and bounded recent OpenTelemetry request traces.
See [observability](docs/observability.md) for usage, access controls and retention.

## Stremio mock integration
The Docker instance is available privately at https://beam.example-tailnet.ts.net.
See [tailnet setup](docs/tailnet.md) for its separate admin/bootstrap commands.
`BEAM_MOCK_STREAMS=true` returns one labelled `beam MOCK — no playback` entry for valid
series requests only when `BEAM_SERIES_ENABLED=false` (and movies only when `BEAM_MOVIES_ENABLED=false`). Selecting the entry opens Beam's UI via `externalUrl`; it is not a video.
The response includes the requested type and video ID for visual confirmation.
Emit description only, never both title and description: Stremio aliases those fields.
The corrected mock was observed in Windows Stremio on 29 November 2026.
Both manifest and stream requests require the current user key and an owned configuration.
Mocks never use provider credentials, perform cache checks or apply size/source filtering.
The application default is false; set the Compose value to false and recreate app to disable.
After updating, reopen a title or episode in Stremio. If the client caches the old response,
restart Stremio or reinstall the configuration using its current URL.

Design: https://bookstack.example-tailnet.ts.net/books/beam
Iteration contract: https://bookstack.example-tailnet.ts.net/link/455
CSRF and encrypted storage: https://bookstack.example-tailnet.ts.net/link/456

## Windows development
Requires JDK 21 and Node.js 22+ (tested here with Node 24).
The Gradle wrapper downloads Gradle and Kotlin; no separate installs are needed.
Open this folder in IntelliJ and select JDK 21 if using the IDE.

```powershell
./scripts/beam.ps1 build
# Optional: generates and trusts a localhost certificate, with a Windows prompt.
# Read docs/local-https.md before choosing to run this.
./scripts/beam.ps1 setup
./scripts/beam.ps1 bootstrap
./scripts/beam.ps1 run
```

Bootstrap prompts for the single admin username/password locally; it cannot create a second admin.
Open https://localhost:8443 and enrol your authenticator. Create a separate user to configure addons.
Admin cannot obtain a Stremio key. Use the UI to enter your own Premiumize key; never paste it into chat.
MFA recovery: `./scripts/beam.ps1 reset-mfa` (local confirmation, existing password remains required).
Tests: `./scripts/beam.ps1 test`.

The helper can find the portable JDK prepared in the sibling workspace's
`_scratch/beam-toolchain/jdk`; otherwise set JAVA_HOME. There are no global PATH changes.
`npm ci` in frontend installs the pinned frontend dependencies; Gradle builds the UI into the jar.

## Storage and security
SQLite WAL is in data/beam.db. Master encryption key is outside data, in .local/secrets/master.key.
Override BEAM_DATA_DIR and BEAM_MASTER_KEY_FILE for other locations; the master key cannot be inside
the database directory. Windows helper restricts directory ACLs; on Linux use a dedicated service
identity and owner-only storage. The encryption key must be backed up securely, separately from the DB.
Passwords: Argon2id. Provider keys/MFA seeds/retrievable Beam keys: AES-256-GCM with record-bound
authenticated context. Beam key lookup: SHA-256 digest of a random 256-bit key. No database-wide encryption.

UI uses Secure HttpOnly session cookies and session-bound CSRF tokens supplied by /api/auth/session.
Only addon GET routes allow wildcard CORS and URL-key authentication. Never enable proxy access logs
containing full addon URLs. Rotate a leaked Beam key in the UI; this invalidates all old installation URLs.

## Scope and evidence
See docs/verification.md for exact tests and remaining live acceptance steps.
The native executable remains a future compatibility/measurement gate. JVM packaging is available now.
No GitHub remote, release or homelab deployment has been created.
