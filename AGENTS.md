# beam

Independent Kotlin/Spring Boot + React Stremio addon. Do not modify sibling projects.

## Runtime and security boundaries

Never start an existing deployment or reuse its database, encryption key, certificates or VPN identity for tests. Use isolated project names, loopback ports and disposable storage. Deployment requires user authorization.

Never initiate uncached provider transfers. TorBox may attach cached content with add_only_if_cached=true; never enable queued mode. Keep private credentials and playback URLs encrypted and owner/configuration scoped. Keep shared caches free of credentials and private links. Preserve CSRF, session, MFA policy and server-side ownership checks.

Never commit keys, databases, certificates, credentials or addon installation URLs. Keep examples generic. Do not put personal infrastructure addresses or machine-specific deployment instructions in the repository.

## Architecture

PlaybackService -> StreamProvider. Provider adapters own API sequences and provider-specific caches. CandidateDiscovery, ContentMatcher and StreamPresentation separate discovery, matching and presentation. Matching lives in dev.beam.matching. SQLite uses WAL and short transactions.

Premiumize and TorBox support separate configurations. Cinemeta provides metadata. Single-season packs are implemented; combined episodes, multi-season packs, aggregation and Usenet are not. See docs/limitations.md.

## Builds and verification

JVM builds use Java 21. Native builds use GraalVM 25 and opt-in -PbeamNative=true. Dockerfile.native builds Linux amd64; scripts/test-native.py exercises the real executable with disposable data. Native tooling does not replace JVM tests. Do not assume JAVA_TOOL_OPTIONS configures the native executable.

Run relevant backend tests and frontend typecheck/build for application changes. For docs/packaging-only work, validate affected commands, links and configuration without unnecessarily rebuilding native code. Record implemented, tested, deployed and proposed states separately.

## Repository conventions

Brand is lowercase beam in product text. Frontend uses bundled assets and CSP; no external fonts or inline styles. MIT licence. The GitHub repository is public. Main is protected: use a PR with passing required checks; do not bypass protections. Native packages are distributed through public GitHub Releases. No registry image is published. The manual native workflow validates JVM and native builds before its separate write-scoped job publishes a prerelease; it never deploys.

README order: introduction, why, Stremio HTTPS requirements/options, Native + acme.sh quick start, Docker + acme.sh quick start. Both use direct TLS with automatic PEM reload. Portable examples belong in docs/getting-started-*.md; personal operational history belongs outside the repository.
