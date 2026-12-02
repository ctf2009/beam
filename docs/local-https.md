# Local HTTPS
This describes the optional separate Windows JVM setup. The primary Docker instance uses trusted
Tailscale HTTPS at https://beam.example-tailnet.ts.net; no localhost certificate import is needed there.
Beam's UI requires HTTPS so Secure session cookies behave as they will in deployment.
The helper generates a self-signed localhost leaf certificate, not a general-purpose certificate authority.
Its SANs are localhost and 127.0.0.1. Private material is stored in ignored .local/localhost.p12;
the keystore password is in protected .local/launch.json. Do not commit or share these.

The setup action imports the public certificate into the current Windows user's trusted Root store.
Windows asks for consent. This is a machine-setting change; it is optional and must be explained first.
On 29 November 2026 Chris cancelled the initial import prompt. No trust installation was confirmed.
Do not retry silently. Building and automated MockMvc tests do not need certificate trust.
A scoped HTTP probe can trust only this certificate using curl --cacert .local/localhost.crt.

Browsers or Stremio may use a different trust store; installation compatibility must be tested.
Do not disable certificate validation in the app or bypass a browser warning automatically.
localhost is only this computer, never a usable TV/homelab address.

To remove a certificate that was deliberately trusted, use Windows Manage User Certificates,
Trusted Root Certification Authorities, locate the exact Beam localhost certificate and verify its
thumbprint against .local/localhost.crt before removing it. Never remove other localhost certificates.
