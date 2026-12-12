# MindFort

MindFort is a self-control and accountability dashboard with a Spring Boot backend,
a static web dashboard, and a Chrome extension that enforces blocking rules in the
browser.

## Features

- **Blocklist / whitelist** of sites, keywords, and apps with per-rule options
  (priority, whole-word matching, device scope).
- **Category blocking**: adult content, image/video search, YouTube Shorts,
  WhatsApp channels, Telegram search, gambling — plus optional external threat
  and ad/tracker feeds (URLhaus, OISD, StevenBlack).
- **Blocking schedules**: weekday + time-window rules (supports overnight windows
  and IANA time zones) with schedule-scoped sites/keywords.
- **Focus mode** and a customizable blocked screen (message, countdown,
  redirect-after-closing URL).
- **Accountability modes**:
  - *Myself* — randomized confirmation phrases and server-side waiting periods.
  - *Accountability Partner (Friend)* — email-based approve/reject requests for
    protected actions (disable protection, delete blocklist entries, logout,
    mode switching, partner removal).
- **Uninstall Protection** — time-boxed lock on protected settings with
  mode-dependent disable flows.
- Email OTP signup/login, password reset, and partner invitations.

## Tech stack

- Backend: Java 21, Spring Boot 4.x, Spring Data JPA, H2 (file or in-memory for
  tests), Spring Security (bearer tokens), JavaMail.
- Frontend: dependency-free static HTML/CSS/JS dashboard.
- Extension: Manifest V3 Chrome extension using `declarativeNetRequest`.

## Project structure

```
MF.Backend/           Spring Boot API + packaged dashboard (src/main/resources/static)
  src/main/java/...   controllers, services, entities, repositories, security
  src/test/java/...   JUnit/MockMvc regression tests (in-memory H2)
  .env.example        environment variable template (no real secrets)
MindFort/             dashboard static frontend (also packaged into the jar)
MindFort.Extension/   Chrome extension (manifest v3)
AGENTS.md             agent/contributor notes
```

## Backend setup

Requires JDK 21+.

```bash
cd MF.Backend
cp .env.example .env   # fill in real values locally — never commit .env
./mvnw.cmd spring-boot:run   # Windows; use ./mvnw on *nix
```

The API listens on `http://localhost:8080`. H2 data lives in `MF.Backend/data/`
(do not delete it). Tests use in-memory H2 and never touch that database:

```bash
./mvnw.cmd test
```

## Frontend

Open `MindFort/index.html` directly, or serve the folder statically. For API
mode set `window.MINDFORT_API_BASE` in `MindFort/js/config.js` (or use the
packaged copy served by the backend at `/`).

## Chrome extension

1. Open `chrome://extensions`, enable **Developer mode**.
2. **Load unpacked** → select `MindFort.Extension/`.
3. Open the extension **Options** page and pair it with the dashboard
   (Dashboard → Pair extension → enter the 8-digit code).

## Environment variables

See `MF.Backend/.env.example`. Key ones:

| Variable | Purpose |
|---|---|
| `GEMINI_API_KEY`, `GEMINI_MODEL` | Optional AI assist |
| `SMTP_HOST/PORT/USER/PASS`, `MINDFORT_MAIL_FROM` | Outbound email (approvals, OTP) |
| `DB_URL/DB_USER/DB_PASSWORD` | Datasource overrides |
| `URLHAUS_AUTH_KEY`, `OISD_ENABLED`, `STEVENBLACK_ENABLED`, `SB_PORN_ENABLED`, `SB_GAMBLING_ENABLED` | External blocklist feeds |
| `MINDFORT_PUBLIC_BASE_URL` | Public base URL used in emailed links |

All secrets stay server-side; `/api/config/status` reports configured/missing
states without exposing values.

## Notes

- The backend is the rule authority; `/api/device/rules` is the versioned
  contract consumed by the extension and future device clients.
- `.env`, `data/`, `target/`, and `node_modules/` are git-ignored — never commit
  real credentials or the local database.
