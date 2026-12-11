# Native packages and GitHub releases

Download packages from [GitHub Releases](https://github.com/ctf2009/beam/releases). The repository remains private: only people with repository access can download them. Initial release: v0.1.0, marked prerelease. No deployment is triggered by publication.

## Download contents

| Asset | Purpose |
| --- | --- |
| beam-VERSION-linux-amd64.tar.gz | Native executable and MIT licence; no JVM needed. |
| beam-VERSION-native-linux-amd64-image.tar.gz | Loadable Docker image tagged beam:VERSION-native. |
| beam-VERSION-setup.tar.gz | Compose, environment example, ACME installation hook, README and guides. |
| SHA256SUMS | Checksums for the three archives and source identifier. |
| SOURCE_COMMIT | Exact commit used to build the packages. |

The executable targets Linux amd64, with Debian 12 as the tested runtime baseline. It is dynamically linked and needs compatible libc/libz and system CA certificates. Windows, macOS and arm64 builds are not provided. Docker images include runtime dependencies. GHCR publication and additional platforms remain future work.

Download all release assets to a fresh directory, then run `sha256sum --check SHA256SUMS` before extracting or loading them. GitHub's automatically generated source archives are separate from these runtime packages.

## Publish another release

1. Change the literal version in build.gradle.kts and update installation examples when appropriate. The current JAR filename in Dockerfile/.dockerignore/scripts must be updated consistently if the version changes; automated JAR path versioning remains follow-up work.
2. Push the reviewed commit to main.
3. Run the **Native packages** workflow on main, with publish=true and tag=vVERSION.
4. Both JVM checks and native compilation/smoke tests must pass. The workflow packages the tested executable and verifies its hash against the smoke image.
5. A separate job downloads only this run's artifacts, checks SHA256SUMS and SOURCE_COMMIT, creates a draft prerelease, uploads packages and then publishes it. Existing tags/releases are rejected rather than overwritten.

Example:

```sh
gh workflow run native.yml --repo ctf2009/beam --ref main -f publish=true -f tag=v0.1.0
```

The manual workflow can also run with publish=false to create short-lived Actions artifacts without a release. Build jobs have read-only repository permissions; only the publication job has contents:write and actions:read. There is no production credential or deployment step.

If upload fails after draft creation, the draft remains unpublished. Inspect it and resolve the interrupted upload deliberately; the workflow will not silently overwrite it on retry.

## Verification boundaries

The JVM suite includes frontend typechecking/build, backend tests and JVM Docker packaging. The native smoke harness checks bootstrap, authentication, CSRF, provider manifests, encrypted caches, persistence, MFA and TLS reload with disposable data and networking disabled. This validates the executable, not live provider availability or every media title.

Each release links to its validation run and commit. See [native measurements](native-build.md) and [known limitations](limitations.md). Native image means an executable; a Docker image is one way to distribute that executable.
