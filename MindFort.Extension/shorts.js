/* Enforces YouTube Shorts toggle across direct loads and YouTube SPA navigation. */
'use strict';
function isShortsUrl(value) {
  try { const u = new URL(value); return /(^|\.)youtube\.com$/i.test(u.hostname) && /^\/shorts(?:\/|$)/i.test(u.pathname); }
  catch (_) { return false; }
}
function installShortsGuard(api, loc, win) {
  let last = '';
  const check = () => {
    const current = loc.href;
    if (!isShortsUrl(current) || current === last) return;
    last = current;
    api.storage.local.get(['mf_rules_payload'], data => {
      if (isShortsUrl(loc.href) && data.mf_rules_payload?.toggles?.shorts === true)
        loc.replace(api.runtime.getURL('blocked.html'));
    });
  };
  for (const method of ['pushState','replaceState']) {
    const original = win.history[method].bind(win.history);
    win.history[method] = (...args) => { const result = original(...args); queueMicrotask(check); return result; };
  }
  win.addEventListener('popstate', check);
  win.addEventListener('hashchange', check);
  api.storage.onChanged?.addListener(changes => { if (changes.mf_rules_payload) { last = ''; check(); } });
  const poll = win.setInterval(check, 500);
  const observer = new MutationObserver(check);
  observer.observe(document.documentElement, {subtree:true, childList:true});
  check();
  return {check, observer, poll};
}
if (typeof module !== 'undefined') module.exports = {isShortsUrl, installShortsGuard};
if (typeof chrome !== 'undefined' && typeof window !== 'undefined') installShortsGuard(chrome, location, window);
