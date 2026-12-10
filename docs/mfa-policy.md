# MFA policy

Deployed to reference server on 8 December 2026.

Admin ? Security provides independent `requireAdminMfa` and `requireUserMfa` switches, both false by default. This also applies on upgrade when no policy exists. The SQLite `mfa_policy` singleton persists the settings and revision. Saved authenticator secrets are retained when requirements are disabled.

With the role requirement off, login and reauthentication need only the password; mandatory temporary-password changes still apply. With it on, enrolled accounts verify a TOTP code and unenrolled accounts enrol after any required password change. Invalid required MFA never falls back to password-only access.

Changing a role requirement increments its accounts' authentication epochs in the same transaction as the policy update and audit event. Full sessions and pending challenges are invalidated at their next request. Changing the admin setting signs the admin out. Changing only user policy leaves the admin session intact. Saving unchanged values does not invalidate sessions.

Only an authenticated admin can read or change the settings. PUT requires CSRF and recent authentication (five minutes) under the policy that is currently active. Reauthentication rotates the session/CSRF; the UI refreshes the token before retrying the action.

The admin reminder identifies whichever requirements are disabled. Dismissal is persisted per admin and policy revision in `mfa_reminder_dismissals`. It survives logout/restart, reappears after a policy change and is absent when both requirements are enabled.

Stremio authentication still checks the Beam API key, USER role, completed password change and configuration ownership on every request. If user MFA is enabled, an unenrolled account is rejected until enrolment. Stremio never submits a TOTP code. Existing enrolled accounts remain usable from Stremio when the policy changes. Keys and cached media links are not rotated or cleared by policy changes.

MFA reset continues to revoke sessions and erase the factor. It requires re-enrolment at next login only if the role's policy is enabled. Admin recovery remains the server command.

## API examples

GET /api/admin/security/mfa:

```json
{"requireAdminMfa":false,"requireUserMfa":false,"revision":1,"showReminder":true}
```

PUT /api/admin/security/mfa (session cookie and X-CSRF-TOKEN):

```json
{"requireAdminMfa":true,"requireUserMfa":false}
```

Response:

```json
{"requireAdminMfa":true,"requireUserMfa":false,"revision":2}
```

POST /api/admin/security/mfa/dismiss-reminder requires admin and CSRF; returns 204. After mutations refresh GET /api/auth/session. An authenticated session's account object includes `mfaRequired` for the reauthentication dialog.

Password-only POST /api/auth/reauthenticate accepts `{"password":"EXAMPLE_ONLY"}`. When required, also supply `code`.

## Verification

Automated coverage includes default-off persistence, both independent role settings, required enrolment/verification, session invalidation, retained factors, password-only reauthentication, addon gating/key rotation, role authorization, CSRF, recent-auth requirements and reminder revisions. Existing MFA-enabled HTTP tests explicitly enable the requirement. Interactive browser acceptance remains outstanding.

Build evidence: 134 tests passed, one optional live test skipped; frontend TypeScript and production build passed. Live deployment checks are recorded below; interactive browser acceptance remains outstanding.

## Deployment evidence ? 8 December 2026

Image: `beam-app:mfa-policy-20261208`. JAR SHA256: `f3d79d2843be1cb8063e04230cca1a5bd5cef240d3c10fc52b1bdfe4d3a4deab`.
Rollback image: `beam-app:before-mfa-policy-20261208`; backup: `/opt/beam/backups/before-mfa-policy-20261208` (SQLite-aware backup plus old JAR/configuration).

Database integrity passed; both accounts and both provider configurations were unchanged. Policy initialized to false/false, revision 1. LAN and tailnet HTTPS session, secure-cookie and origin rejection probes passed. Premiumize and TorBox each returned three streams, HTTP 206 media ranges and repeat private-cache HIT. Only the app container was recreated. These are scripted checks, not user UI/playback acceptance.
