# Dependency maintenance

## Review policy

Dependabot opens weekly updates; changes are reviewed rather than automatically merged. Keep Java 21 for JVM builds/runtime and Node 24 for frontend builds until a deliberate platform upgrade is validated. GraalVM 25 is the separate native compiler toolchain.

Docker major-version updates for Node and Temurin are ignored by Dependabot; compatible updates remain eligible. A passing JVM workflow does not validate changes to Dockerfile.native or the benchmark image.

Frontend changes require typechecking and a production bundle. Kotlin, Gradle and native build changes also require a native compile and the isolated executable smoke test. The native candidate workflow verifies the packaged executable hash matches the smoke-tested executable.

## December 2026 review

Reviewed together: Actions setup-java, upload-artifact, setup-node and checkout; font packages; Vite 8.4.1; TypeScript 7.0.2; Kotlin 2.5.0; Gradle 9.9.3.

TypeScript 7 exposed missing declarations for side-effect CSS imports. The Vite client type reference supplies these asset types without disabling strict checking. Vite 8 changes its default browser target, so the previous Chrome 107, Edge 107, Firefox 104 and Safari 16 baseline is explicit in vite.config.ts. Gradle tracks frontend configuration files as build inputs so changing that configuration cannot leave a stale bundle.

Rejected PR #3: it changed the application image to Java 24 and the benchmark to Java 25 while the project targets Java 21. Rejected PR #6: Node 25 is end-of-life; Node 24 remains supported. These changes were not required to update the other dependencies.

Sources: [Node release status](https://nodejs.org/en/about/previous-releases), [Vite 8 migration](https://vite.dev/guide/migration). These dependency changes do not themselves authorize deploying a new application build.

## Validation — 11 December 2026

Combined application/build/workflow revision: `8e333af05f5240619fe46cb3309b3e13e1913379`.

- Local full JVM suite: 147 tests, 146 passed, one optional live test skipped; frontend production build and JAR packaging passed.
- Historical JVM checks (run 48742428574 in the previous repository): tests, frontend build, JVM Docker build and artifact upload passed.
- Historical native candidate (run 48742438860 in the previous repository): native compilation, all ten grouped executable smoke checks, packaging/hash comparison and artifact upload passed. Native compilation took 9m48s; full Gradle build took 12m7s on that fresh runner.
- Native smoke uses disposable data and synthetic provider links with networking disabled. It covers both manifests/cache serialization, security, MFA, persistence and TLS reload; it does not claim live upstream playback acceptance for these dependency changes.

PRs #1, #2, #4, #5, #7, #8, #9 and #10 are integrated together after validation. PRs #3 and #6 are closed without merging. The home deployment is unchanged.

The repository was replaced on 14 December 2026. Those historical runs and PR numbers belong to the previous repository and are no longer available here. Use the current release notes for fresh validation provenance.
