# Tailscale Serve alternative

Use a dedicated Tailscale identity for Beam. Do not copy or concurrently start an existing deployment's VPN state.

The optional `compose.yaml` example runs the JVM app and Tailscale in a shared network namespace. Build the JAR first, set BEAM_PUBLIC_URL to your assigned Tailscale HTTPS name, and use a fresh Compose project/volumes. The app binds to loopback; Tailscale Serve proxies to it and supplies trusted HTTPS. Configure Serve to use http://127.0.0.1:8080 and enable HTTPS certificates in the tailnet as required.

Only tailnet-connected clients (or suitably routed clients) can reach that endpoint. No Funnel is needed. VPN membership does not replace Beam login or addon-key authentication.

For clients without tailnet access, prefer the [private DNS + direct TLS setup](getting-started-https.md). If combining Serve with direct TLS, configure the upstream scheme and listener deliberately; do not reuse a personal deployment's Serve state.
