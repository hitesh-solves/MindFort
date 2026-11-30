# MindFort Web Protection — Chrome MV3 extension

The extension enforces supported MindFort rules in Chrome only. It does not protect other browsers, Windows applications, or native Android apps.

## Install and pair

1. Run the Spring Boot backend on port 8080 and log in to the dashboard.
2. Open `chrome://extensions`, turn on **Developer mode**, choose **Load unpacked**, and select this folder.
3. Open the extension Options, enter `http://localhost:8080/api` and pair with the dashboard code (or use a session token), then choose **Save & sync**.
4. Confirm the popup reports its installed rule count and sync time. The rule details include received, generated, installed, skipped, and feed-domain counts.

## Incognito

Chrome does not let an extension enable its own Incognito access. To use MindFort in Incognito, open `chrome://extensions` → MindFort **Details** → turn on **Allow in Incognito**. Then open a new Incognito window and verify the extension icon is available. Do not assume it is active until you have enabled this Chrome setting. Chrome synchronizes the same account rules; Incognito traffic is subject to the same DNR rules.

## Enforcement

- Existing user Blocklist and Whitelist rules retain their DNR behavior; explicit entries are planned before category and feed rules.
- Adult feed domains are passed in the additive `/api/device/rules.feedRules.adult` snapshot field and installed as domain groups using safe DNR block rules. Adult feed enforcement follows the adult toggle or active adult schedule.
- Media blocking is limited to image/video search modes on Google (including common regional hosts such as google.co.in), Bing, DuckDuckGo, and Yahoo. It blocks recognized search routes and Google Images home, and returns those routes to All/Web results. Ordinary image and video files, normal search, and unrelated websites remain available. Search engines can change URL formats; other engines and undocumented alternate modes are unsupported until added explicitly.
- Telegram remains reachable. The Telegram Search option narrows the global search guard to exposed public channel/posts discovery controls in the Telegram Web A/K/Z clients. It does not block normal chats or in-chat search. Telegram may rename controls or change client internals; direct in-app discovery calls that do not pass through a supported UI control cannot be guaranteed blocked.
- Shorts direct page requests use DNR; the content script checks YouTube SPA history changes, recommendations, and back/forward changes.
- WhatsApp Web route blocking covers channel URL navigation detected by its URL. WhatsApp can change its private app routes or render channel content without a URL change; this extension cannot reliably block every in-app route. It does not block the native WhatsApp Android app.
- Schedule and category state are refreshed from the backend every minute and on browser start. DNR rules persist across browser restarts. Failed sync or failed DNR replacement retains the last-known-good installed set and reports an error.

## Quotas and limitations

Rules are planned deterministically in this order: extension self-access, whitelist, explicit Blocklist entries, enabled category domains, media, then sorted feed source/domain groups. Feed domains are grouped (up to 500 per DNR rule) and do not silently truncate. When Chrome's dynamic, unsafe dynamic, or regex quota is reached, lower-priority candidates are skipped and counts are shown in the popup. Chrome versions that do not expose quota constants use the conservative 5,000-rule fallback.

Rule counts describe the snapshot and planned installation. A rejected Chrome DNR update leaves the prior rules installed and is reported as a sync error; counts then distinguish the attempted plan from last-known-good installed count.

## Extension-side tests

From this folder, run `node --test test/*.test.cjs` (Node.js 18 or later). These tests exercise rule planning and navigation helpers; they do not substitute for loading the unpacked extension in Chrome and observing real network requests.

## Protection limits

Incognito access is opt-in in Chrome settings. An ordinary extension cannot prevent a user from disabling or removing it. MindFort reports that limitation honestly; managed Chrome policy or a separately installed Windows client is needed for stronger enforcement.
