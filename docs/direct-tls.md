# Direct HTTPS and certificate reload

2 December 2026: deployed to example-host LXC 123. `https://beam.example.com` resolves to 192.168.1.10 and serves direct HTTPS with a trusted Let's Encrypt certificate. The new UI is retained. No Nginx, Cloudflare proxy, public tunnel or router port forwarding was added.

## Implemented

Activate `direct-tls` to select a reloadable PEM bundle instead of the legacy PKCS12 keystore. Set `BEAM_TLS_DIRECTORY` (default `/run/beam-tls`) to a directory containing `fullchain.pem` and `privkey.pem`. Keep `BEAM_ALLOW_INSECURE_HTTP=false` and set `BEAM_PUBLIC_URL` to the final HTTPS origin.

`compose.direct-tls.yaml` overlays the example-host Compose file and publishes only the specified LAN IPv4 address on port 443 to Beam's TLS port 8443. It mounts `/opt/beam/tls` read-only. Tailscale Serve now proxies `https+insecure://127.0.0.1:8443`: certificate checking is bypassed only on this same-container-network loopback upstream, because the certificate names beam.example.com rather than 127.0.0.1. The client-to-Tailscale connection retains its trusted certificate. `BEAM_ADDITIONAL_UI_ORIGINS` explicitly allows the tailnet UI origin; generated installation URLs use beam.example.com. Existing addon keys do not need rotation.

## Active certificate automation

Use acme.sh with Cloudflare DNS-01 and explicitly select Let's Encrypt. Keep Cloudflare credentials and ACME account state outside the application container. The plugin may persist the token in its account/domain configuration, so protect the whole ACME state directory.

Issue to the ACME working directory, then use `--install-cert` with staged destinations `/opt/beam/tls-staging/privkey.pem` and `/opt/beam/tls-staging/fullchain.pem`. Register `/opt/beam/deploy/install-tls-certificate.sh` as the install callback. It checks expiry, hostname and matching public keys, then publishes the pair to Beam's watched directory with restrictive ownership/permissions. Spring's five-second quiet period lets both files settle before reloading.

`deploy/beam-acme-renew.service` and `.timer` are installed and enabled, providing a daily renewal check with up to four hours random delay. acme.sh 3.1.2 is pinned to commit 40290ad42a37aba57eb246e507c11944a52c0f68 and installed at /root/.acme.sh without a duplicate cron job. Root-only ACME state stores the DNS credentials for renewal. A real forced renewal and reload passed. Service failures are visible in systemd/journal; external failure alert delivery is not configured.

Cloudflare credentials: create an API token scoped to example.com with DNS Edit. Zone Read may also be required by the ACME client's zone discovery; check actual API access before issuance. Save the token locally in `C:/Users/example\.config\beam\cloudflare.ini` as `dns_cloudflare_api_token = TOKEN`, not in the repository/chat. This is a staging credential format; acme.sh uses `CF_Token`. Restrict file permissions before transfer. No real credentials are included here.

## Verification

- Backend: 91 tests, 90 passed, one optional live test skipped; no failures. Frontend/Gradle build passed.
- `python scripts/test-tls-reload.py` builds an isolated container with disposable data/certificates, validates TLS and the secure session cookie, replaces both PEM files, and verifies the new certificate fingerprint with the same container process and zero restarts. The test container and dedicated certificate volume are removed afterward.
- Linux Docker volume test passed. A Windows bind-mounted directory did not deliver the replacement event to the Linux watcher in this environment; do not claim Windows Docker Desktop file updates are equivalent.
- example-host live check: actual Let's Encrypt renewal changed the served serial to 0655CFF22A11D36DDD4884A75CBB4BAF1279. Certificate expires 2 March 2027 at 09:33 AEST. Same app process/start time, zero restarts. Both HTTPS origins returned session 200 with secure cookies; allowed-origin invalid login returned 401 and foreign origin 403. Valid manifest 200; invalid key 401. Actual Stremio installation/playback still needs user acceptance.
- Deployed jar SHA-256: 8b8e1114496b6ff46b5dec67bfb716970ab2dc0678d1a58a7841443a632300e8.

## Access and remaining acceptance

Open https://beam.example.com on the home network, sign in, and obtain the configuration's installation URL for Stremio. The hostname is publicly resolvable but points only at a private address. A remote device needs a route into the home network or its existing tailnet installation URL. LAN address remains DHCP-assigned: reserve 192.168.1.10 for MAC BC:24:11:4C:45:96 on the router; this task did not change router DHCP. External public-network reachability was not independently probed.

## Recovery

Before cutover, the previous image was tagged `beam-app:before-direct-tls-20261202`; configuration, Serve JSON, and stopped-app data were backed up under `/opt/beam/backups/before-direct-tls-20261202`. To revert transport, stop app, restore the saved .env selecting compose.yaml only, retag the saved image as beam-app:latest, run compose up -d without the direct-TLS overlay, and restore Serve to `http://127.0.0.1:8080` after tailscaled is ready. Disable the renewal timer if retiring this certificate deployment. Preserve current database/key volumes; restoring old data is not necessary for transport rollback. Never start the old laptop tailnet identity alongside example-host.
