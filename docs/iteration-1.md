# Iteration 1: accounts, configurations and installation
Historical foundation scope agreed 29 November 2026. Current movies use the [implemented playback pipeline](movie-playback.md), confirmed in Stremio on 30 November.
- Basic React/TypeScript UI; Kotlin/Spring Boot/Security; SQLite WAL on local disk.
- One server-bootstrapped admin, mandatory TOTP for admin and users, admin-only user creation, temporary-password recovery and MFA reset, server-command admin MFA reset.
- User Beam key generated on account creation; user rotation invalidates previous key immediately.
- Multiple Premiumize configurations per user from the start: name, provider key, maximum file size, excluded source categories.
- Save/edit/delete owned configurations; reopen to copy current installation URL. Secrets never returned in configuration JSON.
- Explicit Premiumize connectivity check through account/info, never transfer/create.
- Per-configuration manifests; empty streams by default, diagnostic externalUrl entry in local mock mode. Follow-on work now resolves and caches Cinemeta title/episode metadata, appending a label to the mock description. That was the original diagnostic baseline; movie discovery, provider checks and playback are now implemented. See [metadata](metadata.md).
- One HTTPS origin, cookie sessions and CSRF for UI; separate URL-key authentication and permissive non-credentialed CORS for addon GETs.
- Native compilation is a later verification gate, not a prerequisite to this first JVM iteration.

Primary Docker configuration URL: https://beam.example-tailnet.ts.net/addon/{beamKey}/{configurationId}/manifest.json
Install deep link: stremio://beam.example-tailnet.ts.net/addon/{beamKey}/{configurationId}/manifest.json
Keys in URLs are bearer credentials. Do not log these paths. Never embed the Premiumize key. Every addon request validates key and ownership against current DB state before responding; no shared cache bypass.
Unique manifest id per configuration: org.beam.config.{configurationId}. Stable through key rotation so client behaviour can be tested without changing identity.

Implementation defaults (reviewable): bootstrap via local command; 24-hour temporary passwords; 10-minute partial sessions; 30-minute idle / 12-hour full sessions; five-minute recent reauthentication for sensitive actions; admin recovery invalidates browser sessions and suspends addon access until required setup is complete. Normal password changes preserve addon key. Keys remain stable through recovery. These are recorded technical defaults, not new product requirements.
SQLite one writer, WAL, foreign keys, busy timeout, short transactions. No HTTP calls or password hashing under a write transaction.
Provider abstraction: Provider.id and checkConnection(secret). Premiumize only. Fixed HTTPS upstream URL; redirects disabled, bounded response/time. Never expose raw upstream errors.
SQLite secrets encrypted with AES-GCM and external file key; passwords Argon2id; random Beam keys digest-verified and encrypted for later URL retrieval. Protect data directory and master key; backups must include both securely.

Chris confirmed Premiumize account connectivity and one Stremio installation; a diagnostic entry
was directly observed in Windows Stremio. See verification.md for remaining acceptance.
The size limit applies to the selected playable episode/movie file, never the whole season pack.
One admin-managed Prowlarr connection is shared by all users, with no per-user indexer grants.
SearchSource and shared admin-managed connection settings are implemented. See prowlarr.md.
