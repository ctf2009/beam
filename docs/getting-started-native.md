# Native + acme.sh

Run the executable directly on Linux amd64, without a JVM or Docker at runtime. Debian 12 is a tested runtime baseline; CA certificates, libc and libz are required. You also need reachable Prowlarr with working indexers and a Premiumize or TorBox account.

## 1. Obtain the executable

Download the native archive and setup bundle from [GitHub Releases](https://github.com/ctf2009/beam/releases). The repository is private, so sign in with an account that has access. For the initial prerelease, using the GitHub CLI on Linux:

```sh
gh release download v0.1.0 --repo ctf2009/beam --dir beam-release
cd beam-release
sha256sum --check SHA256SUMS
tar -xzf beam-0.1.0-linux-amd64.tar.gz
tar -xzf beam-0.1.0-setup.tar.gz
```

Downloading all assets lets the complete checksum file verify without missing-file warnings. The extracted `beam` is the executable; the setup bundle supplies the ACME hook and guides. No build tools are required on this machine. If building from source instead, use the [native build instructions](native-build.md) and copy the exported executable to the server.

Use the extracted executable on the target server. On the server, create a dedicated service account and persistent directories (commands below run as root):

```sh
useradd --system --user-group --home-dir /var/lib/beam --shell /usr/sbin/nologin beam
install -m 0755 beam /usr/local/bin/beam
install -d -m 0750 -o beam -g beam /var/lib/beam /var/lib/beam-key
install -d -m 0755 /etc/beam
```

If the service account already exists, reuse it after checking its purpose. Do not overwrite an existing deployment's executable/data without an upgrade backup.

## 2. Set up acme.sh

Follow the [shared certificate instructions](acme.md). Use your own hostname and the native service's numeric UID/GID in the certificate installation hook. Certificates are installed into `/etc/beam/tls` and automatically renewed.

## 3. Configure and bootstrap Beam

Create `/etc/beam/beam.env`:

```ini
BEAM_PUBLIC_URL=https://beam.example.com:8443
BEAM_DATA_DIR=/var/lib/beam
BEAM_MASTER_KEY_FILE=/var/lib/beam-key/master.key
SPRING_PROFILES_ACTIVE=direct-tls
BEAM_TLS_DIRECTORY=/etc/beam/tls
SERVER_ADDRESS=0.0.0.0
SERVER_PORT=8443
SERVER_FORWARD_HEADERS_STRATEGY=none
```

This uses unprivileged port 8443; include it in the URL. Restrict access with your host firewall. The Docker route maps host port 443 without requiring Beam to run as root.

Bootstrap before starting the service:

```sh
set -a
. /etc/beam/beam.env
set +a
runuser -u beam -- /usr/local/bin/beam admin bootstrap
```

Enter the administrator username/password when prompted. The native operator command does not open an HTTP listener.

## 4. Run as a service

Create `/etc/systemd/system/beam.service`:

```ini
[Unit]
Description=beam Stremio addon
After=network-online.target
Wants=network-online.target

[Service]
User=beam
Group=beam
EnvironmentFile=/etc/beam/beam.env
ExecStart=/usr/local/bin/beam -Xmx384m
Restart=on-failure
UMask=0077
NoNewPrivileges=true
PrivateTmp=true

[Install]
WantedBy=multi-user.target
```

```sh
systemctl daemon-reload
systemctl enable --now beam
journalctl -u beam -n 30
```

Open your configured HTTPS URL and follow [Connect Stremio](../README.md#connect-stremio). Back up SQLite consistently and keep a separate protected backup of `/var/lib/beam-key/master.key`. Certificate renewal updates the watched PEM bundle without restarting the service.
