# Dedicated Beam tailnet identity

Current host (1 December 2026): example-host LXC 123. The existing identity and URL were moved
with the stopped-source state. Laptop containers remain stopped with restart=no.
See [example-host deployment and recovery](example-host-deployment.md); do not run both copies.
Chris authorised a separate Beam identity during Iteration 1. This is a distinct Docker Tailscale node
named beam, not a rename or retag of the personal chris-yoga device. Verified URL:
https://beam.example-tailnet.ts.net.

Tailscale runs in userspace mode, with its state on a dedicated volume. The JVM app shares its
network namespace and binds only 127.0.0.1:8080. No Docker host ports are published.
Tailscale Serve terminates trusted HTTPS and proxies HTTP over that shared loopback.
The UI's Secure cookies remain mandatory. Forwarded headers are accepted only behind this isolated
loopback proxy. Beam API keys and MFA still apply; tailnet membership is not application login.
No Funnel or public exposure.

## Container startup verification
On 29 November 2026 the JVM container started successfully and the session endpoint returned
HTTP 200 on shared loopback, with Secure, HttpOnly and SameSite=Lax cookies.

SQLite JDBC extracts its native shared library at startup. Docker's default noexec temporary
mount prevented that library loading. Keep ordinary /tmp unchanged and use the dedicated
16 MiB /run/beam-native executable tmpfs, owned by the app UID with mode 0700.
JAVA_TOOL_OPTIONS sets org.sqlite.tmpdir for both the server and administrative commands.
The app remains non-root with a read-only root filesystem and no published ports.

## Bring up and enrol
Build the jar first, then:
```
docker compose up -d --build
docker compose exec tailscale tailscale up --hostname=beam --accept-dns=false
```
The second command prints a Tailscale authorisation link. The tailnet owner authorises the node.
Then configure private HTTPS:
```
docker compose exec tailscale tailscale serve --bg http://127.0.0.1:8080
docker compose exec tailscale tailscale status
docker compose exec tailscale tailscale serve status
```
Verify the actual DNS name and HTTPS certificate before using installation URLs.
If it differs, update BEAM_PUBLIC_URL and recreate app. Never enable Funnel.

## Create the single admin
```
docker compose exec app java -Ddebug=false -Dtrace=false -Dlogging.level.org.springframework=INFO -jar /app/beam.jar admin bootstrap
```
This prompts locally for username/password. Do not put credentials in arguments, chat or docs.
After login, enrol MFA. Use admin to create a separate user for Premiumize configurations.

Admin MFA recovery:
```
docker compose exec app java -Ddebug=false -Dtrace=false -Dlogging.level.org.springframework=INFO -jar /app/beam.jar admin reset-mfa
```

## Move later
Stop the source instance before moving state; never run two copies of one Tailscale node identity.
Back up the app database consistently (including committed WAL state), encryption-key volume separately,
and sensitive tailnet-state volume. Restore ownership/permissions, image and these volumes at the new
host; verify HTTPS name, login, decryption and Stremio requests. Verify the destination before discarding
source backups. Do not use docker compose down -v: it destroys persistent state.
Local Windows JVM data and Docker data are independent. No user/provider credentials existed in
the Windows development database when this container setup was prepared.


Tailnet enrolment and private Serve are now verified. Windows HTTPS probes returned HTTP 200 for the UI and session endpoint with default certificate validation, Secure/HttpOnly cookies and HSTS. No Funnel is enabled.
