# Native executable proof

Local compatibility experiment, 9 December 2026. This is separate from publishing releases or deploying the home server.

## Build and test

Requires Docker with Linux containers. The build uses Node 24 for the UI and GraalVM Community 25 for the native executable. Normal JVM builds remain Java 21; native tooling is activated only with `-PbeamNative=true`.

```sh
docker build -f Dockerfile.native --target smoke -t beam-native-smoke:local .
docker run --rm --network none --memory 768m --cap-drop ALL --security-opt no-new-privileges:true beam-native-smoke:local
```

The smoke image adds Python and OpenSSL solely to test the executable. It runs as UID 10001, creates disposable data/certificates, and has no access to the live database, encryption key or provider accounts. Network isolation permits loopback HTTPS but blocks external provider access. No host port is published and no system certificate trust is changed.

Export the executable or build the application-only runtime image:

```sh
docker build -f Dockerfile.native --target artifact --output type=local,dest=.local/native-artifact .
docker build -f Dockerfile.native --target runtime -t beam-native:local .
```

The exported `beam` is a Linux executable, not a Windows program or a fully static binary. The runtime image contains no JVM. Both still need the same application data, master-key and HTTPS configuration as the JVM application. `JAVA_TOOL_OPTIONS` is a JVM setting: do not assume it configures the native executable.

The native compiler is capped at four threads and a 6 GB heap. These are build resources, not runtime requirements. A clean build also downloads toolchains and dependencies; do not build on the small live server.

## Compatibility changes

- Spring Boot 4.2 requires GraalVM 25 or newer. Native Build Tools is pinned to the version actually available in the Gradle plugin registry.
- Internal cache/history JSON types have explicit binding reflection hints. They are not automatically discovered from controller method signatures. The shared SQLite KV cache remains explicit code, not Spring `@Cacheable`.
- AOT freezes the servlet bean graph. Native operator commands retain that graph with the HTTP connector disabled (`server.port=-1`), rather than changing to a non-web context. The ordinary JVM CLI retains its previous non-web startup.
- Existing Mockito-backed tests remain JVM tests. Native acceptance is a separate black-box CLI/HTTP test of the actual compiled application, not a claim that the entire JUnit suite ran natively.

## Where Spring documents hint registration

The implementation follows [Spring Boot's Custom Hints section](https://docs.spring.io/spring-boot/reference/packaging/native-image/advanced-topics.html#packaging.native-image.advanced.custom-hints) and [Spring Framework's Runtime Hints guide](https://docs.spring.io/spring-framework/reference/core/aot.html#core.aot.hints).

`@RegisterReflectionForBinding(StreamEntry::class)` registers a model and its nested property types for JSON binding. For types selected programmatically, implement `RuntimeHintsRegistrar`, call `hints.reflection().registerType(...)`, and attach it with `@ImportRuntimeHints` on a Spring bean/configuration.

The first native manifest request failed with `KotlinReflectionInternalError: Unresolved class: kotlin.collections.EmptyList`. `KotlinCollectionHints` registers the actual classes returned by `emptyList().javaClass`, `emptySet().javaClass` and `emptyMap().javaClass`, with constructor/method/field access, and includes Kotlin built-in metadata resources. This covers those concrete empty collection implementations, not every possible collection type. The subsequent native manifest and cache tests passed.

## Acceptance scope

`scripts/test-native.py` checks interactive admin bootstrap/recovery, no CLI HTTP listener, SQLite WAL, bundled UI, Argon2 login, required password changes, role isolation, secure cookies, CSRF/origin rejection, both provider manifests, AES-GCM storage, synthetic private-cache deserialization, encrypted search history readback, restart persistence, MFA enrolment and certificate replacement without restarting the process.

Synthetic stream URLs are never played. This does not establish live Premiumize/TorBox playback, cold discovery compatibility, production capacity or an exact performance gain over the JVM. Native release acceptance must retain those separate gates.

## Results

Passed locally on Linux amd64 in Docker Desktop on 9 December 2026:

- All ten grouped native smoke checks passed, with no JVM installed and external networking disabled.
- HTTPS session readiness: 0.775 seconds initially, 0.778 seconds after restart. These are individual observations, not a comparative benchmark.
- Process RSS after the exercised smoke workload: 214496 KiB (about 209.5 MiB), inside a 768 MiB container limit.
- Executable: 133106760 bytes (about 126.9 MiB), SHA-256 `c6f55538ea35d5fad366dea285f3254e7a50a56b027546040636e060d5075cb4`.
- Native compilation: 4m 15s; complete Gradle native build: 5m 24s with cached dependencies. Compiler peak RSS: 5.61 GB.
- JVM regression: 147 tests, 146 passed and one optional live test skipped; frontend typecheck/build and JAR packaging passed.
- Exported executable: `.local/native-artifact/beam`. Application-only image: `beam-native:local`. The tested image was deployed to reference server on 10 December 2026; neither artifact is publicly published.

The runtime image uses Debian Bookworm, UID 10001, no JVM, and resolves its libc/libz dependencies successfully. The smoke stage adds test tools; those tools are absent from the runtime stage. This is a GraalVM build of the Kotlin/JVM application, not a Kotlin/Native rewrite.

Raw local evidence: `.local/native-build.log`, `.local/native-smoke.log`, `.local/native-jvm-regression.log`. A portable copy of the [successful smoke output](evidence/native-smoke-2026-12-09.txt) is included with these docs. The application-only image also returned session HTTP 200 as UID 10001 with a read-only root filesystem and disposable data/key/tmp mounts; that extra check used loopback-only HTTP, not the live deployment.

## Native versus JVM startup

Five samples per runtime per database state (20 fresh processes), alternating runtime order. Both ran inside the same Ubuntu Jammy container with two CPUs, 768 MiB container memory, a 256 MiB maximum heap, identical application settings and the same locally trusted test certificate. Native used GraalVM CE 25.0.2; JVM used Temurin 21.0.13.1. Different runtimes/GC implementations are part of this comparison.

Timing starts before process launch and ends at a verified HTTPS `/api/auth/session` 200 response, polled every 25 ms. RSS is sampled two seconds after readiness. The existing database has an initialized schema but no production data. OS filesystem caches were not flushed; these are fresh-process startup tests, not cold-machine benchmarks. No provider calls or playback load were included.

| Database state | Native median readiness | JVM median readiness | Native median idle RSS | JVM median idle RSS |
| --- | --- | --- | --- | --- |
| New, empty storage | 1.105 s | 8.386 s | 186.1 MiB | 275.6 MiB |
| Initialized schema | 0.800 s | 8.141 s | 184.9 MiB | 276.7 MiB |

For the initialized-schema runs, native reached readiness about 10.2 times sooner and used about 33% less idle process RSS. Native readiness ranged 0.668–1.018 seconds; JVM ranged 8.057–8.654 seconds. This small local benchmark does not establish production memory capacity or steady-state throughput.

Actual Spring log messages from the runs closest to each initialized-schema readiness median:

```text
Native: Started BeamApplicationKt in 0.772 seconds (process running for 0.778)
JVM:    Started BeamApplicationKt in 6.707 seconds (process running for 7.541)
```

Spring's log timing is not the HTTPS readiness timing: process launch and serving the first request add work outside its measurement. Full original log lines, toolchain version, binary/JAR hashes and all samples are in [the benchmark report](evidence/native-startup-2026-12-09.json).

To reproduce after building the current JAR and `beam-native:local`:

```sh
docker build -f Dockerfile.native-benchmark -t beam-startup-benchmark:local .
docker run --name beam-startup-benchmark --network none --cpus 2 --memory 768m --cap-drop ALL --security-opt no-new-privileges:true beam-startup-benchmark:local
docker cp beam-startup-benchmark:/results/startup.json ./startup.json
docker rm beam-startup-benchmark
```

This benchmark image intentionally contains both the JVM and native executable. It is only a measurement harness, not the deployment image. Its disposable files are confined to the container.



## Runtime acceptance

Native playback has been confirmed on a reference installation. Scripted checks also exercised both providers, private-cache miss/hit behaviour and HTTP 206 media ranges. The runtime uses the same database/key and certificate interfaces as JVM builds. See the portable installation guides; host-specific recovery information is maintained outside this repository.
