const p = new URLSearchParams(location.search);
const msgEl = document.getElementById('msg');
const detEl = document.getElementById('det');
const cdEl = document.getElementById('cd');

// DNR redirects cannot pass the original URL; document.referrer is the
// best-effort source for the blocked address on main-frame redirects.
let site = '';
try { if (document.referrer) site = new URL(document.referrer).hostname; } catch (e) {}
const det = [];
if (site) det.push('Site: ' + site);
if (p.get('rule')) det.push('Rule: ' + p.get('rule'));
detEl.textContent = det.join(' · ');

function safeRedirect(url) {
  try {
    const u = new URL(url);
    if (u.protocol === 'http:' || u.protocol === 'https:') { location.href = u.href; return true; }
  } catch (e) {}
  return false;
}

function finish(redirect) {
  if (redirect && safeRedirect(redirect)) return;
  // no valid redirect: try to close the tab, else go back
  window.close();
  setTimeout(() => { try { history.back(); } catch (e) {} }, 300);
}

chrome.storage.local.get(['mf_rules_payload'], d => {
  const screen = (d.mf_rules_payload && d.mf_rules_payload.screen) || {};
  // customized blocked-screen message from dashboard settings
  if (screen.msg && String(screen.msg).trim()) msgEl.textContent = String(screen.msg);
  else msgEl.textContent = p.get('msg') || 'This page is blocked by your MindFort rules.';

  const count = parseInt(screen.count, 10);
  const redirect = screen.redirect ? String(screen.redirect).trim() : '';
  if (Number.isFinite(count) && count > 0) {
    let left = count;
    cdEl.textContent = left + '…';
    const t = setInterval(() => {
      left -= 1;
      if (left <= 0) { clearInterval(t); finish(redirect); }
      else cdEl.textContent = left + '…';
    }, 1000);
  } else if (redirect) {
    // no countdown configured: still honor redirect after a short beat
    setTimeout(() => finish(redirect), 1500);
  }
});
