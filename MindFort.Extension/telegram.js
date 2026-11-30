'use strict';

// Telegram's ordinary chat search is intentionally left alone. This guard
// only targets the public channel/posts discovery surfaces exposed by the
// supported Web clients; Telegram can change these labels/routes at any time.
function isTelegramDiscoveryLabel(value) {
  const label = String(value || '').replace(/\s+/g, ' ').trim().toLowerCase();
  return /^(public posts?|search posts?|channels?)(?:\s+search)?$/.test(label)
    || /^(search|show) (public )?(channel|post) results$/.test(label);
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

function isTelegramSearchInput(el) {
  if (!el || el.tagName !== 'INPUT') return false;
  const ph = (el.getAttribute('placeholder') || '').toLowerCase();
  return /search/.test(ph);
}

function inspectSearchInputs(enabled) {
  documentRef.querySelectorAll('input').forEach(el => {
    if (!isTelegramSearchInput(el)) return;
    if (enabled) {
      el.setAttribute('aria-disabled', 'true');
      el.dataset.mfTelegramSearchBlocked = '1';
      el.style.pointerEvents = 'none';
      el.style.opacity = '.48';
    } else if (el.dataset.mfTelegramSearchBlocked) {
      el.removeAttribute('aria-disabled');
      delete el.dataset.mfTelegramSearchBlocked;
      el.style.pointerEvents = '';
      el.style.opacity = '';
    }
  });
}

  const inspect = async () => {
    const enabled = await readToggle();
    inspectSearchInputs(enabled);
    documentRef.querySelectorAll('button,[role="button"],[role="tab"],a,[role="option"]').forEach(el => {
      const label = el.getAttribute('aria-label') || el.innerText || el.textContent || '';
      if (!isTelegramDiscoveryLabel(label)) return;
      if (enabled) {
        el.setAttribute('aria-disabled', 'true');
        el.dataset.mfTelegramSearchBlocked = '1';
        el.style.pointerEvents = 'none';
        el.style.opacity = '.48';
      } else if (el.dataset.mfTelegramSearchBlocked) {
        el.removeAttribute('aria-disabled');
        delete el.dataset.mfTelegramSearchBlocked;
        el.style.pointerEvents = '';
        el.style.opacity = '';
      }
    });
  };

  documentRef.addEventListener('click', async event => {
    const el = event.target?.closest?.('button,[role="button"],[role="tab"],a,[role="option"]');
    const label = el?.getAttribute('aria-label') || el?.innerText || el?.textContent || '';
    if ((!isTelegramDiscoveryLabel(label) && !isTelegramSearchInput(el)) || !(await readToggle())) return;
    event.preventDefault();
    event.stopImmediatePropagation();
  }, true);
  documentRef.addEventListener('focusin', async event => {
    if (!isTelegramSearchInput(event.target) || !(await readToggle())) return;
    event.target.blur();
  }, true);
  const observer = new MutationObserver(() => inspect());
  observer.observe(documentRef.documentElement, {subtree:true, childList:true, attributes:true});
  chromeApi.storage.onChanged?.addListener((changes, area) => {
    if (area === 'local' && changes.mf_rules_payload) inspect();
  });
  inspect();
}

if (typeof module !== 'undefined') module.exports = {isTelegramDiscoveryLabel, installTelegramSearchGuard};
else installTelegramSearchGuard();
