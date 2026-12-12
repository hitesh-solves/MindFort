/* MindFort content script: filters search-engine results matching blocked
   keywords/domains. Runs on Google and Bing results pages only. */
'use strict';

const SEARCH_HOSTS = ['www.bing.com', 'bing.com', 'duckduckgo.com', 'search.yahoo.com'];
function isSearchHost(host) {
  return /(^|\.)google\.(?:com(?:\.[a-z]{2})?|co\.[a-z]{2}|[a-z]{2,})$/.test(host)
    || SEARCH_HOSTS.includes(host);
}

function loadRules() {
  return new Promise(res => chrome.storage.local.get(['mf_rules_payload'],
    d => res(d.mf_rules_payload || null)));
}

function hostOf(url) { try { return new URL(url).hostname.toLowerCase(); } catch(e){ return ''; } }
function domainMatch(rule, host) { return host === rule || host.endsWith('.' + rule); }

// Domains whose links are hidden from search results when the matching
// toggle is on. tgsearch has no DNR host blocks by design (chats must stay
// reachable) — this only filters SERP results, never the sites themselves.
const TGSEARCH_HOSTS = ['t.me', 'telegram.me', 'telegram.org', 'telegram.dog', 'telegra.ph'];
const VIDEO_HOSTS = ['youtube.com', 'youtu.be', 'video.google.com', 'vimeo.com', 'dailymotion.com', 'twitch.tv'];
function hostInList(host, list) { return list.some(d => host === d || host.endsWith('.' + d)); }
function isTelegramResult(url) {
  const h = hostOf(url);
  return hostInList(h, TGSEARCH_HOSTS) || /(^|\.)t\.me$/.test(h);
}
function isVideoResult(url) {
  const h = hostOf(url);
  if (hostInList(h, VIDEO_HOSTS)) return true;
  try { const u = new URL(url); if (u.pathname === '/watch' && h.includes('youtube')) return true; } catch(_) {}
  return mediaSearchKind(url) === 'videos';
}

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

function mediaSearchKind(value) {
  try {
    const u=new URL(value), host=u.hostname.toLowerCase(), path=u.pathname.toLowerCase();
    if (/(^|\.)google\.(?:com(?:\.[a-z]{2})?|co\.[a-z]{2}|[a-z]{2,})$/.test(host)) {
      if (/^\/imghp(?:\/|$)/.test(path)) return 'images';
      if (u.searchParams.get('tbm')==='isch' || u.searchParams.get('udm')==='2') return 'images';
      if (u.searchParams.get('tbm')==='vid' || ['7','vid'].includes(u.searchParams.get('udm'))) return 'videos';
    }
    if (/(^|\.)bing\.com$/.test(host)) {
      if (/^\/images\/search(?:\/|$)/.test(path)) return 'images';
      if (/^\/videos\/search(?:\/|$)/.test(path)) return 'videos';
    }
    if (/(^|\.)duckduckgo\.com$/.test(host)) {
      if (u.searchParams.get('ia')==='images' || u.searchParams.get('iax')==='images') return 'images';
      if (u.searchParams.get('ia')==='videos' || u.searchParams.get('iax')==='videos') return 'videos';
    }
    if (host==='search.yahoo.com') {
      if (/\/search\/images(?:\/|$)/.test(path)) return 'images';
      if (/\/search\/(?:video|videos)(?:\/|$)/.test(path)) return 'videos';
    }
  } catch (_) { /* invalid URL */ }
  return null;
}

function allSearchUrl(value) {
  const u=new URL(value), host=u.hostname.toLowerCase();
  if (/(^|\.)google\.(?:com(?:\.[a-z]{2})?|co\.[a-z]{2}|[a-z]{2,})$/.test(host)) {
    u.pathname='/search'; u.searchParams.delete('tbm'); u.searchParams.delete('udm');
  }
  else if (/(^|\.)bing\.com$/.test(host)) u.pathname='/search';
  else if (/(^|\.)duckduckgo\.com$/.test(host)) { u.searchParams.delete('ia'); u.searchParams.delete('iax'); u.searchParams.set('ia','web'); }
  else if (host==='search.yahoo.com') u.pathname='/search';
  return u.href;
}

// Hide inline image/video result packs embedded in the regular SERP
// (Google's "Videos"/"Images" sections, video thumbnails, Bing/DDG packs).
function hideMediaSections(enabled) {
  document.querySelectorAll('[data-mf-media-hidden]').forEach(e => {
    e.style.display = ''; e.removeAttribute('data-mf-media-hidden');
  });
  if (!enabled) return;
  const mark = el => { el.style.display = 'none'; el.setAttribute('data-mf-media-hidden','1'); };
  // known pack containers
  document.querySelectorAll(
    '.kpBlpc, .LbIa7b, .C7VSbd, .PgXD9c, .U26fgb, .v5yQqb, .hlAowd'
  ).forEach(mark);
  // section headings literally labelled Images / Videos -> hide their section
  document.querySelectorAll('h3, [role="heading"], div[aria-level]').forEach(h => {
    const t = (h.innerText || h.textContent || '').trim().toLowerCase();
    if (t !== 'images' && t !== 'videos' && t !== 'images & videos') return;
    const section = h.closest('div[data-hveid], section, [data-async-context], .MjjYud, .Wt5Tfe')
      || h.parentElement?.parentElement?.parentElement;
    if (section) mark(section);
  });
  // links that are clearly video results (YouTube watch, Google video redirect)
  document.querySelectorAll('a[href*="youtube.com/watch"], a[href*="youtu.be/"], a[href*="/url?q=http%3A%2F%2Fvideo"]')
    .forEach(a => { const el = ancestorToHide(a); if (el && el.offsetParent !== null) mark(el); });
}

function updateMediaTabs(enabled) {
  hideMediaSections(enabled);
  const sels=['a[href*="tbm=isch"]','a[href*="tbm=vid"]','a[href*="udm=2"]','a[href*="udm=7"]','a[href*="udm=vid"]',
    'a[href*="bing.com/images"]','a[href*="bing.com/videos"]','a[href*="ia=images"]','a[href*="ia=videos"]',
    'a[href*="search/images"]','a[href*="search/video"]','a[href*="search/videos"]'];
  sels.forEach(sel=>document.querySelectorAll(sel).forEach(a=>{
    const tab=a.closest('[role="tab"],li')||a;
    if(enabled){tab.setAttribute('aria-disabled','true');tab.dataset.mfMediaBlocked='1';tab.style.pointerEvents='none';tab.style.opacity='.48';}
    else if(tab.dataset.mfMediaBlocked){tab.removeAttribute('aria-disabled');delete tab.dataset.mfMediaBlocked;tab.style.pointerEvents='';tab.style.opacity='';}
  }));
}

function showMediaNotice(kind) {
  let note=document.getElementById('mf-media-search-blocked');
  if(!note){note=document.createElement('div');note.id='mf-media-search-blocked';
    note.style.cssText='padding:8px 12px;background:#fff5f4;color:#d9483c;border-radius:8px;font:13px system-ui;margin:8px 0';
    (document.querySelector('#rso,#b_results,.results')||document.body).prepend(note);}
  note.textContent=`MindFort blocked ${kind} search. All/Web search remains available.`;
}

function mediaBlockedPageUrl() {
  try { return chrome.runtime.getURL('blocked.html'); } catch (_) { return ''; }
}

function enforceMediaSearch(payload) {
  const enabled=payload?.toggles?.media===true;
  updateMediaTabs(enabled);
  if(!enabled) return false;
  const kind=mediaSearchKind(location.href);
  if(!kind) return false;
  // Images and Videos both show the MindFort blocked page. DNR is the primary
  // guard; this content-script check covers SPA navigations DNR can miss.
  const page=mediaBlockedPageUrl();
  if(page) location.replace(page);
  else showMediaNotice(kind);
  return true;
}

async function filter() {
  const payload = await loadRules();
  if (!payload || !payload.ruleDetails) return;
  if (enforceMediaSearch(payload)) return;
  let hidden = 0;
  for (const a of resultLinks()) {
    let target = a.href;
    // Google redirect links: /url?q=... or data-ved — use href attribute first
    const m = target.match(/[?&]q=([^&]+)/); if (m) target = decodeURIComponent(m[1]);
    const tgOn = payload.toggles && payload.toggles.tgsearch === true;
    const mediaOn = payload.toggles && payload.toggles.media === true;
    if ((tgOn && isTelegramResult(target)) || (mediaOn && isVideoResult(target)) || urlBlocked(payload, target)) {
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

if (typeof location !== 'undefined' && typeof document !== 'undefined'
    && isSearchHost(location.hostname.toLowerCase())) {
  // run after results render; re-run on SPA navigations
  setTimeout(filter, 800);
  setTimeout(filter, 2500);
  let last = location.href;
  document.addEventListener('click', async event=>{
    const link=event.target?.closest?.('a[href]');
    const tab=event.target?.closest?.('[role="tab"],button,a');
    const label=(tab?.getAttribute('aria-label')||tab?.innerText||tab?.textContent||'').trim();
    const target=link?.href||'';
    const kind=mediaSearchKind(target);
    if(!kind && !/^(images|videos)$/i.test(label)) return;
    const payload=await loadRules();
    if(payload?.toggles?.media!==true) return;
    event.preventDefault(); event.stopImmediatePropagation();
    const page=mediaBlockedPageUrl();
    if(page){ location.assign(page); return; }
    showMediaNotice(kind||label.toLowerCase());
  },true);
  window.addEventListener('popstate',()=>{loadRules().then(p=>enforceMediaSearch(p));});
  new MutationObserver(() => {
    if (location.href !== last) { last = location.href; setTimeout(filter, 300); }
  }).observe(document.documentElement, { subtree: true, childList: true });
  setInterval(()=>{if(location.href!==last){last=location.href;filter();}},500);
}

if(typeof module!=='undefined') module.exports={mediaSearchKind,allSearchUrl};
