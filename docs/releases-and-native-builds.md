# Release automation and native builds

Release preparation updated 10 December 2026. The GitHub repository is private; no public release is published. Local workflow files now provide JVM checks and manual native candidate packaging, plus Dependabot configuration. Check GitHub Actions for current workflow results. Native is deployed on the home server and the operator confirmed playback; see [native build evidence](native-build.md). Publication remains separate.

## Prepared repository files

- `ci.yml`: read-only PR/push/manual JVM tests, frontend build and JVM container build.
- `native.yml`: manual Linux amd64 native compile, isolated smoke test and downloadable executable/runtime-image candidate archives, checksums and source commit. It grants no package/release write permissions and does not deploy.
- `dependabot.yml`: weekly Gradle, npm, Docker and GitHub Actions updates; no automatic merge.
- `compose.release.yaml` and `.env.release.example`: portable direct-TLS native setup. See [installation instructions](getting-started-https.md).
- MIT licence, contribution guide and [limitations](limitations.md).

The following sections describe the remaining publication target. Version-tag release automation, GHCR publication, provenance attestations and dynamic versioning are still pending; do not mistake the manual candidate workflow for a completed release pipeline. Action revisions are pinned to upstream commit SHAs; Dependabot can propose updates.

Local checks on 10 December: actionlint passed, Dependabot YAML parsed, Compose configuration validated, and the portable native Compose file started on an isolated loopback port with disposable volumes and a test certificate. A CA-verified HTTPS session request returned 200. The test container/volumes/network were removed afterwards. Gradle test/bootJar succeeded with unchanged outputs up-to-date. This does not prove a GitHub-hosted workflow run or public release installation.

Workflow configuration references: [setup-java](https://github.com/actions/setup-java), [Dependabot options](https://docs.github.com/en/code-security/reference/supply-chain-security/dependabot-options-reference). Upstream action tag commit IDs were resolved when preparing these files.

## Artifacts

| Artifact | Purpose | Initial target |
| --- | --- | --- |
| JVM Docker image | Reliable default while native compatibility is established | Linux amd64 |
| Native executable archive | Run without Java or Docker | Linux amd64, documented libc baseline |
| Native Docker image | Container packaging of that executable | Linux amd64 |
| Executable JAR | Java 21 fallback | Supported Java 21 environments |

A GraalVM native image is an executable, not a Docker image. Native does not imply fully static linking. Add arm64 after actual build/runtime validation. Proposed immutable image tags are VERSION-jvm and VERSION-native; keep the default explicit. Publish checksums, source commit and provenance.

## GitHub Actions design

1. PR checks: pinned Node/JDK, npm ci, frontend typecheck/build, backend tests, JAR packaging and isolated container smoke test. No production credentials or databases.
2. Native feasibility: GraalVM Native Build Tools plus Spring AOT, Linux compilation and executable tests. Initially manual, then required for native releases.
3. Version tags: validate version, run required checks, build artifacts once, test those exact artifacts, then publish GitHub release assets and GHCR images.
4. Read-only permissions for checks; package/release write only for publication jobs. Pin Actions to reviewed SHAs. Never execute untrusted PR code with publishing credentials.

Gradle and Dockerfile currently hardcode 0.1.0. Introduce one release-version input and a stable JAR packaging path. Failed native gates must leave native unpublished, not silently substitute a JVM build. Keep existing undeployed local work separate from release acceptance.

## Native compatibility gates

- Web startup and bundled frontend assets.
- Admin bootstrap and MFA recovery CLI: these start Spring with a different web application type and need explicit AOT validation.
- SQLite initialization, WAL, migrations, persistence and native-library extraction/loading.
- Argon2, AES-GCM, TOTP, sessions, CSRF and ownership checks.
- Jackson/Kotlin API and internal cache serialization; targeted reflection/resource hints where required.
- Both provider adapters, outbound HTTPS, redirects, coroutine/virtual-thread cancellation and deadlines using fixtures.
- Direct TLS, certificate reload without restart, proxy termination and runtime profile differences. Spring AOT fixes the bean graph at build time.
- Non-root executable/container operation, writable storage paths and CA trust.

Build on an isolated Linux runner, not the live home server. Measure startup, resident memory, build time and warm latency against the same JVM build. Native compilation cannot shorten external Prowlarr/provider delays. Keep the JVM fallback until native passes the functional gates. Live provider acceptance remains outside public CI.

## Dependabot

Weekly updates: Gradle at /, npm at /frontend, Docker at /, GitHub Actions at /. Keep major updates separate; group compatible minor/patch changes. Review Kotlin/plugin alignment and Spring dependency-management changes together. Update npm lockfiles.

Enable repository security alerts/updates separately. Dependabot configuration alone does not enable every security setting or guarantee detection of every transitive vulnerability. No initial auto-merge or automatic deployment; updates must pass CI.

## First-run release bundle

Ship compose.release.yaml, an example environment file and a generic HTTPS guide. Pull a versioned image, persist database and separate encryption key, mount certificates read-only, run non-root, and expose direct TLS. Do not include this home's domain, IP, tailnet identity or secrets. Existing Prowlarr works; provisioning a new instance is an optional separate example.

README order: what → why → prerequisites → download/configure/start → bootstrap admin → user/provider setup → install in Stremio. DNS/certificate issuance is an explicit prerequisite, not hidden behind a claimed one-command install.

First HTTPS example: domain → private IP, acme.sh DNS-01 with Cloudflare, protected DNS credentials/ACME state, automated renewal and Spring PEM reload. Include ownership/permissions and renewal failure checks. Alternatives: other DNS APIs, Tailscale Serve or an existing reverse proxy.

## Implementation order

1. Native feasibility and measurements.
2. Deterministic versioning, portable release Compose and generic certificate guide.
3. PR CI, native validation and Dependabot files.
4. Configure GitHub repository/GHCR namespace and test a prerelease before publishing.

## Sources

- [Spring Boot native images and AOT restrictions](https://docs.spring.io/spring-boot/reference/packaging/native-image/introducing-graalvm-native-images.html)
- [Advanced native topics](https://docs.spring.io/spring-boot/reference/packaging/native-image/advanced-topics.html)
- [SQLite JDBC native-image support](https://github.com/xerial/sqlite-jdbc/blob/master/README.adoc)
- [Dependabot configuration](https://docs.github.com/en/code-security/reference/supply-chain-security/dependabot-options-reference)
