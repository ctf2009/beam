# Repository access and contribution policy

Beam remains private until its owner explicitly authorises publication. Do not change visibility as part of release automation or maintenance.

Contributors open pull requests from forks. The repository owner (`ctf2009`) and GitHub Dependabot (`dependabot[bot]`) may use branches in this repository. This exception concerns PR source only; it does not waive tests or other main-branch rules.

The metadata-only **PR source** check runs from the base branch using `pull_request_target`. It never checks out PR code, invokes PR-controlled scripts, or uses secrets. The normal `pull_request` workflow builds and tests proposed code with read-only permissions.

## Protection status

The current private repository's GitHub plan does not support branch rulesets. GitHub returned HTTP 403 requesting GitHub Pro or public visibility. Consequently the source check can report failure, but cannot currently prevent a collaborator with write access from merging or pushing directly. Only the owner currently has collaborator access. These are prepared controls, not enforced main-branch protection.

Once the account supports private branch protection (or publication is explicitly authorised):

1. Confirm the Actions policy permits this metadata-only `pull_request_target` workflow. GitHub may block that event by policy; do not weaken restrictions on untrusted code execution to fix it.
2. Exercise a same-repository owner PR and confirm both `jvm` and `PR source` checks run.
3. Apply `.github/main-ruleset.json` with the GitHub rulesets API. Check for an existing ruleset before creating one.
4. Verify the persisted rules and their checks. They require PRs, up-to-date passing checks and resolved conversations, and prohibit deletion and force pushes. There is no bypass list.

No approval count is required because the owner cannot approve their own PR. This does not implement a merge queue; up-to-date checks validate against current main, not other pending PRs.

On personal private repositories, invited collaborators receive write access. Read-only collaborators require an organisation repository with suitable roles. Do not invite users expecting view-only access to this personal repository.

## History cleanup and repository replacement

On 13 December 2026, history was rewritten to remove retired host-specific files and replace personal infrastructure details with generic examples. On 14 December, the personal onboarding handoff was also removed from retained history. Commit structure was preserved; affected commit IDs changed. The application source tree was verified unchanged by the filtering. Gitleaks reported no detected secrets; this is a scan result, not a guarantee that no sensitive information exists.

The owner authorised deleting and recreating this repository privately at the same name to remove the original repository's retained pull-request references. Only cleaned main history was transferred; old PR discussions, Actions history and release records were not migrated. There is no secondary GitHub archive. Local recovery bundles and old release downloads remain private and must never be uploaded.

Existing clones should be replaced with fresh clones, preserving uncommitted work separately. Do not merge old branches or push old tags back into the replacement repository. The maintainer's working checkout is aligned with the replacement; other checkouts need deliberate migration.

Release v0.1.1 is rebuilt from the replacement repository through the native publication workflow, so its source provenance and CI evidence refer to the new repository. Historical validation observations in the documentation are distinct from this new build; their old run URLs are no longer evidence that can be opened here.

The repository remains private. Before publication, verify the cleaned history, current release checks and protection settings. Repository recreation does not imply global erasure of copies held outside this repository.
