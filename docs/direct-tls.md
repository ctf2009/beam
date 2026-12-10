# Direct TLS

Beam serves HTTPS directly using Spring Boot's reloadable PEM bundle. A proxy is optional.

Start with [Native + acme.sh](getting-started-native.md) or [Docker + acme.sh](getting-started-https.md). Both share the [certificate issuance and renewal guide](acme.md).

The `direct-tls` profile reads `fullchain.pem` and `privkey.pem` from BEAM_TLS_DIRECTORY (default /run/beam-tls). It enables reload-on-update with a five-second quiet period. Keep the containing directory mounted, rather than individual files. The install hook validates the pair before replacement and preserves permissions for the app user.

Certificate reload was verified in the isolated native smoke test without a process restart. Check the served certificate after renewal and monitor ACME failures. Self-signed certificates used in tests are not a recommendation for Stremio clients.
