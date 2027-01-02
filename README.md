# beam

A lightweight, self-hosted Stremio addon that finds movies and TV episodes through Prowlarr and returns streams already cached by Premiumize or TorBox.

Built with Kotlin, Spring Boot, React and SQLite. Run it as a native executable or in Docker. No separate database server or Redis is required.

## Why beam?

- **Cached content only:** no waiting for downloads or starting uncached transfers.
- **Your preferences:** filter by file size, resolution and source quality.
- **Readable results:** episode titles, useful technical details and the actual filename.
- **Multiple users and configurations:** one administrator creates users; each user brings their own provider credentials.
- **Movies, episodes and season packs:** select a title in Stremio and Beam finds eligible files.
- **Visibility:** search history, timings, traces and cache controls in the admin UI.
- **Fast native startup:** run without a JVM, with persistent SQLite caches for repeat requests.

Stremio plays video directly from the provider. Beam handles discovery and matching, not video proxying. Each provider configuration installs as a separate addon. See [current limitations](docs/limitations.md) for unsupported matching cases and provider differences.

## Stremio requires trusted HTTPS

For installation across your network, use an **HTTPS URL with a certificate Stremio trusts**. A private IP, VPN or browser certificate-warning bypass does not provide that trust. Localhost HTTP can be useful for development, but LAN HTTP failed in our Windows Stremio testing.

**HTTPS does not mean making Beam public.** You can point a domain at your server's private IP and obtain a trusted certificate using DNS validation, without opening inbound internet ports.

| Option | How it works | Access |
| --- | --- | --- |
| **Domain + acme.sh + direct TLS** | DNS points to a private IP. acme.sh obtains and renews a certificate; Beam serves HTTPS and reloads certificate updates. | Clients with a route to your network. Recommended below. |
| Tailscale Serve | Tailscale supplies the HTTPS endpoint and proxies to Beam. | Tailnet-connected clients; TVs need a suitable network path. |
| Existing HTTPS reverse proxy | Your proxy manages the certificate and forwards requests to Beam. | Determined by your proxy/network configuration. |
| Cloudflare Tunnel | Cloudflare supplies a public HTTPS endpoint through an outbound tunnel. | Normally internet-reachable; not the default private-network option. |

Self-signed certificates are not a dependable cross-device Stremio setup. The direct-TLS examples need no reverse proxy. Certificates are renewed by acme.sh and reloaded by Spring without restarting Beam.

## Getting started fast ? Native + acme.sh

Native packages are published as prereleases. Download packages from GitHub Releases.

Run Beam directly on **Linux amd64**, without Java or Docker at runtime.

You need a reachable Prowlarr installation with working indexers, a Premiumize or TorBox account, a domain you control and DNS API access for automatic certificate renewal.

1. Download the Linux amd64 executable and setup bundle from [GitHub Releases](https://github.com/ctf2009/beam/releases). Verify their checksums.
2. Point your Beam hostname at the server's private IP.
3. Use acme.sh DNS-01 validation to obtain and install the certificate.
4. Configure Beam's data, encryption-key and certificate paths; run it as a dedicated service user.
5. Bootstrap the administrator, create a user and add a provider configuration.
6. Install that configuration in Stremio.

**[Follow the Native + acme.sh guide ?](docs/getting-started-native.md)**

## Getting started fast ? Docker + acme.sh

Run the native application in Docker with persistent volumes for SQLite and the encryption key. Docker Compose manages the process; acme.sh runs on the host and updates a read-only certificate mount.

1. Download the Docker image archive and setup bundle from [GitHub Releases](https://github.com/ctf2009/beam/releases), verify checksums and load the image. No registry pull is required.
2. Set up your domain and acme.sh certificate as above.
3. Copy `.env.release.example` to `.env.release` and set your hostname, private bind address and certificate directory.
4. Start the container and bootstrap the administrator:

```sh
docker compose --env-file .env.release -f compose.release.yaml up -d
docker compose --env-file .env.release -f compose.release.yaml exec app /app/beam -Dorg.sqlite.tmpdir=/run/beam-native admin bootstrap
```

**[Follow the Docker + acme.sh guide ?](docs/getting-started-https.md)**

### Connect Stremio

In either installation:

1. Sign in as admin and configure Prowlarr. Its address must be reachable from Beam; inside Docker, localhost means that container.
2. Create a user. The administrator manages the service and cannot create playback configurations.
3. Sign in as the user, change the temporary password and enrol MFA if required.
4. Create a Premiumize or TorBox configuration, verify connectivity and choose filters.
5. Use its install link or copy the manifest URL into Stremio.

You can create multiple configurations per user. Installation URLs contain your Beam API key; treat them as credentials. Rotating the key immediately invalidates previous URLs.

## Data and security

Persist and back up the SQLite database and its separate encryption key. Use SQLite-aware backups; losing the key makes encrypted records unreadable. Do not delete Docker volumes during routine upgrades.

Passwords use Argon2id. Provider credentials, MFA secrets and private cached URLs are encrypted at rest; the whole database is not encrypted. Browser sessions use CSRF/origin protection and secure cookies under HTTPS. MFA is optional and controlled by the administrator.

## Further reading

- [Limitations](docs/limitations.md)
- [Native build and startup measurements](docs/native-build.md)
- [Provider architecture](docs/provider-architecture.md)
- [TorBox execution and inventory reuse](docs/torbox-performance.md)
- [TorBox fast results and partial-cache recovery](docs/torbox-fast-results.md)
- [Release preparation](docs/releases-and-native-builds.md)
- [Contributing and development](CONTRIBUTING.md)

## Licence

[MIT](LICENSE). Use, modify and redistribute Beam, including commercially, while retaining the licence notice. Dependencies retain their respective licences.

Discovery design and worked examples: [category recovery and anime episode identity](docs/discovery-recovery-anime.md) (v0.1.4).
