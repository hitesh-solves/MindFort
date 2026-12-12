'use strict';

// Telegram's ordinary messaging UI is intentionally left alone. This guard only
// targets the search surfaces (the search box and public channel/post discovery
// entries) exposed by the supported Web clients. Telegram can change these
// labels/routes at any time, so detection stays best-effort and non-destructive.
function isTelegramDiscoveryLabel(value) {
  const label = String(value || '').replace(/\s+/g, ' ').trim().toLowerCase();
  return /^(public posts?|search posts?|channels?)(?:\s+search)?$/.test(label)
    || /^(search|show) (public )?(channel|post) results$/.test(label);
}

function isTelegramSearchInput(el) {
  if (!el) return false;
  // Telegram Web A/K have shipped several search-field shapes; match the
  // placeholder/aria-label first, then fall back to a "search" class hint.
  const searchy = value => /(^|[-_\s])search([-_\s]|$)/i.test(String(value || ''));
  if (el.tagName === 'INPUT') {
    const ph = (el.getAttribute('placeholder') || '').toLowerCase();
    const aria = (el.getAttribute('aria-label') || '').toLowerCase();
    if (/search/.test(ph) || /search/.test(aria)) return true;
    const classes = `${el.className || ''} ${el.parentElement?.className || ''}`;
    return searchy(classes);
  }
  // Telegram Web A/K render search as a contenteditable field.
  if (el.isContentEditable || el.getAttribute('contenteditable') === 'true') {
    const label = (el.getAttribute('aria-label') || el.getAttribute('data-placeholder')
      || el.className || '').toLowerCase();
    return /search/.test(label);
  }
  return false;
}

function installTelegramSearchGuard(api, doc, win) {
  const chromeApi = api || (typeof chrome !== 'undefined' ? chrome : null);
  const documentRef = doc || (typeof document !== 'undefined' ? document : null);
  const windowRef = win || (typeof window !== 'undefined' ? window : null);
  if (!chromeApi || !documentRef || !windowRef) return;

  const readToggle = async () => new Promise(resolve => {
    try {
      chromeApi.storage.local.get(['mf_rules_payload'], result =>
        resolve(result?.mf_rules_payload?.toggles?.tgsearch === true));
    } catch (_) { resolve(false); }
  });

  // The MindFort blocked page is the only thing a restricted search attempt may
  // show. Messaging, chats and navigation remain untouched.
  const blockedPage = () => {
    try { return chromeApi.runtime?.getURL?.('blocked.html') || ''; } catch (_) { return ''; }
  };
  const showBlockedPage = () => {
    const page = blockedPage();
    if (page && windowRef.location && windowRef.location.href !== page) {
      windowRef.location.assign(page);
    }
  };

  const markBlocked = (el, on) => {
    if (!el) return;
    if (on) {
      el.setAttribute('aria-disabled', 'true');
      el.dataset.mfTelegramSearchBlocked = '1';
      el.style.opacity = '.48';
      // Keep pointer events so the attempt can be intercepted and routed to the
      // MindFort blocked page instead of silently doing nothing.
    } else if (el.dataset.mfTelegramSearchBlocked) {
      el.removeAttribute('aria-disabled');
      delete el.dataset.mfTelegramSearchBlocked;
      el.style.opacity = '';
    }
  };

  const inspect = async () => {
    const enabled = await readToggle();
    documentRef.querySelectorAll('input,[contenteditable="true"]').forEach(el => {
      if (isTelegramSearchInput(el)) markBlocked(el, enabled);
    });
    documentRef.querySelectorAll('button,[role="button"],[role="tab"],a,[role="option"]').forEach(el => {
      const label = el.getAttribute('aria-label') || el.innerText || el.textContent || '';
      if (isTelegramDiscoveryLabel(label)) markBlocked(el, enabled);
    });
  };

  documentRef.addEventListener('click', async event => {
    const target = event.target;
    if (isTelegramSearchInput(target) || isTelegramSearchInput(target?.closest?.('input,[contenteditable="true"]'))) {
      if (await readToggle()) { event.preventDefault(); event.stopImmediatePropagation(); showBlockedPage(); }
      return;
    }
    const el = target?.closest?.('button,[role="button"],[role="tab"],a,[role="option"]');
    const label = el?.getAttribute('aria-label') || el?.innerText || el?.textContent || '';
    if (!isTelegramDiscoveryLabel(label) || !(await readToggle())) return;
    event.preventDefault();
    event.stopImmediatePropagation();
    showBlockedPage();
  }, true);

  documentRef.addEventListener('keydown', async event => {
    const el = event.target;
    if (!isTelegramSearchInput(el) && !isTelegramSearchInput(el?.closest?.('input,[contenteditable="true"]'))) return;
    if (!(await readToggle())) return;
    // Allow caret movement/deletion keys, block text entry and submission.
    const allowed = ['Backspace', 'Delete', 'ArrowLeft', 'ArrowRight', 'ArrowUp', 'ArrowDown', 'Tab', 'Escape'];
    if (allowed.includes(event.key)) return;
    event.preventDefault();
    event.stopImmediatePropagation();
    if (event.key === 'Enter') showBlockedPage();
  }, true);

  documentRef.addEventListener('focusin', async event => {
    if (!isTelegramSearchInput(event.target) || !(await readToggle())) return;
    // Focusing alone does not leave Telegram; the first interaction does.
    event.target.blur();
    showBlockedPage();
  }, true);

  const observer = new MutationObserver(() => inspect());
  observer.observe(documentRef.documentElement, {subtree:true, childList:true, attributes:true});
  chromeApi.storage.onChanged?.addListener((changes, area) => {
    if (area === 'local' && changes.mf_rules_payload) inspect();
  });
  inspect();
}

if (typeof module !== 'undefined') module.exports = {isTelegramDiscoveryLabel, isTelegramSearchInput, installTelegramSearchGuard};
else installTelegramSearchGuard();
