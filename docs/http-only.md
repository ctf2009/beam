# Optional full HTTP mode

## Current status: LAN HTTP experiment removed

On 1 December 2026, the reference server LAN addon Nginx container and published port were removed. Active Compose configuration is `compose.yaml` only. LAN addon flags default off, hiding the separate LAN installation URL. Tailscale HTTPS returned HTTP 200 after recreation and its Serve mapping remains intact; LAN port 8080 no longer accepts connections. Existing app image, data/key volumes and Prowlarr were preserved. Dormant source overlay/tests remain for reference; the standalone HTTP-only development option is unchanged. Historical LAN deployment evidence below is not current enablement.

## Stremio: localhost versus home network

Plain HTTP is suitable for localhost/127.0.0.1 development on the same device as Stremio. Across the home network, use HTTPS with a certificate trusted by the client and valid for its hostname. Self-signed certificates are not a dependable Stremio solution. Meshnet and LAN addressing do not remove this requirement.

Beam may use HTTP internally behind an HTTPS reverse proxy. Trusted HTTPS does not require public access to Beam: clients need DNS resolution and access to the private HTTPS endpoint. The HTTP opt-in changes Beam, not Stremio's restrictions.

On 1 December 2026, the LAN manifest returned HTTP 200 with valid JSON and CORS headers from the laptop, but Windows Stremio failed to fetch that same HTTP URL. Scripted success did not prove client installation. Trusted LAN HTTPS for TVs remains to be configured and tested. [Stremio maintainer explanation](https://github.com/Stremio/stremio-features/issues/687).

Implemented and tested locally on 1 December 2026; not deployed to reference server. HTTPS remains the default. This mode serves both management and addons over HTTP without certificates or Tailscale. It is separate from addon-only LAN access, which keeps management on HTTPS.

## Quick start

Build the application from the repository, then start the separate HTTP Compose project:

```powershell
.\scripts\beam.ps1 -Action build
docker compose -f compose.http.yaml up -d --build
docker compose -f compose.http.yaml exec app java -Ddebug=false -Dtrace=false -Dlogging.level.org.springframework=INFO -jar /app/beam.jar admin bootstrap
```

Bootstrap prompts for the single admin's username and password. Open http://localhost:8080, enrol MFA, then create a user account. That user enrols MFA and creates provider configurations normally. Configure your reachable Prowlarr instance through the admin UI; this Compose file does not provision Prowlarr.

The Compose project uses separate `http-data` and `http-key` volumes. It does not reuse the existing Beam database or tailnet identity. Never start the old laptop Tailscale stack alongside reference server.

The default listener is localhost only. To allow LAN devices, set these variables before running the same Compose command (replace the example address with the server's actual address):

```powershell
$env:BEAM_HTTP_BIND_ADDRESS='192.168.0.50'
$env:BEAM_HTTP_PUBLIC_URL='http://192.168.0.50:8080'
docker compose -f compose.http.yaml up -d --build
```

Use that exact origin in the browser. It controls origin validation and generated installation URLs. Local DNS is optional; reserve the server address if using an IP. A name alone does not provide encryption. Stremio access across the LAN requires trusted HTTPS; Windows Stremio rejected the LAN HTTP installation URL.

Stop with `docker compose -f compose.http.yaml down`. Do not add `-v` unless deliberately deleting this project's data and encryption key.

## Settings and security behaviour

| Setting | Meaning |
| --- | --- |
| `BEAM_ALLOW_INSECURE_HTTP` | Defaults to `false`. Explicit `true` enables full HTTP mode and disables embedded TLS. |
| `BEAM_PUBLIC_URL` | Must be an HTTPS origin normally, or an HTTP origin when full HTTP mode is enabled. Paths, queries, fragments and embedded credentials are rejected. |
| `BEAM_HTTP_PUBLIC_URL` | Convenience input in `compose.http.yaml`; passed to `BEAM_PUBLIC_URL`. Defaults to `http://localhost:8080`. |
| `BEAM_HTTP_BIND_ADDRESS` | Compose host bind address; defaults to `127.0.0.1`. |

The standalone Compose file sets the opt-in explicitly. Other deployment files retain the secure default. TLS termination at a reverse proxy can still use internal HTTP with the insecure flag off and an HTTPS public URL.

| Behaviour | Secure default | Full HTTP opt-in |
| --- | --- | --- |
| Session cookie | `__Host-BEAM_SESSION`, Secure | `BEAM_SESSION_HTTP`, no Secure attribute |
| Cookie attributes | HttpOnly, SameSite=Lax, root path, no Domain | Same |
| Passwords, mandatory MFA, account permissions | Enforced | Enforced |
| CSRF and origin checks | Enforced | Enforced |
| Sensitive storage encryption | Enforced | Enforced |
| HSTS | Existing HTTPS behaviour | Disabled |
| Installation response | HTTPS manifest URL and `stremio://` install link | HTTP manifest URL; no `stremio://` install link |

Copy the complete HTTP manifest URL into Stremio. The UI includes a copy fallback for browsers without secure-context clipboard support. Mode changes use a different session cookie, so sign in again. Logout expires the cookie for the active mode.

## Persistent warning

The UI displays this banner before login and throughout authenticated screens when HTTP is active:

> Insecure HTTP mode — Passwords, session cookies and API keys travel unencrypted over the network. Use only on a trusted network.

Authentication and encryption at rest do not encrypt network traffic. This opt-in is intended for a trusted network, not public internet exposure.

## Verification and deployment boundary

89 tests passed, one optional live test skipped; frontend typecheck/build and JVM build passed. Real HTTP integration tests cover cookie attributes, CSRF rejection, origin rejection, mandatory MFA enrolment, account permissions, installation URLs and logout. An isolated Docker instance served `/api/auth/session` with `security.insecureHttp=true`. Browser automation was unavailable, so the banner was not visually inspected. HTTP TV playback remains unverified.

The reference server remains on its previously deployed build: HTTPS management; the optional addon-only LAN HTTP experiment has been removed. Full HTTP mode has not been enabled or deployed there. See [LAN addon access](lan-addon-access.md) and [deployment](getting-started-https.md).
