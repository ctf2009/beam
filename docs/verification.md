# Verification

Use disposable state, loopback listeners and fixture credentials for local checks. Do not reuse a deployment's VPN identity or database.

## JVM and frontend

Run `npm ci` in frontend, followed by `sh ./gradlew test bootJar` from the repository root. Gradle builds the UI and runs backend tests. On Windows use scripts/beam.ps1.

## Native

See [native build evidence](native-build.md) and scripts/test-native.py. The isolated smoke harness covers bootstrap, authentication, security, persistence, serialization, MFA and certificate reload using synthetic provider data. It is separate from live playback acceptance.

## Portable deployment

The native Compose example was exercised with disposable volumes, loopback HTTPS and a locally trusted test certificate. Session HTTP 200 was verified, then temporary resources were removed. Use a publicly trusted certificate for Stremio clients.

## Acceptance boundaries

Real native playback has been confirmed on a reference installation. Both providers passed scripted stream/cache/media-range checks. These checks do not prove every title, indexer or platform. Current exclusions and remaining work are in [limitations](limitations.md). Host-specific deployment and migration records are maintained outside this repository.
