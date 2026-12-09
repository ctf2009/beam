# Stremio HTTPS hosting — direct TLS and alternative deployments

<h2>First recommendation: direct Beam HTTPS with acme.sh</h2>
<p><strong>Chosen README example, 2 December 2026 — deployed and live-renewal-tested on example-host, 2 December 2026:</strong> use a domain resolving to Beam's private LAN address, DNS-01 validation through <code>acme.sh</code>, and Spring Boot's reloadable PEM SSL bundle. Beam serves HTTPS directly. No reverse proxy, Meshnet or Tailscale is required for this LAN-only example. This replaces the earlier Certbot-plus-Nginx recommendation; those remain valid alternatives.</p>
<table><thead><tr><th>Step</th><th>Action</th></tr></thead><tbody>
<tr><td>DNS</td><td><code>beam.example.com</code> resolves to the reserved private LAN IP. Cloudflare record is DNS-only; no public forwarding or Tunnel.</td></tr>
<tr><td>Certificate issuance</td><td>Scheduled acme.sh uses Cloudflare's DNS API to prove ownership through a public TXT record. Explicitly select Let's Encrypt as the CA.</td></tr>
<tr><td>Certificate installation</td><td>acme.sh installs the full chain and private key into stable deployment paths, exposed read-only to Beam.</td></tr>
<tr><td>HTTPS requests</td><td>Stremio → <code>https://beam.example.com</code> → Beam's embedded Tomcat.</td></tr>
<tr><td>Renewal</td><td>acme.sh updates the installed files; Spring detects the changes and reloads its TLS bundle without restarting Beam.</td></tr>
</tbody></table>
<p>Spring Boot 4.2 documents reloadable PEM bundles for Tomcat and Netty. Our inspected build uses Spring Boot 4.2 and the web MVC starter. The file watcher has a configurable quiet period. This is supported framework behaviour, verified in an isolated Linux Docker test and through real example-host certificate renewal. <a href="https://docs.spring.io/spring-boot/reference/features/ssl.html#features.ssl.reloading">Spring SSL bundle documentation</a>.</p>
<h3>Illustrative Spring configuration</h3>
<pre><code>server.ssl.enabled=true
server.ssl.bundle=beam
spring.ssl.bundle.pem.beam.reload-on-update=true
spring.ssl.bundle.pem.beam.keystore.certificate=file:/run/beam-tls/fullchain.pem
spring.ssl.bundle.pem.beam.keystore.private-key=file:/run/beam-tls/privkey.pem</code></pre>
<p>Replace the existing PKCS12 server keystore properties for this deployment profile rather than mixing both configurations. Keep insecure HTTP mode off, set Beam's external URL to the HTTPS hostname, and retain secure cookies, CSRF, MFA and API-key checks. Port mapping should expose HTTPS only on the intended LAN address. The existing Tailscale setup needs an explicit migration/compatibility plan; this snippet does not change it.</p>
<h3>Illustrative acme.sh lifecycle</h3>
<p>After installing acme.sh and configuring its protected Cloudflare DNS credentials, the command shape is:</p>
<pre><code>acme.sh --issue --server letsencrypt --dns dns_cf -d beam.example.com
acme.sh --install-cert -d beam.example.com \
  --key-file /srv/beam/tls/privkey.pem \
  --fullchain-file /srv/beam/tls/fullchain.pem</code></pre>
<p>Use the matching key-type options if required by the issued certificate. The host paths above are examples; mount the certificate directory into Beam at <code>/run/beam-tls</code>. Use <code>--install-cert</code> rather than reading acme.sh's internal working directory. Maintain a renewal schedule and persistent ACME state. The DNS token belongs only to the renewal process, not the Beam container. No restart hook is needed for a correctly verified Spring watcher. <a href="https://github.com/acmesh-official/acme.sh">acme.sh installation and renewal guidance</a> · <a href="https://github.com/acmesh-official/acme.sh/wiki/dnsapi">DNS provider integrations</a>.</p>
<h3>What must be verified before publishing a runnable recipe</h3>
<p>Mount the directory rather than individual files so file replacement is visible. Give Beam read access to the private key without making it public. Validate matching key/chain material before installation and test the watcher with the actual update mechanism; its quiet period must accommodate both file writes. A successful test must show a new certificate on a fresh TLS connection while the same Beam process stays running. Include real Stremio installation, renewal scheduling, failure alerts and a recovery path. Native-image behaviour requires its own verification if adopted later.</p>
<p>Alternatives below remain available for people who already run a proxy, prefer Certbot, use a tailnet, or deliberately publish a Tunnel. Cloudflare is an example DNS provider, not a Beam dependency.</p>

<h3>A record or CNAME?</h3>
<p>Prefer <code>beam.example.com A 192.168.1.10</code> (illustrative current Beam LAN address). A normal DNS alias is also valid: <code>beam.example.com CNAME homelab.example.com</code>, with <code>homelab.example.com A 192.168.1.10</code>. Keep these records DNS-only. A CNAME target is a hostname, not an IP, URL or port.</p>
<p>Avoid <code>beam.example.com CNAME beam.local</code>. The <code>.local</code> suffix belongs to multicast DNS; ordinary recursive DNS resolution does not reliably transition into local multicast discovery through a CNAME. TV resolver behaviour should not be relied on for that chain. Use normal DNS records or a local DNS override instead. <a href="https://www.rfc-editor.org/rfc/rfc6762.html">Multicast DNS specification</a>.</p>
<p>The client URL and certificate remain <code>beam.example.com</code>, even when DNS follows an alias. DNS-01 still validates the public TXT record for that requested name. An address CNAME is distinct from delegating the ACME challenge record.</p>
<h3>Certificate activation in alternative proxy deployments</h3>
<p>A proxy deployment still needs a certificate reload hook. Direct Beam HTTPS instead uses the Spring bundle watcher; both need live renewal verification.</p>

<h2>Provider-neutral deployment and Certbot DNS plugins</h2>
<p>For a LAN-only installation, Meshnet is optional: resolve the addon hostname to Beam's LAN address (or the proxy address when using a proxy) and obtain its certificate through DNS validation. Local DNS overrides can handle routers that block private addresses in public DNS responses. This is an example architecture, not a deployed configuration.</p>
<p>Choose the plugin for the authoritative DNS host, which may differ from the domain registrar. Cloudflare is one worked example, not a Beam requirement.</p>
<table><thead><tr><th>Certbot documentation category</th><th>DNS integrations</th></tr></thead><tbody>
<tr><td>DNS plugins</td><td>Cloudflare, DigitalOcean, DNSimple, DNS Made Easy, Gehirn, Google Cloud DNS, Linode, LuaDNS, NS1, OVH, AWS Route 53, Sakura Cloud; RFC 2136 dynamic DNS updates</td></tr>
<tr><td>Third-party examples</td><td>Azure DNS, Gandi, GoDaddy, DuckDNS, Porkbun, ClouDNS, INWX, Bunny DNS, IONOS and Hetzner Cloud DNS</td></tr>
</tbody></table>
<p>Install DNS plugins separately. Third-party integrations need individual maintenance, compatibility and provider API-access checks; listing is not Beam certification. Manual DNS validation is also possible, but unattended renewal requires authentication hooks. Certbot additionally supports Apache, Nginx, webroot and standalone HTTP validation; those HTTP challenges require public validation reachability and are not the private-only recipe. <a href="https://eff-certbot.readthedocs.io/en/stable/using.html#dns-plugins">Certbot DNS plugins</a> · <a href="https://eff-certbot.readthedocs.io/en/stable/using.html#third-party-plugins">Third-party integrations</a>. Checked 1 December 2026.</p>
<h3>README deployment structure</h3>
<p>Describe Beam's requirements separately from infrastructure recipes. Lead with direct Beam HTTPS, acme.sh and reloadable PEM bundles. Then cover localhost development; LAN HTTPS with an existing proxy/certificate; LAN HTTPS with a DNS plugin; private Tailscale Serve; private Meshnet; and deliberately public Tunnel hosting. Preserve a short chooser in the README and link to full recipes.</p>
<p>Each recipe should state prerequisites, client reachability, public exposure, hostname and DNS, certificate issuance and renewal, proxy-to-Beam mapping, secret storage and actual Stremio acceptance checks. Label examples separately from tested combinations. Never suggest that a supported DNS plugin proves TV compatibility or that Beam requires a particular DNS company.</p>

<h2>Compare the HTTPS hosting options</h2>
<table><thead><tr><th>Approach</th><th>Who can reach it?</th><th>HTTPS endpoint</th></tr></thead><tbody>
<tr><td>Tailscale Serve</td><td>Authorised tailnet clients; private</td><td>Managed certificate for the node's .ts.net name, mapped to a local HTTP service</td></tr>
<tr><td>Cloudflare DNS + Meshnet + Let's Encrypt</td><td>Authorised Meshnet clients, or LAN clients with local DNS and a LAN listener</td><td>Own domain; private proxy terminates HTTPS</td></tr>
<tr><td>Cloudflare Tunnel with a published application</td><td>Public web endpoint, unless restricted by additional controls</td><td>Cloudflare HTTPS hostname forwards through an outbound tunnel to the internal service</td></tr>
</tbody></table>
<h2>Option A: private tailnet access using Tailscale Serve</h2>
<p>Serve maps a tailnet HTTPS endpoint to a local application. HTTPS certificates must be enabled; tailnet access rules apply. Clients need authorised tailnet connectivity. Serve is private; Tailscale Funnel is the separate public-exposure option. <a href="https://tailscale.com/docs/features/tailscale-serve">Tailscale Serve reference</a>.</p>
<p><strong>Verified BookStack example, 1 December 2026:</strong> a read-only check of <code>tailscale serve status</code> in LXC 121 returned:</p>
<pre><code>https://bookstack.example-tailnet.ts.net (tailnet only)
|-- / proxy http://127.0.0.1:80</code></pre>
<p>The browser reaches BookStack over HTTPS through the tailnet; Serve forwards to its local HTTP port. An analogous addon mapping is:</p>
<pre><code>Stremio with tailnet access
  → https://beam.example-tailnet.ts.net/addon/...
  → Tailscale Serve
  → http://127.0.0.1:8080/addon/...</code></pre>
<p>Illustrative setup on the intended Tailscale node: <code>tailscale serve --bg http://127.0.0.1:8080</code>. Inspect existing Serve mappings before applying it. The local port must be reachable from the Tailscale process's network namespace.</p>
<p>This mapping does not create a trusted custom-domain certificate. A CNAME from <code>beam.example.com</code> to the .ts.net name would not make that certificate valid for the custom hostname. Use the .ts.net URL or a separately configured custom-domain HTTPS proxy. TVs without tailnet access cannot use Serve merely because they share the LAN.</p>
<h2>Option B: Cloudflare Tunnel with a public hostname</h2>
<p>A published application maps a public HTTPS hostname to an internal service through <code>cloudflared</code>. No router port forwarding is needed, but the application endpoint is still reachable from the web. This differs from the DNS-only Meshnet design below. <a href="https://developers.cloudflare.com/cloudflare-one/networks/connectors/cloudflare-tunnel/routing-to-tunnel/">Cloudflare published applications</a>.</p>
<pre><code>Stremio on the internet
  → https://beam.example.com
  → Cloudflare HTTPS edge
  → outbound Cloudflare Tunnel
  → internal Beam HTTP service</code></pre>
<p>Beam API keys still protect addon requests; authentication does not make the endpoint network-private. Cloudflare Access can restrict access, but interactive login or extra authentication headers must not be assumed compatible with Stremio addon requests. This compatibility has not been tested here.</p>
<p>Cloudflare Tunnel also supports private-network deployments with authorised clients; not every tunnel is public. The alternative compared here is specifically a published application hostname. It does not meet the chosen requirement of no public application endpoint.</p>
<h2>Option C: own hostname with private Meshnet access</h2>
<p>The following worked example keeps Cloudflare in the DNS role only and uses a private HTTPS proxy. It remains a proposal, not a deployed Beam configuration.</p>

Source-checked example, 1 December 2026. This is a proposed hosting pattern, not a deployed Beam configuration. It describes how an addon can use trusted HTTPS while its application remains inaccessible from the public internet.

## What we want

Stremio installs `https://beam.example.com/addon/BEAM_KEY/CONFIGURATION_ID/manifest.json`. The key and configuration ID above are placeholders. The client keeps this hostname for manifest and stream requests; it is not redirected to a Nord hostname or raw IP.

Plain HTTP works for localhost development, but is not the home-network Stremio deployment approach. A trusted certificate must match the hostname clients use. See the [Stremio maintainer explanation](https://github.com/Stremio/stremio-features/issues/687).

## Each component's job

| Component | Purpose |
| --- | --- |
| Cloudflare DNS | Publishes the hostname's address and temporary certificate-validation records. DNS only; no Cloudflare proxy or Tunnel. |
| Meshnet | Gives authorised devices a private path to the proxy host. |
| Let's Encrypt | Issues a publicly trusted certificate for `beam.example.com`. |
| ACME client | Requests and renews that certificate using DNS validation. |
| HTTPS reverse proxy | Presents the certificate on private port 443 and forwards addon requests to Beam. |
| Beam | Serves manifests and streams; still validates API keys and configuration ownership. |

## 1. Publish the private address

The example assumes a proxy host with a working Meshnet identity and a private route to Beam. Its deployment location is still to be chosen; do not assume adding another VPN to Beam's current network namespace is conflict-free.

| DNS record | Value | Setting |
| --- | --- | --- |
| A: `beam.example.com` | Actual Meshnet IPv4 address of the HTTPS proxy host | DNS only (grey cloud) |
| TXT: `_acme-challenge.beam.example.com` | Temporary challenge value, created automatically | Removed after validation |

Do not reuse rttv's address unless the proxy is deliberately hosted there. Do not create a public IPv6 route via an unintended AAAA record.

DNS-only means Cloudflare answers DNS queries but does not carry the HTTP requests. Publishing a Meshnet address does not give arbitrary internet clients a route into Meshnet. [Cloudflare proxy-status documentation](https://developers.cloudflare.com/dns/proxy-status/)

## 2. Obtain the certificate without opening Beam publicly

The ACME client uses **DNS-01**, not HTTP-01. It needs outbound access to Let's Encrypt and Cloudflare, but Let's Encrypt does not need an inbound connection to Beam. [Let's Encrypt challenge documentation](https://letsencrypt.org/docs/challenge-types/#dns-01-challenge)

| Step | From → To | Example action |
| --- | --- | --- |
| 1 | ACME client → Let's Encrypt | Request certificate for `beam.example.com`. |
| 2 | Let's Encrypt → ACME client | Return DNS challenge information. |
| 3 | ACME client → Cloudflare API | Create TXT `_acme-challenge.beam.example.com` with the calculated challenge value. |
| 4 | Let's Encrypt → Public DNS | Look up the TXT record and verify domain control. No request goes to Beam. |
| 5 | ACME client ↔ Let's Encrypt | Complete issuance and download the certificate chain; the private key stays on the issuing host. |
| 6 | ACME client → Proxy | Install certificate/key and reload safely; remove the temporary TXT record. |

Use a Cloudflare API token restricted to the `example.com` zone, with DNS edit and any zone-read permission required by the chosen ACME integration. Do not use the global API key. Store it as a protected secret available only to the certificate automation. Zone-scoped DNS edit is broader than a single record. [Cloudflare token documentation](https://developers.cloudflare.com/fundamentals/api/get-started/create-token/)

This uses a publicly trusted certificate, not a Cloudflare Origin CA certificate intended for a Cloudflare-proxied origin.

## 3. Serve the addon over private HTTPS

The following flow is a rendered table, so it is readable directly in BookStack without a Mermaid renderer.

| Step | Request path | What happens |
| --- | --- | --- |
| 1 | Stremio → DNS | Resolve `beam.example.com` to the proxy's Meshnet IP. |
| 2 | Stremio → Meshnet → Proxy:443 | Connect using authorised Meshnet access. TLS validates the certificate against `beam.example.com`. |
| 3 | Proxy → Beam over internal HTTP | Forward the original addon path. Keep the upstream private. |
| 4 | Beam → Proxy → Stremio | Authenticate the Beam key, enforce ownership, and return manifest or stream JSON over HTTPS. |

Meshnet remote-access permission allows a linked peer to connect to services on the host. Being linked is not a substitute for checking those permissions and the host firewall. [Meshnet remote-access documentation](https://meshnet.nordvpn.com/features/explaining-permissions/remote-access-permissions)

For a TV without Meshnet at home, an alternative is a local DNS override for the same hostname pointing to the proxy's LAN address, plus a LAN HTTPS listener. The certificate remains valid because the hostname is unchanged. The TV must actually use that local resolver. Outside the home, it needs the authorised private network path.

## 4. Keep it private and maintain it

Bind or firewall the HTTPS listener to the intended Meshnet interface and, if required, the LAN. Do not add router port forwarding, a public tunnel or a publicly reachable IPv6 listener. Expose only addon routes if management should stay on Tailscale. Suppress credential-bearing URL logging. Beam authentication remains necessary even inside Meshnet.

Schedule certificate renewal, automate the DNS challenge again, reload the proxy after renewal, and monitor failures and expiry. Preserve the ACME account and certificate storage. The exact proxy/ACME package and renewal mechanism are implementation choices still to be selected.

The service is private, but its name is not secret: public DNS and certificate-transparency logs can reveal the hostname. No private API keys belong in DNS records or certificates.

## Acceptance checks before calling it working

1. An authorised client resolves the hostname to the expected private address.
2. HTTPS validates without bypassing certificate checks, using the full certificate chain and correct hostname.
3. A valid addon URL returns a manifest; invalid Beam keys are rejected. Do not paste real installation URLs into documentation.
4. Install and request a stream in actual Windows Stremio and the intended TV client. An HTTP 200 from a command-line probe alone is insufficient.
5. From an unrelated public network without Meshnet, the application cannot be reached; verify both IPv4 and IPv6 exposure.
6. Exercise renewal using the chosen client's supported test mechanism and confirm the proxy loads renewed certificates.

## Existing rttv comparison

Read-only checks on 1 December 2026 confirmed `rttv.example.com` resolves to a Meshnet address, serves HTTP 200 on port 8901, and has no HTTPS listener on 443. TLS on 8901 fails. Its private DNS/Meshnet pattern is reusable; HTTPS issuance and termination would be an additional component for Beam. This example does not change rttv, its DNS, or its certificate setup.
