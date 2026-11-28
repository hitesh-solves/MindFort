/* MindFort content script: filters search-engine results matching blocked
   keywords/domains. Runs on Google and Bing results pages only. */
'use strict';

const SEARCH_HOSTS = ['www.google.com', 'google.com', 'www.bing.com', 'bing.com', 'duckduckgo.com', 'search.yahoo.com'];

function loadRules() {
  return new Promise(res => chrome.storage.local.get(['mf_rules_payload'],
    d => res(d.mf_rules_payload || null)));
}

function hostOf(url) { try { return new URL(url).hostname.toLowerCase(); } catch(e){ return ''; } }
function domainMatch(rule, host) { return host === rule || host.endsWith('.' + rule); }

function urlBlocked(payload, url) {
  const host = hostOf(url), u = url.toLowerCase();
  const rules = (payload.ruleDetails || []).filter(r => r.enabled !== false &&
    (!r.deviceScope || ['all','browser'].includes(r.deviceScope)));
  for (const r of rules.filter(r => r.listType === 'white')) {
    const v = String(r.value).toLowerCase();
    if (v.includes('.') ? domainMatch(v, host) : u.includes(v)) return false;
  }
  for (const r of rules.filter(r => r.listType === 'block')
      .sort((a,b)=>(a.priority??100)-(b.priority??100))) {
    if (r.category && payload.toggles && payload.toggles[r.category] === false) continue;
    const v = String(r.value).toLowerCase();
    if (v.includes('.')) { if (domainMatch(v, host) || u.includes(v)) return true; }
    else {
      const whole = !!r.matchWholeWord;
      const esc = v.replace(/[.*+?^${}()|[\]\\]/g,'\\$&');
      const re = whole ? new RegExp('(^|[^a-z0-9])'+esc+'([^a-z0-9]|$)') : null;
      if (whole ? re.test(u) : u.includes(v)) return true;
    }
  }
  // category protections (adult/shorts/wachan/tgsearch/media) enforced while
  // the dashboard toggle is on — same hints the backend exports.
  const toggles = payload.toggles || {};
  for (const [cat, domains] of Object.entries(payload.categoryDomains || {})) {
    if (toggles[cat] !== true) continue;
    for (const d of domains) {
      const dd = String(d).toLowerCase();
      if (dd.includes('/')) { if (u.includes(dd)) return true; }
      else if (domainMatch(dd, host)) return true;
    }
  }
  return false;
}

function resultLinks() {
  // Google: a inside h3's parent / .g; Bing: li.b_algo h2 a; DDG: .result__a
  const sels = ['div.g a[href^="http"]', 'li.b_algo h2 a[href]', '.result__a[href]', '.links_main a[href]', '#rso a[href]'];
  const out = new Set();
  sels.forEach(sel => document.querySelectorAll(sel).forEach(a => {
    const h = a.href || '';
    if (/^https?:/.test(h) && !/google\.|bing\.|duckduckgo\.|yahoo\./.test(hostOf(h))) out.add(a);
  }));
  return [...out];
}

function ancestorToHide(a) {
  // climb to a reasonable container: Google .g, Bing li.b_algo, DDG .result
  return a.closest('.g, li.b_algo, .result, .b_algo, [data-sokoban-container]') || a.closest('div') || a;
}

function hideMediaTabs() {
  // 'media' toggle: hide Images/Videos search tabs on Google & Bing.
  // Text search itself is untouched.
  const sels = [
    'a[href*="tbm=isch"]',   // Google Images
    'a[href*="tbm=vid"]',    // Google Videos
    'a[href*="bing.com/images"]', 'a[href*="bing.com/videos"]'
  ];
  sels.forEach(sel => document.querySelectorAll(sel).forEach(a => {
    const tab = a.closest('[role="tab"], li, div') || a;
    tab.style.display = 'none';
  }));
}

async function filter() {
  const payload = await loadRules();
  if (!payload || !payload.ruleDetails) return;
  if (payload.toggles && payload.toggles.media === true) hideMediaTabs();
  let hidden = 0;
  for (const a of resultLinks()) {
    let target = a.href;
    // Google redirect links: /url?q=... or data-ved — use href attribute first
    const m = target.match(/[?&]q=([^&]+)/); if (m) target = decodeURIComponent(m[1]);
    if (urlBlocked(payload, target)) {
      const el = ancestorToHide(a);
      el.style.display = 'none';
      hidden++;
    }
  }
  if (hidden) {
    const note = document.createElement('div');
    note.textContent = `MindFort filtered ${hidden} result(s) matching your blocking rules.`;
    note.style.cssText = 'padding:8px 12px;background:#fff5f4;color:#e2503c;border-radius:8px;font:13px system-ui;margin:8px 0';
    const host = document.querySelector('#rso, #b_results, .results') || document.body;
    host.prepend(note);
  }
}

if (SEARCH_HOSTS.includes(hostOf(location.hostname))) {
  // run after results render; re-run on SPA navigations
  setTimeout(filter, 800);
  setTimeout(filter, 2500);
  let last = location.href;
  new MutationObserver(() => {
    if (location.href !== last) { last = location.href; setTimeout(filter, 800); }
  }).observe(document.documentElement, { subtree: true, childList: true });
}
