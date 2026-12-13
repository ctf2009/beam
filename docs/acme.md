# Certificates with acme.sh

Shared by the native and Docker quick starts. Example platform: Linux with cron, OpenSSL and a shell. Replace `beam.example.com` and the email address with your values. Run certificate management as root in this example; keep its state and token private.

## 1. Configure DNS and install acme.sh

Create a DNS-only A record for your hostname pointing to your server's reserved private IP. Clients need a route to that IP. DNS-01 proves ownership by creating a public TXT record; no inbound internet port to Beam is needed.

Install acme.sh following its [installation instructions](https://github.com/acmesh-official/acme.sh#1-how-to-install). Use a dedicated protected installation, for example `/root/.acme.sh`. The installer normally adds a renewal cron job; confirm it exists with `crontab -l`. Do not also enable a second renewal scheduler.

## 2. Issue a certificate

Choose the provider that hosts your domain's authoritative DNS, which may differ from the company where you registered the domain. These examples change only certificate issuance; every provider uses the same installation hook in step 3.

Register your Let's Encrypt account once, using your real email address:

```sh
/root/.acme.sh/acme.sh --register-account --server letsencrypt -m you@example.com
```

### Cloudflare

For Cloudflare, create an API token scoped to the relevant zone with Zone DNS Edit and Zone Read permissions. Obtain the account and zone IDs from Cloudflare. In a root Bash session, read the token without displaying it or putting its value in shell history:

```bash
read -rsp 'Cloudflare API token: ' CF_Token; echo
export CF_Token
export CF_Account_ID='YOUR_ACCOUNT_ID'
export CF_Zone_ID='YOUR_ZONE_ID'
/root/.acme.sh/acme.sh --issue --server letsencrypt --dns dns_cf \
  -d beam.example.com --keylength ec-256
unset CF_Token
```

Register the ACME account with your email if prompted. acme.sh saves DNS credentials for unattended renewal: protect its directory and backups. Other DNS providers use their own plugin/environment settings; see the [DNS API guide](https://github.com/acmesh-official/acme.sh/wiki/dnsapi).

### Amazon Route 53

Use a public hosted zone for ACME validation, even when the service's A record points to a private address. Create a dedicated IAM identity with permissions to discover the zone and change its challenge TXT records. Use the scoped policy examples in the [acme.sh Route 53 guide](https://github.com/acmesh-official/acme.sh/wiki/How-to-use-Amazon-Route53-API); do not grant an administrator policy for certificate renewal.

```bash
read -rp 'AWS access key ID: ' AWS_ACCESS_KEY_ID
read -rsp 'AWS secret access key: ' AWS_SECRET_ACCESS_KEY; echo
export AWS_ACCESS_KEY_ID AWS_SECRET_ACCESS_KEY
/root/.acme.sh/acme.sh --issue --server letsencrypt --dns dns_aws \
  -d beam.example.com --keylength ec-256
unset AWS_ACCESS_KEY_ID AWS_SECRET_ACCESS_KEY
```

This example uses an IAM access key, not short-lived session credentials. Protect saved credentials and plan key rotation. The upstream guide also covers alternative credential arrangements.

### DigitalOcean DNS

Create a personal access token with `domain/read` and `domain/update` scopes. The zone must be managed by DigitalOcean DNS. See the [upstream DigitalOcean instructions](https://github.com/acmesh-official/acme.sh/wiki/dnsapi#20-use-digitalocean-api-native).

```bash
read -rsp 'DigitalOcean API token: ' DO_API_KEY; echo
export DO_API_KEY
/root/.acme.sh/acme.sh --issue --server letsencrypt --dns dns_dgon \
  -d beam.example.com --keylength ec-256
unset DO_API_KEY
```

### Other providers

acme.sh supports many more DNS APIs, including Azure DNS, Google Cloud DNS, OVH, Hetzner and DuckDNS. Use its [full DNS provider catalogue](https://github.com/acmesh-official/acme.sh/wiki/dnsapi) and [additional providers](https://github.com/acmesh-official/acme.sh/wiki/dnsapi2) to find the correct plugin, credentials and permissions. If your DNS provider has no suitable API, review [DNS alias mode](https://github.com/acmesh-official/acme.sh/wiki/DNS-alias-mode) rather than relying on manual TXT updates for unattended renewal.

Examples were checked against upstream documentation; no certificates were issued against these example domains or third-party accounts. Never put DNS credentials into Beam's configuration or Git. acme.sh manages them separately for renewal.

## 3. Install certificates into Beam's watched directory

From the extracted setup bundle or Beam checkout, install the generic validation hook:

```sh
install -m 0755 deploy/install-tls-certificate.sh /usr/local/sbin/beam-install-tls
install -d -m 0700 /var/lib/beam-acme-staging
```

For Docker, the certificate reader is UID/GID 10001. For the native service, replace these two numbers with `id -u beam` and `id -g beam` after creating its service account.

```sh
/root/.acme.sh/acme.sh --install-cert -d beam.example.com --ecc \
  --key-file /var/lib/beam-acme-staging/privkey.pem \
  --fullchain-file /var/lib/beam-acme-staging/fullchain.pem \
  --reloadcmd '/usr/local/sbin/beam-install-tls beam.example.com /var/lib/beam-acme-staging /etc/beam/tls 10001 10001'
```

The hook checks expiry, hostname and certificate/key correspondence before copying the pair into `/etc/beam/tls`. It sets directory/file ownership and permissions for Beam. acme.sh repeats the saved installation and hook after renewal. Do not point Beam into acme.sh's internal certificate storage.

Spring watches the installed directory and reloads after its quiet period. No app restart is requested by this hook. Check renewal logs, investigate failures, and verify the certificate served on a fresh connection after renewal. DNS changes and issuance need a real domain; the examples are not automatically executed by Beam.
