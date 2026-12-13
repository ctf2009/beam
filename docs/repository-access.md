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

## History cleanup and publication gate

On 13 December 2026, branch and tag histories were rewritten to remove retired host-specific files and replace personal infrastructure details with generic examples. Commit structure was preserved; commit IDs changed. The current source tree was verified unchanged by the rewrite itself. Gitleaks reported no detected secrets before or after the rewrite; that is a scan result, not a guarantee that no sensitive information exists.

GitHub still retains original commits through historical pull-request references and cached commit access. This was verified after the branch/tag rewrite. A normal force push cannot rewrite those GitHub-managed references. Before making this repository public, resolve those retained references with GitHub where possible, or publish the cleaned history into a new repository while retaining this one privately. Do not treat the current cleanup as proof that GitHub has erased the original history.

Existing clones should be replaced with fresh clones, preserving any uncommitted work separately. Do not merge an old branch into the rewritten history. The maintainer retains a private offline recovery bundle; do not upload it.

The existing prerelease assets retain their original build provenance and checksums. Its tag now references the corresponding sanitised commit; release notes record that mapping. The assets were not rebuilt or silently replaced. A future public release should be built afresh from the cleaned history and include the latest setup documentation.
