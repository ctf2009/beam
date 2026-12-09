# Private-network HTTPS installation

This portable example runs the native image with existing Prowlarr. It does not start Tailscale, provision indexers or expose a public tunnel. Linux amd64 is the validated native platform.

## Prepare DNS and certificates

Choose a hostname such as `beam.example.com` and point its DNS record at your server's reserved private address. Cloudflare records should be DNS-only. Clients must resolve that name and reach the private address; check DNS-rebinding protection if your router blocks private answers.

Obtain a trusted certificate using acme.sh or Certbot DNS-01 with your DNS provider's API. DNS-01 validates a DNS record, so Beam needs no public inbound port. Keep DNS credentials and ACME account state outside the repository. Configure renewal and a deployment hook that installs both `fullchain.pem` and `privkey.pem` into a stable directory. Do not mount individual files: renewal may replace them.

The container runs as UID 10001. On Linux, grant that identity read access to the certificate files and traversal access to their directory. Keep the private key restricted, for example owner 10001 and mode 0600. Renewal must preserve access. Spring watches this directory and reloads the bundle after updates; verify renewal with a fresh TLS connection and monitor renewal failures. Certificate replacement without process restart was verified in the native smoke test.

## Build and start

No registry image is published yet. Build locally with Docker (allow at least 6 GB for the compiler heap plus other build overhead):

```sh
docker build -f Dockerfile.native --target runtime -t beam-native:local .
cp .env.release.example .env.release
```

Edit `.env.release`: set the public HTTPS URL, server's private bind address and absolute certificate directory. The default binds only to loopback. Keep `BEAM_IMAGE=beam-native:local` for this source build.

```sh
docker compose --env-file .env.release -f compose.release.yaml config --quiet
docker compose --env-file .env.release -f compose.release.yaml up -d
docker compose --env-file .env.release -f compose.release.yaml exec app /app/beam admin bootstrap
```

Bootstrap prompts interactively for the single administrator. Visit your HTTPS URL. Configure Prowlarr, create a user and then sign in as that user to create provider configurations. The administrator cannot install a playback addon. Each configuration provides its own Stremio installation URL.

Prowlarr must be reachable from inside the container. Its `localhost` is not the host machine. Use an address reachable from this container or a shared Docker network; do not expose Prowlarr publicly just for Beam.

## Persist and recover

The named `data` and `key` volumes persist independently of containers. Back up SQLite consistently and keep a protected backup of its master key. Do not run `down -v` unless intentionally deleting data. Record the image version before upgrades and retain a rollback image.

For an isolated downloaded candidate image, load the archive with `docker load -i beam-native-image.tar.gz` and set `BEAM_IMAGE=beam-native:candidate`. Candidate archives are CI artifacts, not stable releases. The archive includes checksums and a source commit identifier.

## Alternatives

Tailscale Serve provides a trusted HTTPS endpoint to tailnet clients. An existing trusted HTTPS reverse proxy can terminate TLS instead. Cloudflare Tunnel normally exposes a public endpoint, so it is not the default private-only setup. A self-signed certificate may fail on Stremio clients even when a browser permits bypassing its warning.

For a localhost-only HTTP trial, use the separate instructions in the README. The release Compose file is for direct TLS and native images, not the JVM image.
