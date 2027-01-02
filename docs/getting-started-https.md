# Docker + acme.sh

This portable example runs the native image with existing Prowlarr. It does not start Tailscale, provision indexers or expose a public tunnel. Linux amd64 is the validated native platform.

## Set up acme.sh

Follow the [shared certificate instructions](acme.md) first. Use UID/GID 10001 for the certificate deployment hook; the container runs as that identity. Set BEAM_CERT_DIRECTORY to `/etc/beam/tls` in the example environment file. Mount the whole directory, read-only, so replacements remain visible to Spring's certificate watcher.

## Build and start

Download the image and setup archives from [GitHub Releases](https://github.com/ctf2009/beam/releases). Example for v0.1.10:

```sh
gh release download v0.1.10 --repo ctf2009/beam --dir beam-release
cd beam-release
sha256sum --check SHA256SUMS
docker load -i beam-0.1.10-native-linux-amd64-image.tar.gz
tar -xzf beam-0.1.10-setup.tar.gz
cp .env.release.example .env.release
```

This loads `beam:0.1.10-native`. The setup archive's environment example already selects that image. No registry login or local compilation is needed.

Edit `.env.release`: set the public HTTPS URL, server's private bind address and absolute certificate directory. The default binds only to loopback. Use `BEAM_IMAGE=beam:0.1.10-native` for this release.

```sh
docker compose --env-file .env.release -f compose.release.yaml config --quiet
docker compose --env-file .env.release -f compose.release.yaml up -d
docker compose --env-file .env.release -f compose.release.yaml exec app /app/beam -Dorg.sqlite.tmpdir=/run/beam-native admin bootstrap
```

The SQLite directory flag is required for native admin commands run with `docker compose exec`, including bootstrap and recovery. `exec` starts a separate process and does not inherit the service's `command` arguments. The supplied Compose file mounts `/run/beam-native` as an executable temporary directory for SQLite's bundled native library; `/tmp` is not suitable for loading it in this container. Keep the flag immediately after `/app/beam`.

Bootstrap prompts interactively for the single administrator. Visit your HTTPS URL. Configure Prowlarr, create a user and then sign in as that user to create provider configurations. The administrator cannot install a playback addon. Each configuration provides its own Stremio installation URL.

Prowlarr must be reachable from inside the container. Its `localhost` is not the host machine. Use an address reachable from this container or a shared Docker network; do not expose Prowlarr publicly just for Beam.

## Persist and recover

The named `data` and `key` volumes persist independently of containers. Back up SQLite consistently and keep a protected backup of its master key. Do not run `down -v` unless intentionally deleting data. Record the image version before upgrades and retain a rollback image.

For a source build, use `docker build -f Dockerfile.native --target runtime -t beam-native:local .` from a checkout and set `BEAM_IMAGE=beam-native:local`. Building needs 6 GB compiler heap plus overhead; it is separate from running the downloaded image.

## Alternatives

Tailscale Serve provides a trusted HTTPS endpoint to tailnet clients. An existing trusted HTTPS reverse proxy can terminate TLS instead. Cloudflare Tunnel normally exposes a public endpoint, so it is not the default private-only setup. A self-signed certificate may fail on Stremio clients even when a browser permits bypassing its warning.

For a localhost-only HTTP trial, see [HTTP development mode](http-only.md). The release Compose file is for direct TLS and native images, not the JVM image.
