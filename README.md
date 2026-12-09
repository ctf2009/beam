# beam

A self-hosted Stremio addon that finds movies and episodes through Prowlarr and returns playable content already cached by Premiumize or TorBox.

**Kotlin + Spring Boot · React · SQLite · JVM or native · MIT licensed**

[Get started](#get-started-today) · [Private HTTPS setup](docs/getting-started-https.md) · [Limitations](docs/limitations.md) · [Contributing](CONTRIBUTING.md)

## Why beam?

Run a small service on your own server, choose your provider and filters, and get readable stream results in Stremio. beam supports movies, individual episodes and supported single-season packs. It never starts an uncached download.

- Multiple users, created by one administrator.
- Multiple provider configurations per user, with file-size and quality/source filters.
- Shared metadata/discovery caches and encrypted private playback-link caches.
- Admin metrics, recent traces, search history and cache controls.
- Optional authenticator MFA, controlled separately for administrators and users.

Each configuration installs as a separate addon. Provider aggregation and Usenet are not supported yet. Stremio plays media directly from the provider; beam does not proxy video.

```text
Stremio → beam → Cinemeta (title and episode metadata)
              → Prowlarr (release discovery)
              → Premiumize or TorBox (cached files and links)
Stremio ────────────────→ provider CDN (video playback)
```

Native playback is confirmed on the home deployment. Matching remains conservative: combined-episode files and some alternative titles are not supported yet. See [current limitations](docs/limitations.md), including provider latency and link expiry.

## What you need

- A Premiumize or TorBox account and API key.
- A reachable Prowlarr instance with working indexers; existing installations are supported.
- Stremio and a server it can reach.
- **Trusted HTTPS when serving Stremio across your home network.**

beam uses Kotlin/Spring Boot, a bundled React UI and SQLite. No separate database server or Redis is required.

## Get started today

For a TV or another device on your home network, start with the [portable native HTTPS installation](docs/getting-started-https.md). It includes a generic Compose file and example environment settings, using your existing Prowlarr installation.

Prebuilt GitHub releases and registry images are **not published yet**. This is the existing source-build route for a local trial on the same machine as Stremio. Install JDK 21, Node.js 22+ and Docker Compose.

From the repository root on Linux/macOS:

```sh
(cd frontend && npm ci)
sh ./gradlew test bootJar --console=plain
docker compose -f compose.http.yaml up -d --build
docker compose -f compose.http.yaml exec app java -jar /app/beam.jar admin bootstrap
```

On Windows, replace the first two commands with `./scripts/beam.ps1 build`.

Bootstrap prompts for the only administrator account. Open **http://localhost:8080**. This trial explicitly enables HTTP and binds only to loopback; it is not the setup for a TV or another computer.

1. Sign in as admin and configure the Prowlarr URL and API key. The URL must be reachable **from the beam container**; `localhost` there means the container itself.
2. Create a user account. The admin manages the service and cannot install an addon for playback.
3. Sign in as that user, change the temporary password, and enrol MFA if required by the admin policy.
4. Create a Premiumize or TorBox configuration, enter its key, verify connectivity and choose filters.
5. Copy the configuration's manifest URL into Stremio. Under HTTPS, the UI also provides an install link.

Add further configurations without creating another user. Installation URLs contain your beam API key: treat them as credentials. Rotating the key immediately invalidates old URLs.

## HTTPS on your home network

**Private access and trusted HTTPS can coexist.** You do not need to expose beam to the internet to obtain a certificate.

1. Choose a hostname on a domain you control, such as `beam.example.com`.
2. Point its DNS record at your server's reserved private IP. With Cloudflare, use DNS-only rather than proxying.
3. Use acme.sh and your DNS provider's API to obtain a Let's Encrypt certificate through DNS-01 validation. This proves domain ownership through DNS without an inbound public connection to beam.
4. Set `SPRING_PROFILES_ACTIVE=direct-tls`, `BEAM_PUBLIC_URL=https://beam.example.com`, and mount `BEAM_TLS_DIRECTORY` containing `fullchain.pem` and `privkey.pem`.
5. Publish the TLS listener to the private network and automate renewal. Spring watches the PEM bundle and reloads updated certificates without restarting the application, including the tested native runtime.

Clients need DNS resolution and a route to the private address. No router port forwarding is necessary. A private hostname or VPN alone does not replace a trusted certificate.

Alternatives include Tailscale Serve or an existing HTTPS reverse proxy. Cloudflare Tunnel normally creates a publicly reachable endpoint, so it is not the default private-network recommendation. Self-signed certificates are not a dependable cross-device Stremio solution. Localhost HTTP is useful for development; Windows Stremio rejected our LAN HTTP installation URL.

Use the [portable HTTPS guide](docs/getting-started-https.md) and `compose.release.yaml` for a new installation. The [direct TLS guide](docs/direct-tls.md) records installation-specific deployment and renewal evidence.

## Keep your data

Persist the SQLite data directory and the separate master-key directory. Back up the database consistently using SQLite backup tooling, and protect a separate backup of the key. Losing the key makes encrypted credentials and private links unreadable. Do not use `docker compose down -v` unless you intend to delete stored data.

Passwords use Argon2id. Provider credentials, MFA secrets and private cached URLs are encrypted at rest; the entire database is not encrypted. Browser sessions use CSRF/origin checks and secure cookies under HTTPS. MFA requirements default off and can be enabled in Admin → Security.

## Development and further reading

Gradle bundles the frontend into the application JAR. Run `./scripts/beam.ps1 test` on Windows, or `sh ./gradlew test` after installing frontend dependencies elsewhere.

- [Release automation and native-build plan](docs/releases-and-native-builds.md)
- [Known limitations](docs/limitations.md)
- [Provider architecture](docs/provider-architecture.md)
- [Metadata](docs/metadata.md) and [Prowlarr](docs/prowlarr.md)
- [Season-pack flow](docs/flow-season-pack.html)
- [MFA policy](docs/mfa-policy.md)
- [Concurrency, matching and link recovery](docs/provider-concurrency-matching-recovery.md)

Linux native compilation and an isolated CLI/HTTPS/cache smoke test now pass locally. See the [native build proof](docs/native-build.md) for commands, measurements and live deployment verification. The native runtime was deployed to the home server on 10 December 2026; public native releases are not published. JVM packaging remains available. Historical deployment reports describe the build tested at that time, not necessarily the latest source.

## Licence

[MIT](LICENSE). Use, modify and redistribute beam, including commercially, while retaining the licence notice. Dependencies retain their respective licences.
