/* MindFort rule engine � mirrors backend precedence:
   whitelist > explicit block (priority asc) > category > allow.
   Used by the service worker to decide which DNR rules to install. */
'use strict';

const DAY_KEYS = ['SUN','MON','TUE','WED','THU','FRI','SAT'];

function normHost(url) {
  try { return new URL(url).hostname.toLowerCase(); } catch (e) { return ''; }
}

function domainMatches(rule, host) {
  // rule like example.com matches example.com and *.example.com
  return host === rule || host.endsWith('.' + rule);
}

function keywordMatches(rule, text, wholeWord) {
  const t = text.toLowerCase(), k = rule.toLowerCase();
  if (!wholeWord) return t.includes(k);
  const esc = k.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  return new RegExp('(^|[^a-z0-9])' + esc + '([^a-z0-9]|$)').test(t);
}

function ruleMatchesTarget(rule, url) {
  const host = normHost(url);
  const full = url.toLowerCase();
  const value = String(rule.value || rule.ruleValue || '').toLowerCase();
  if (!value) return false;
  if (value.includes('.')) {
    // domain rule: match host or URL path content for domain-like entries
    return domainMatches(value, host) || full.includes(value);
  }
  // keyword rule (no dot): match against URL text
  if(value.length < 2) return false;
  return keywordMatches(value, full, !!rule.matchWholeWord);
}

function inScheduleWindow(sched, now) {
  if (!sched || sched.enabled === false) return false;
  const days = (sched.daysOfWeek && sched.daysOfWeek.length ? sched.daysOfWeek : ['MON','TUE','WED','THU','FRI'])
    .map(d => String(d).toUpperCase().slice(0,3));
  const day = DAY_KEYS[now.getDay()];
  if (!days.includes(day)) return false;
  const toMin = t => { const [h,m] = String(t||'00:00').split(':').map(Number); return h*60+m; };
  const cur = now.getHours()*60 + now.getMinutes();
  const s = toMin(sched.startTime), e = toMin(sched.endTime);
  if (s === e) return true;
  return s < e ? (cur >= s && cur < e) : (cur >= s || cur < e); // cross-midnight
}

/* Decide if a URL should be blocked given a device-rules payload. */
function evaluateUrl(payload, url, now) {
  const u = url.toLowerCase();
  const host = normHost(url);
  const rules = (payload.ruleDetails || []).filter(r => r.enabled !== false);
  const scopeOk = r => !r.deviceScope || ['all','browser'].includes(r.deviceScope);

  // 1. whitelist
  const white = rules.filter(r => r.listType === 'white' && scopeOk(r));
  for (const r of white) {
    if (ruleMatchesTarget(r, url)) return { blocked: false, reason: 'whitelisted' };
  }

  // 2. explicit block rules, priority ascending
  const block = rules
    .filter(r => r.listType === 'block' && scopeOk(r))
    .sort((a,b) => (a.priority ?? 100) - (b.priority ?? 100));
  for (const r of block) {
    // category-scoped rules only apply when their category toggle is on
    if (r.category && payload.toggles && payload.toggles[r.category] === false) continue;
    if (ruleMatchesTarget(r, url)) {
      return { blocked: true, reason: 'rule', rule: r.value };
    }
  }

  // 3. category domain hints (small built-in lists exported by backend)
  const cats = payload.categoryDomains || {};
  const toggles = payload.toggles || {};
  for (const [cat, domains] of Object.entries(cats)) {
    if (toggles[cat] === true) {
      for (const d of domains) {
        const dd = String(d).toLowerCase();
        if (dd.includes('/')) {
          if (u.includes(dd)) return { blocked: true, reason: 'category', rule: cat + ':' + dd };
        } else if (domainMatches(dd, host)) {
          return { blocked: true, reason: 'category', rule: cat + ':' + dd };
        }
      }
    }
  }

  // 4. schedules: if any active schedule lists categories, those category domains apply
  //    (handled above via toggles; schedule enforcement of user rules is approximated
  //     by only installing rules whose schedule is active � see buildDnrRules)

  return { blocked: false };
}

/* Build declarativeNetRequest dynamic rules from a device-rules payload.
   Whitelist -> allow (priority 2000), block -> redirect (priority 1000). */
const SELF_HOSTS = ['localhost','127.0.0.1','[::1]'];
const DOMAIN_RE = /^(\*\.)?[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?(\.[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)+$/;

// requestDomains entries must be bare domains (no scheme/path/port).
// Returns a valid domain string, or null if the value cannot be one.
function toRequestDomain(value) {
  let v = String(value).toLowerCase().trim()
    .replace(/^[a-z][a-z0-9+.-]*:\/\//, '')   // strip scheme
    .split('/')[0]                            // drop path -> handled by caller as urlFilter
    .split(':')[0];                           // drop port
  if (v.startsWith('*.')) v = v.slice(2);
  return DOMAIN_RE.test(v) ? v : null;
}

function urlFilterFor(value) {
  let v = String(value).toLowerCase().trim()
    .replace(/^[a-z][a-z0-9+.-]*:\/\//, '');
  v = v.replace(/[|^*]/g, '');
  // urlFilter is matched literally; whitespace/control chars are unsafe
  if (v.length < 2 || v.length > 1024 || /\s/.test(v)) return null;
  return '*' + v + '*';
}

// Build a DNR condition for a rule. Domain-looking values -> requestDomains;
// anything else (keywords, domain+path like 'youtube.com/shorts', values that
// fail domain validation) -> urlFilter substring. Returns null if unusable.
function conditionFor(r, resourceTypes) {
  const raw = String(r.value || '').toLowerCase().trim();
  if (!raw || raw.length < 2) return null;
  const hasPath = raw.includes('/');
  if (!hasPath && raw.includes('.')) {
    const d = toRequestDomain(raw);
    if (d) return { requestDomains: [d], resourceTypes };
  }
  return keywordCondition(r, resourceTypes);
}
function regexFor(value) {
  const v = String(value).toLowerCase().replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  return v.length >= 2 ? '(^|[^a-z0-9])' + v + '([^a-z0-9]|$)' : null;
}
function keywordCondition(r, resourceTypes) {
  resourceTypes = resourceTypes || ['main_frame'];
  if (r.matchWholeWord) {
    const re = regexFor(r.value);
    return re ? { regexFilter: re, resourceTypes } : null;
  }
  const uf = urlFilterFor(r.value);
  return uf ? { urlFilter: uf, resourceTypes } : null;
}

// Explicit keyword aliases: short keywords that users intend as site aliases
// (e.g. 'yt' does not substring-match 'youtube.com'). Each alias adds domain
// rules alongside the normal substring rule — substring matching unchanged.
const KEYWORD_ALIASES = { 'yt': ['youtube.com', 'youtu.be'] };

// Category/schedule domain hints from the backend (adult, shorts, wachan,
// tgsearch, media). Plain domains -> requestDomains; entries with a path
// ('youtube.com/shorts') -> urlFilter substring. Mirrors backend
// CATEGORY_DOMAINS handling.
function categoryCondition(d, resourceTypes) {
  const v = String(d).toLowerCase().trim();
  if (!v || v.length < 2) return null;
  if (!v.includes('/') && v.includes('.')) {
    const dom = toRequestDomain(v);
    if (dom) return { requestDomains: [dom], resourceTypes };
  }
  const uf = urlFilterFor(v);
  return uf ? { urlFilter: uf, resourceTypes } : null;
}

function buildDnrRules(payload, now) {
  const rules = [];
  const nowDate = now || new Date();
  const activeSchedules = (payload.schedules || []).filter(s => inScheduleWindow(s, nowDate));
  const schedCategories = new Set();
  activeSchedules.forEach(s => (s.categories || []).forEach(c => schedCategories.add(String(c).trim())));

  // All rule itemTypes are enforced as URL matchers in the browser: 'site'
  // rules match domains/keywords, 'app' rules match URLs containing the app
  // name (best-effort browser equivalent of native-app blocking).
  const details = (payload.ruleDetails || []).filter(r => r.value && String(r.value).trim().length >= 2);
  let id = 1;
  // never block the dashboard/backend itself
  SELF_HOSTS.forEach(h => rules.push({ id: id++, priority: 3000,
    action: { type: 'allow' },
    condition: { urlFilter: '*://' + h + '*', resourceTypes: ['main_frame','sub_frame'] } }));
  const scopeOk = r => !r.deviceScope || ['all','browser'].includes(r.deviceScope);

  // whitelist first (higher priority number wins in DNR)
  for (const r of details.filter(r => r.listType === 'white' && r.enabled !== false && scopeOk(r))) {
    const cond = conditionFor(r, ['main_frame','sub_frame']);
    if (cond) rules.push({ id: id++, priority: 2000, action: { type: 'allow' }, condition: cond });
  }

  for (const r of details.filter(r => r.listType === 'block' && r.enabled !== false && scopeOk(r))
      .sort((a,b) => (a.priority ?? 100) - (b.priority ?? 100))) {
    // skip category-tagged rules whose toggle is off
    if (r.category && payload.toggles && payload.toggles[r.category] === false) continue;
    const cond = conditionFor(r, ['main_frame']);
    if (cond) rules.push({ id: id++, priority: 1000,
      action: { type: 'redirect', redirect: { extensionPath: '/blocked.html' } }, condition: cond });
    const aliasDomains = KEYWORD_ALIASES[String(r.value).toLowerCase().trim()];
    if (aliasDomains) {
      for (const ad of aliasDomains) {
        const dom = toRequestDomain(ad);
        if (dom) rules.push({ id: id++, priority: 1000,
          action: { type: 'redirect', redirect: { extensionPath: '/blocked.html' } },
          condition: { requestDomains: [dom], resourceTypes: ['main_frame'] } });
      }
    }
  }

  // Category protections: built-in domain hints enforced while the matching
  // dashboard toggle is ON, plus categories named by currently-active schedules
  // (schedules apply during their window regardless of the toggle, matching
  // backend evaluateTarget semantics).
  const toggles = payload.toggles || {};
  const catDomains = payload.categoryDomains || {};
  const enforcedCats = new Set();
  for (const cat of Object.keys(catDomains)) {
    if (toggles[cat] === true) enforcedCats.add(cat);
  }
  schedCategories.forEach(c => enforcedCats.add(c));
  const seenCatConds = new Set();
  for (const cat of enforcedCats) {
    for (const d of (catDomains[cat] || [])) {
      const key = String(d).toLowerCase();
      if (seenCatConds.has(key)) continue;
      seenCatConds.add(key);
      const cond = categoryCondition(d, ['main_frame']);
      if (cond) rules.push({ id: id++, priority: 800,
        action: { type: 'redirect', redirect: { extensionPath: '/blocked.html' } }, condition: cond });
    }
  }
  // Chrome caps dynamic DNR rules (~5000); stay safely under so one oversized
  // account degrades to "first N rules" instead of a total sync failure.
  return rules.slice(0, 4900);
}

/* Diagnostics: evaluate INSTALLED DNR rules against a URL.
   Mirrors Chrome matching closely enough to identify the winning rule:
   urlFilter (* = wildcard, | = anchor, ^ = separator), regexFilter (RE2-ish),
   requestDomains (domain + subdomains). Highest priority wins; ties -> allow. */
function urlFilterMatch(pattern, url) {
  // translate urlFilter to regex: * -> .*, |x anchors, ^ -> separator class
  let p = String(pattern).toLowerCase();
  let anchoredStart = p.startsWith('|');
  let anchoredEnd = p.endsWith('|');
  p = p.replace(/^\|/, '').replace(/\|$/, '');
  const esc = p.replace(/[.+?${}()\[\]\\]/g, '\\$&').replace(/\*/g, '.*').replace(/\^/g, '[^a-z0-9]');
  let re = esc;
  if (anchoredStart) re = '^' + re; else re = '.*' + re;
  if (anchoredEnd) re = re + '$'; else re = re + '.*';
  try { return new RegExp(re).test(url.toLowerCase()); } catch (e) { return false; }
}

function dnrRuleMatches(rule, url) {
  const c = rule.condition || {};
  const u = url.toLowerCase();
  let host = '';
  try { host = new URL(url).hostname.toLowerCase(); } catch (e) { return false; }
  // excludedRequestDomains / excludedInitiatorDomains support
  const excl = c.excludedRequestDomains || [];
  if (excl.some(d => host === d || host.endsWith('.' + d))) return false;
  let condMatch = false;
  if (c.requestDomains && c.requestDomains.length) {
    condMatch = c.requestDomains.some(d => host === d || host.endsWith('.' + d));
  } else if (c.urlFilter) {
    condMatch = urlFilterMatch(c.urlFilter, u);
  } else if (c.regexFilter) {
    try { condMatch = new RegExp(c.regexFilter).test(u); } catch (e) { condMatch = false; }
  } else {
    condMatch = true; // e.g. domainType-only rules
  }
  if (!condMatch) return false;
  const rt = c.resourceTypes || [];
  if (rt.length && !rt.includes('main_frame')) {
    // our block rules are main_frame; allow rules may include sub_frame —
    // for top-level navigation diagnostics treat main_frame as required
    if (!rt.includes('main_frame')) return false;
  }
  return true;
}

/* Given installed DNR rules and a URL, return matching rules sorted by
   priority desc plus the winning action (allow beats block on ties). */
function diagnoseUrl(rules, url) {
  const matches = (rules || []).filter(r => dnrRuleMatches(r, url));
  matches.sort((a, b) => (b.priority || 0) - (a.priority || 0) ||
    ((a.action && a.action.type === 'allow') ? -1 : 1) - ((b.action && b.action.type === 'allow') ? -1 : 1));
  const win = matches[0] || null;
  return {
    url,
    matchCount: matches.length,
    matches: matches.map(r => ({ id: r.id, priority: r.priority, action: r.action && r.action.type,
      condition: r.condition })),
    winner: win ? { id: win.id, priority: win.priority, action: win.action && win.action.type,
      condition: win.condition } : null,
    finalAction: win ? win.action.type : 'allow'
  };
}

if (typeof module !== 'undefined') { module.exports = { evaluateUrl, buildDnrRules, inScheduleWindow, ruleMatchesTarget, diagnoseUrl, dnrRuleMatches, urlFilterMatch }; }
