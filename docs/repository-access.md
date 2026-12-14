# Repository access and contribution policy

Beam became public on 14 December 2026 with owner authorisation. Source and release downloads are available without collaborator access. Public source does not require exposing a running Beam instance to the internet.

Contributors open pull requests from forks. The repository owner (`ctf2009`) and GitHub Dependabot (`dependabot[bot]`) may use branches in this repository. This exception concerns PR source only; it does not waive tests or other main-branch rules.

The metadata-only **PR source** check runs from the base branch using `pull_request_target`. It never checks out PR code, invokes PR-controlled scripts, or uses secrets. The normal `pull_request` workflow builds and tests proposed code with read-only permissions. GitHub blocks `pull_request_target` by default on public repositories, so an active Actions event policy allows it only for `.github/workflows/pr-source.yml`. Its definition is in `.github/pr-source-actions-policy.json`; it does not allow the event for other workflows.

## Protection status

The active **Protect main** ruleset applies to `main`, with no bypass actors. It requires:

- A pull request before merging.
- Passing `jvm` and `PR source` checks from GitHub Actions.
- The branch to be up to date with main.
- All review conversations to be resolved.
- No force pushes or branch deletion.

The owner and Dependabot are exempt only from the fork requirement. They still follow the protected PR workflow. The ruleset definition is in `.github/main-ruleset.json`.

No approval count is required because the owner cannot approve their own PR. This does not implement a merge queue; up-to-date checks validate against current main, not other pending PRs.

Anyone can read or fork this public repository. Collaborator access is not needed for downloads or fork-based contributions. Grant write access only when intended. Private vulnerability reporting is enabled through the Security tab.

## History cleanup and repository replacement

On 13 December 2026, history was rewritten to remove retired host-specific files and replace personal infrastructure details with generic examples. On 14 December, the personal onboarding handoff was also removed from retained history. Commit structure was preserved; affected commit IDs changed. The application source tree was verified unchanged by the filtering. Gitleaks reported no detected secrets; this is a scan result, not a guarantee that no sensitive information exists.

The owner authorised deleting and recreating this repository privately at the same name to remove the original repository's retained pull-request references. Only cleaned main history was transferred; old PR discussions, Actions history and release records were not migrated. There is no secondary GitHub archive. Local recovery bundles and old release downloads remain private and must never be uploaded.

Existing clones should be replaced with fresh clones, preserving uncommitted work separately. Do not merge old branches or push old tags back into the replacement repository. The maintainer's working checkout is aligned with the replacement; other checkouts need deliberate migration.

Release v0.1.1 is rebuilt from the replacement repository through the native publication workflow, so its source provenance and CI evidence refer to the new repository. Historical validation observations in the documentation are distinct from this new build; their old run URLs are no longer evidence that can be opened here.

The cleaned history and current build checks were verified before publication; branch protection was enabled when the repository became public. Repository recreation does not imply global erasure of copies held outside this repository.
