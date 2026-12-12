# MindFort — Progress Log

Cross-session tracker for the OTP / Blocking / Accountability fix task.
Stages follow the requested 8-stage execution strategy.

## Status

| Stage | Scope | Status |
|-------|-------|--------|
| 1 | Inspect architecture, find root causes | Done |
| 2 | OTP email delivery | Done |
| 3 | Uninstall Protection enforcement | Done |
| 4 | Google Videos + Telegram search blocking | Done |
| 5 | Accountability Partner invitation + approval backend | Done (verified) |
| 6 | Frontend wiring + CORS for accept/reject/approve | Done |
| 7 | Accountability Partner UI alignment | Done |
| 8 | Regression tests + verification + report | Done |

## Root causes found

- **OTP**: `EmailService` already used the dynamic recipient (`helper.setTo(toEmail)`) — no hardcoded
  primary email. The real defect was that the signup/resend responses did not report the true SMTP
  state, so the client told the user to read a code that was never sent. `SmtpConfiguration.isConfigured()`
  requires `MINDFORT_MAIL_FROM == SMTP_USER`; the password-reset path checked this first and reported it,
  the signup/OTP path did not.
- **Uninstall Protection**: only the frontend hinted at the lock; the backend `removeBlockRule` deleted
  the rule unconditionally.
- **Google Videos / Telegram**: media-search rules used a bare `block` action (network error, no MindFort
  page) and Google Videos was not covered; Telegram search surfaces were not guarded.
- **CORS "Invalid CORS response"**: `CorsConfiguration.allowCredentials` was never set, so preflighted
  dashboard/extension calls were rejected.

## Changes

- `MF.Backend/.../service/MindfortService.java`
  - `signup()` / `sendOtp()` return `deliveryConfigured` + `otpSent` and an accurate message.
  - `removeBlockRule()` refuses deletion while Uninstall Protection is ON (403 with clear text).
- `MF.Backend/.../service/EmailService.java` — masked recipient/host delivery logging.
- `MF.Backend/.../security/SecurityConfig.java` — `setAllowCredentials(true)` with explicit origin
  patterns, added `PATCH`, `If-None-Match`, exposed headers.
- `MindFort.Extension/engine.js`, `content.js`, `telegram.js` — Google Videos filter
  (`tbm=vid|udm=7`), media rules redirect to `blocked.html`, Telegram search-only guard.
- `MindFort/js/app.js`, `MindFort/css/styles.css` (+ synced `MF.Backend/src/main/resources/static/`)
  — OTP notice honesty, `removeItem` protection gate, partner email+status alignment.
- `MF.Backend/src/test/.../MindfortApplicationTests.java` — multi-recipient OTP test.

## Verification

- `mvnw.cmd test`: 55 tests, 0 failures.
- Live preflight `OPTIONS /api/accountability/approve` → 200, `Access-Control-Allow-Origin` echoes the
  requesting origin, `Access-Control-Allow-Credentials: true`.
- Public HTML pages `/api/accountability/invite/action` and `/api/accountability/approve/action` reachable
  without auth and return the MindFort confirmation/error pages.
- Running server serves the updated `app.js`/`styles.css`.

## Not verifiable here (limitations)

- Live SMTP delivery to two real inboxes — no SMTP credentials available.
- Real Chrome extension blocking (Google Videos tab, Telegram search) — no browser automation;
  requires loading the unpacked extension manually.

## Commits

- `4b09c53` Block Google Videos search and Telegram search surfaces
- `58a265e` OTP delivery diagnostics, uninstall-protection gate, CORS credentials, partner UI

---

# Session 2 — Accountability System Improvements & Protection Enforcement

## Status

| Stage | Scope | Status |
|-------|-------|--------|
| 1 | Inspect entities / endpoints / services / UI | Done |
| 2 | Partner relationship lifecycle + re-invitation conflict (TASK 4) | Done (verified) |
| 3 | Approval-based keyword deletion (TASK 5) | Done (verified) |
| 4 | Approval-based partner removal (TASK 3) | Done (verified) |
| 5 | Uninstall Protection Myself + Friend disable flows (TASK 1, 2) | Done (verified) |
| 6 | Chrome disable/uninstall + Incognito investigation (TASK 6) | Done (documented) |
| 7 | UI improvements (TASK 3, 7) | Done |
| 8 | Regression tests + report (TASK 9) | Done |

## Root causes found

- **Re-add "Conflict: Record already exists."** — Hibernate 6.2+/7 created *native H2 `ENUM` columns*
  for the invitation/approval status fields. H2 freezes the label list at table creation and
  `ddl-auto=update` never extends it, so writing a new status (e.g. `REMOVAL_PENDING`) failed with
  H2 error 22030 → `DataIntegrityViolationException` → 409.
- **Uninstall Protection disable** ignored the Accountability mode; the backend had no server-side
  waiting period or per-action approval.
- **Partner removal** (`removeAccountabilityPartner`) unlinked the partner immediately.
- **Blocklist deletion** created an approval row but then threw 403 without any path to execution.

## Changes

- `MF.Backend/.../config/SchemaStatusMigration.java` (new) — startup `ApplicationRunner` that converts
  any frozen `ENUM` status column to `varchar(32)`; no rows deleted.
- `entity/EmailInvitation.java`, `entity/FriendInvitation.java`, `entity/ApprovalRequest.java` — status
  columns pinned to `varchar(32)`; FriendInvitation grew `REMOVAL_PENDING` / `REMOVED`; ApprovalRequest
  gained `EXECUTED` / `FAILED` + audit fields (`targetResourceId`, `targetResourceType`, `executedAt`,
  `failureReason`).
- `entity/UserPreferences.java` — `uninstallDisableWaitMinutes` + `pendingSelfUninstallJson`.
- `service/MindfortService.java` — one reusable approval engine
  (`requestApproval` 7-arg → `respondToApproval` → `executeApprovedAction` → `consumeApproval`) covering
  `UNINSTALL_DISABLE`, `PARTNER_REMOVE`, `BLOCKLIST_DELETE`; mode-aware uninstall-disable flow
  (`uninstallDisableStatus` / `startUninstallDisable` / `confirmUninstallDisable`) with a fresh random
  phrase per attempt and a server-side `unlockAt`; `recoverAccountabilityPartner` recovery path.
- `service/EmailService.java` — 6-arg `sendApprovalRequestEmail` with per-action button labels.
- `controller/MindfortController.java` — `/protection/disable/{status,request,confirm}`,
  `/accountability/partner/removal-status`, `/accountability/partner/recovery`.
- `MindFort/js/app.js` (+ mirrored static copy) — `disableUninstallProtection()`, partner removal status
  + recovery, backend-authoritative `removeItem`.
- `MindFort.Extension/manifest.json` — `"incognito": "spanning"`.
- `MindFort.Extension/README.md` — managed-policy disable/uninstall documentation.
- `MindfortApplicationTests.java` — 6 new tests (uninstall bypass, Myself flow, Friend flow, partner
  removal approve/reject, recovery).

## Verification

- `mvnw.cmd test`: **66 tests, 0 failures** (exit 0).

## Not verifiable here (limitations)

- Live SMTP delivery to a real partner inbox — no SMTP credentials in the repo.
- Real Chrome / Incognito behaviour — no Node.js and no browser automation; needs manual load.

---

# Session 3 — Fix Accountability Partner status API (HTTP 500)

## Status

| Stage | Scope | Status |
|-------|-------|--------|
| 1 | Reproduce + root-cause the 500 | Done (verified) |
| 2 | Backend fix + DB compatibility | Done |
| 3 | Frontend error/loading handling | Done |
| 4 | Scenario testing (10) + full suite | Done |
| 5 | Commit + report | Done |

## Root cause found

- **`Could not load Accountability Partner status (500)`** — Hibernate `ddl-auto=update` cannot
  `ALTER TABLE ... ADD COLUMN c BIGINT NOT NULL` (no default) on a table that already has rows; H2
  rejects it with error **23502**. Hibernate logs the failure and **still starts**, leaving
  `user_preferences.rule_version` / `uninstall_disable_wait_minutes` unmapped. Every read then emits
  `select ... up1_0.rule_version ...` against a non-existent column →
  `JdbcSQLSyntaxErrorException: Column "UP1_0.RULE_VERSION" not found [42122-240]` →
  `InvalidDataAccessResourceUsageException` → `GlobalExceptionHandler` → `500 {"error":"Internal server error."}`.
- It surfaced in the Accountability Partner section because `loadFriends()` first calls
  `GET /api/user/data` (which reads prefs), and `GET /accountability/partner/removal-status` also reads prefs.

## Changes

- `config/SchemaStatusMigration.java` — added `REQUIRED_COLUMNS` + `ensureColumn()/tableExists()`; adds the
  missing NOT NULL columns **with an explicit DEFAULT** so the ALTER succeeds and existing rows are
  backfilled (idempotent, no data deleted).
- `src/test/.../SchemaMigrationTests.java` (new) — reproduces the drift on an in-memory H2 DB and proves
  the repair + idempotency.
- `MindFort/js/app.js` (+ mirrored `static/js/app.js`) — first-load "Loading Accountability Partner status…"
  state; existing real-error path retained (does not hide 500s).

## Verification

- Reproduced on a deliberately-drifted copy of the real DB (via `DB_URL`): `GET /api/user/data` → 500.
  After the fix: same DB self-heals at startup (`Added missing column user_preferences.rule_version ...`)
  and the endpoint → 200. Drift copy deleted; live DB untouched.
- `mvnw.cmd test`: **67 tests, 0 failures** (exit 0), includes `SchemaMigrationTests`.
- Live scenarios (all 200): no partner, pending invitation, accepted, rejected, removed, removal-pending,
  historical rows, re-add after removal, refresh, logout/login.

## Commit

- `2f5afdb` Fix Accountability Partner status 500: backfill NOT NULL user_preferences columns at startup
