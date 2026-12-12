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

## Preventing disable / uninstall (what is actually possible)

An ordinary, unmanaged Chrome installation gives an extension **no supported way** to stop the user
from disabling or uninstalling it. Chrome keeps that control with the user, and MindFort does not try
to work around it. Treat the dashboard's Uninstall Protection setting as an accountability and
confirmation mechanism, not as a technical block against removal.

The only supported way to make removal impossible is **organisation-managed Chrome**, where the
browser itself keeps the extension installed:

1. Publish the extension (Chrome Web Store, or self-host an enterprise `.crx` with an `update.xml`).
2. Apply the extension policy on the managed devices. On Windows this is the registry policy
   `ExtensionInstallForcelist` (or the richer `ExtensionSettings`):

   ```
   HKLM\SOFTWARE\Policies\Google\Chrome\ExtensionInstallForcelist\1 = "<extension-id>;https://<update-url>"
   ```

   - `ExtensionInstallForcelist`, or `ExtensionSettings` with `"installation_mode": "force_installed"`,
     makes Chrome re-install the extension automatically — if the user removes it, Chrome puts it back.
   - In `ExtensionSettings` you can also set `"incognito": true` to pre-enable Incognito access for
     the user, and `"toolbar_pin": "force_pinned"` to keep the icon visible.
   - On macOS use the same keys in a managed preferences profile; on ChromeOS apply them from the
     Admin console → Devices → Chrome → Apps & extensions → Users & browsers.
3. Verify on a managed device by opening `chrome://policy`: the extension appears under force-installed
   extensions and the user can no longer remove it.

What this does **not** cover:

- A personal, unmanaged Chrome profile — the user can always disable or remove the extension there.
- It cannot be switched on by MindFort's JavaScript or by the backend. It is a browser/OS policy.
- It does not stop a user with OS administrator rights from uninstalling Chrome itself.

Loss-of-protection reporting: the dashboard shows the extension's last successful sync time and
installed rule count from `/api/device/rules`. A stale sync is the honest signal that browser
protection is no longer running. MindFort cannot silently detect (or phone home about) its own
removal, and does not pretend to.
