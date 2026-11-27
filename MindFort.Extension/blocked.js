const p = new URLSearchParams(location.search);
document.getElementById('msg').textContent = p.get('msg') || 'This page is blocked by your MindFort rules.';
// DNR redirects cannot pass the original URL; document.referrer is the
// best-effort source for the blocked address on main-frame redirects.
let site = '';
try {
  if (document.referrer) site = new URL(document.referrer).hostname;
} catch (e) { /* ignore */ }
const det = [];
if (site) det.push('Site: ' + site);
if (p.get('rule')) det.push('Rule: ' + p.get('rule'));
document.getElementById('det').textContent = det.join(' · ');
