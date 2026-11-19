# MindFort — Agent Notes

## Layout
- `MF.Backend/` — Spring Boot 4.1.2 (Java 21) REST API + serves the dashboard static files.
- `MindFort/` — dashboard static frontend (also packaged into the jar via pom resources).
- `MF.Backend/server.js` + `package.json` — optional static preview only; `/api` returns 503 there. The real API is Spring Boot on port 8080.
- `MF.Backend/data/` — H2 database + external-list cache. **Never delete or reset.**

## Build & test
- Requires JDK 21+ (`java.version=21` in pom). On this machine use `JAVA_HOME=C:\Users\dell\.jdks\openjdk-27`.
- Maven wrapper works: `cd MF.Backend && mvnw.cmd test` (wrapper properties restored in `.mvn/wrapper/`).
- Tests use in-memory H2 (`src/test/resources/application.properties`) — they never touch `data/mindfort.mv.db`.
- Run app: `mvnw.cmd spring-boot:run` (port 8080, env vars below).

## Configuration (env vars, never commit values)
- `GEMINI_API_KEY`, `GEMINI_MODEL` (default `gemini-4-hydrogen` — verified current Google model id), `GEMINI_ENABLED`
- `URLHAUS_AUTH_KEY` (optional; URLhaus source stays disabled without it)
- `OISD_ENABLED`, `STEVENBLACK_ENABLED`, `SB_PORN_ENABLED`, `SB_GAMBLING_ENABLED` + `*_URL` overrides
- `SMTP_*`/`MAIL_*` mail settings, `DB_*` datasource overrides, `PORT`
- See `.env.example` for names only.

## Architecture rules
- Backend is the rule authority. `/api/device/rules` is the versioned contract consumed by future Android/Windows/extension clients.
- Rule precedence (enforcement): whitelist → explicit block rules (priority asc) → category toggles + feed-backed adult/gambling → schedules → external threat → external ad/tracker → allow.
- `BlockRule` v2 fields are all nullable for safe `ddl-auto=update` migration: NULL means enabled, priority 100, source USER, whole-word off, scope all.
- Secrets are server-side only; `/api/config/status` reports configured/missing states without values.
