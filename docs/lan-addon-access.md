# Optional LAN HTTP addon access

## Current status: LAN HTTP experiment removed

On 1 December 2026, the example-host LAN addon Nginx container and published port were removed. Active Compose configuration is `compose.yaml` only. LAN addon flags default off, hiding the separate LAN installation URL. Tailscale HTTPS returned HTTP 200 after recreation and its Serve mapping remains intact; LAN port 8080 no longer accepts connections. Existing app image, data/key volumes and Prowlarr were preserved. Dormant source overlay/tests remain for reference; the standalone HTTP-only development option is unchanged. Historical LAN deployment evidence below is not current enablement.

## Stremio: localhost versus home network

Plain HTTP is suitable for localhost/127.0.0.1 development on the same device as Stremio. Across the home network, use HTTPS with a certificate trusted by the client and valid for its hostname. Self-signed certificates are not a dependable Stremio solution. Meshnet and LAN addressing do not remove this requirement.

Beam may use HTTP internally behind an HTTPS reverse proxy. Trusted HTTPS does not require public access to Beam: clients need DNS resolution and access to the private HTTPS endpoint. The HTTP opt-in changes Beam, not Stremio's restrictions.

On 1 December 2026, the LAN manifest returned HTTP 200 with valid JSON and CORS headers from the laptop, but Windows Stremio failed to fetch that same HTTP URL. Scripted success did not prove client installation. Trusted LAN HTTPS for TVs remains to be configured and tested. [Stremio maintainer explanation](https://github.com/Stremio/stremio-features/issues/687).

Deployed on example-host LXC 123 on 1 December 2026. Secure management remains enabled. LAN addon HTTP is **off by default** and previously enabled on this home test instance.

## Experimental HTTP endpoint — not a TV setup guide

Sign into https://beam.example-tailnet.ts.net from a device with Tailscale. Refresh the page, open a configuration and choose Get installation URL. The new Home network / HTTP section provides Copy LAN URL. This is an experimental HTTP endpoint, not a working LAN Stremio installation route. Use trusted HTTPS across the LAN.

The configured LAN origin is http://192.168.1.10:8080. The root of this address deliberately returns 404: it is not a second management UI. Each installation URL still contains the user's Beam key and configuration ID.

The normal HTTPS installation URL remains available. Existing HTTPS installations are not automatically rewritten to HTTP. TVs without Tailscale require a reachable trusted HTTPS endpoint. Scripted HTTP checks passed, but LAN HTTP installation failed in Windows Stremio.

No Avahi or DNS change was needed for IP-based access. The guest currently obtains this IP by DHCP. Reserve 192.168.1.10 for guest MAC BC:24:11:4C:45:96 on the router before relying on it long term; a DHCP reservation has not been configured by this task. If the IP changes, update the binding and LAN origin and obtain new installation URLs.

## Two separate entry points

```text
Diagnostic HTTP client on home LAN
  -> HTTP 192.168.1.10:8080
  -> addon-only proxy
  -> Beam manifest / stream controller
  -> existing API-key and ownership checks

Management device on Tailscale
  -> HTTPS beam.example-tailnet.ts.net
  -> Tailscale Serve
  -> Beam UI / authenticated management API
```

| Control | Management HTTPS | LAN addon HTTP |
| --- | --- | --- |
| Password/MFA login | Required | Not exposed |
| Session cookies | Secure, HttpOnly, SameSite=Lax | Not forwarded or returned |
| CSRF and origin validation | Unchanged | Only addon reads allowed |
| Beam API key and configuration ownership | Required for addon calls | Required for addon calls |
| Encryption at rest | Unchanged | Unchanged |
| Transport encryption | HTTPS | None between TV and Beam |
| UI, admin, metrics and configuration routes | Existing permissions | Blocked |

The Beam key and returned playback URLs travel unencrypted on the LAN. This is the explicitly accepted home-test trade-off. Provider credentials remain server-side; no uncached download fallback is introduced.

## Configuration and default behaviour

Application settings:
- BEAM_LAN_ADDON_ENABLED defaults to false.
- BEAM_LAN_ADDON_URL defaults to empty. When enabled it must be an HTTP origin, with no userinfo, query, fragment or path.
- BEAM_PUBLIC_URL remains the HTTPS management URL. Secure cookies and CSRF settings are not changed.

The normal compose.example-host.yaml exposes no LAN addon listener. compose.lan-addon.yaml is an opt-in overlay: it enables the application flag, publishes guest-IP port 8080 to an addon proxy on port 8081, and starts a small Nginx container in the Tailscale network namespace. Beam itself remains bound to loopback port 8080 inside that namespace.

On the example-host, /opt/beam/.env selects:
```text
BEAM_LAN_ADDRESS=192.168.1.10
COMPOSE_FILE=compose.yaml:compose.lan-addon.yaml
```

The proxy accepts only manifest and movie/series stream path shapes, with GET/HEAD/OPTIONS methods. All other routes return 404; mutation methods return 405. It strips incoming headers, including cookies, forwarding and rewrite headers, and adds a fixed internal LAN marker. Beam independently refuses marked requests when LAN mode is disabled or the request is outside the addon-read allowlist. Normal key authentication still applies. The proxy hides Set-Cookie and HSTS on HTTP responses.

Access and request-error logs are disabled on this proxy because addon paths contain credentials. No router port forwarding or public exposure was added. The listener binds only the configured guest IPv4 address. Proxy configuration: deploy/lan-addon-nginx.conf. [Nginx header forwarding reference](https://nginx.org/en/docs/http/ngx_http_proxy_module.html#proxy_pass_request_headers).

## Installation response example

Authenticated HTTPS request:
```http
GET /api/configurations/CONFIGURATION_ID/installation
```

Illustrative response; all key/ID values are placeholders:
```json
{
  "manifestUrl": "https://beam.example-tailnet.ts.net/addon/BEAM_KEY/CONFIGURATION_ID/manifest.json",
  "installUrl": "stremio://beam.example-tailnet.ts.net/addon/BEAM_KEY/CONFIGURATION_ID/manifest.json",
  "lanManifestUrl": "http://192.168.1.10:8080/addon/BEAM_KEY/CONFIGURATION_ID/manifest.json"
}
```

lanManifestUrl is omitted when disabled. The UI offers copy/paste for the full HTTP URL; it does not silently convert HTTP into a stremio:// link with ambiguous transport handling. API-key rotation invalidates both variants immediately.

## Verification and recovery

86 backend tests passed, one optional live test skipped; TypeScript/Vite and JVM build passed. Default-off and enabled-path tests run through Spring security. The deployed Nginx configuration passed its validation.

Live LAN checks: valid manifest 200 with CORS wildcard; invalid key 401; wrong configuration 404; POST 405; UI/login/CSRF/admin/metrics/error routes 404. Forwarding-header spoofing and seven encoded/traversal path variants could not reach management routes. No LAN response set a session cookie. Musk returned four cached streams and a media-range request returned 206. HTTPS session remained 200 with Secure/HttpOnly/SameSite=Lax cookies.

Deployed jar: 5e50806b7bbbcdc8fe1a8f7f455a71699288fc58359e9c87df04568341c6ff42.
Rollback image on the example-host: beam-app:before-lan-addon-20261201.
Pre-change database: /opt/beam/backups/before-lan-addon-20261201/beam.db.
No database migration or credential changes were required. Prowlarr remained running; app/Tailscale were recreated to add the listener. Laptop copies remain stopped.

To disable LAN permanently, set COMPOSE_FILE=compose.yaml in /opt/beam/.env, then run from /opt/beam:
```sh
docker compose -f compose.yaml up -d --pull never --remove-orphans
```
This removes the optional proxy, removes the published LAN port and returns the application flag to false. HTTPS remains the supported entry point. The Tailscale/app recreation causes a brief interruption. Never start the old laptop identity while the home instance is running.

