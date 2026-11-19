# MindFort Web Protection — Browser Extension (MV3)

First enforcement client for MindFort. Blocks websites **in this browser only** —
it is NOT system-wide Windows protection (that is planned as a separate DNS service).

## Install (Chrome / Edge)

1. Start the backend: `cd MF.Backend && mvnw.cmd spring-boot:run` (port 8080).
2. In the dashboard, log in.
3. Get your session token: browser console → `MFAuth.token()` (or Application → Local Storage → `mindfort.auth`).
4. Open `chrome://extensions` (or `edge://extensions`), enable **Developer mode**.
5. **Load unpacked** → select this `MindFort.Extension` folder.
6. Open the extension **Options**: set API base (`http://localhost:8080/api`) and paste the token → **Save & sync**.

## What it does

- Syncs `/api/device/rules` every minute + on browser start; last-good snapshot cached in `chrome.storage` for offline use.
- Installs `declarativeNetRequest` rules: whitelist → allow, block rules/keywords → redirect to `blocked.html`.
- Honors `enabled`, `priority`, `matchWholeWord`, `deviceScope` (all/browser), category toggles, and schedule windows (re-evaluated each sync).
- Popup shows connection status, rule count, last sync time; **Sync now** button for manual refresh.

## Honest limitations

- Browser-only: other browsers, apps, and non-browser traffic are unaffected.
- External 300k-domain feeds are NOT installed as DNR rules (exceeds browser rule limits) — only user rules + small built-in category domain lists are enforced. Full feed coverage comes with the Windows DNS service.
- DNS/VPN/DoH bypasses don't apply here (it's not DNS filtering), but page-content blocking is limited to URL matching — no HTTPS inspection.
- Token = your account session token (30-day). Re-paste if it expires.
