# Contributing

Start with the [README](README.md) and [current limitations](docs/limitations.md).
Open contributions from a fork; the owner and Dependabot may use same-repository branches. See [repository access and protection status](docs/repository-access.md). Report vulnerabilities privately as described in the [security reporting policy](.github/SECURITY.md).
Use Java 21, Node.js 24 and the checked-in Gradle wrapper:

```sh
(cd frontend && npm ci)
sh ./gradlew test bootJar --console=plain
```

Gradle includes frontend TypeScript checking and bundling. See [native builds](docs/native-build.md) for isolated native smoke tests. Use disposable storage and fixtures, not live provider accounts or databases.

Keep changes focused. Describe the problem, resulting behaviour and validation in pull requests. Matching changes need positive and rejection examples, including cache hits. Preserve cached-only playback, ownership, CSRF and encryption boundaries. Never commit API keys, addon installation URLs, databases, master keys or certificates.

Provider implementations belong behind the provider interface. Public CI must not require production credentials. Documentation distinguishes proposed, implemented, tested and deployed behaviour.

Contributions are under the MIT licence. Dependencies retain their own licences.
