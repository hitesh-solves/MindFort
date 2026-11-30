/* WhatsApp Web Channels route guard. Native WhatsApp applications are outside this extension. */
'use strict';
function isWhatsAppChannelUrl(value) {
  try { const u = new URL(value); return /(^|\.)whatsapp\.com$/i.test(u.hostname) && /\/channels?(?:\/|$)/i.test(u.pathname); }
  catch (_) { return false; }
}
function installChannelGuard(api, loc, win, doc) {
  let last = '';
  let enabled = false;
  const redirect = () => loc.replace(api.runtime.getURL('blocked.html'));
  const refresh = () => api.storage.local.get(['mf_rules_payload'], data => {
    enabled = data.mf_rules_payload?.toggles?.wachan === true;
    if (enabled && isWhatsAppChannelUrl(loc.href)) redirect();
  });
  const check = () => {
    const current = loc.href;
    if (!isWhatsAppChannelUrl(current) || current === last) return;
    last = current;
    if (enabled) redirect(); else refresh();
  };
  const click = event => {
    const anchor = event.target?.closest?.('a[href]');
    const control = event.target?.closest?.('button,[role="button"],[role="tab"],a');
    const label = (control?.getAttribute('aria-label') || control?.innerText || control?.textContent || '').trim();
    const channelControl = /^channels?$/i.test(label);
    if (enabled && ((anchor && isWhatsAppChannelUrl(anchor.href)) || channelControl)) {
      event.preventDefault(); event.stopImmediatePropagation();
      redirect();
    }
  };
  doc.addEventListener('click', click, true);
  for (const method of ['pushState','replaceState']) {
    const original = win.history[method].bind(win.history);
    win.history[method] = (...args) => { const result = original(...args); queueMicrotask(check); return result; };
  }
  win.addEventListener('popstate', check);
  win.addEventListener('hashchange', check);
  api.storage.onChanged?.addListener(changes => { if (changes.mf_rules_payload) { last = ''; refresh(); check(); } });
  win.setInterval(check, 500);
  new MutationObserver(check).observe(doc.documentElement || doc, {subtree:true, childList:true});
  refresh();
  check();
}
if (typeof module !== 'undefined') module.exports = {isWhatsAppChannelUrl, installChannelGuard};
if (typeof chrome !== 'undefined' && typeof window !== 'undefined') installChannelGuard(chrome, location, window, document);
