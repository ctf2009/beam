# Certificates with acme.sh

Shared by the native and Docker quick starts. Example platform: Linux with cron, OpenSSL and a shell. Replace `beam.example.com` and the email address with your values. Run certificate management as root in this example; keep its state and token private.

## 1. Configure DNS and install acme.sh

Create a DNS-only A record for your hostname pointing to your server's reserved private IP. Clients need a route to that IP. DNS-01 proves ownership by creating a public TXT record; no inbound internet port to Beam is needed.

Install acme.sh following its [installation instructions](https://github.com/acmesh-official/acme.sh#1-how-to-install). Use a dedicated protected installation, for example `/root/.acme.sh`. The installer normally adds a renewal cron job; confirm it exists with `crontab -l`. Do not also enable a second renewal scheduler.

## 2. Issue a certificate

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

## 3. Install certificates into Beam's watched directory

From the Beam checkout, install the generic validation hook:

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
