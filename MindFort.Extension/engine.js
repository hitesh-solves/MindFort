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

// Wall-clock parts (weekday + HH:MM) for `now` in an IANA time zone.
// Falls back to the device zone when the id is missing or invalid.
function zonedParts(now, timeZone) {
  try {
    if (timeZone) {
      const parts = new Intl.DateTimeFormat('en-US', {
        timeZone, weekday: 'short', hour: '2-digit', minute: '2-digit', hour12: false
      }).formatToParts(now);
      const get = t => (parts.find(p => p.type === t) || {}).value || '';
      const weekday = get('weekday').slice(0, 3).toUpperCase();
      let hour = parseInt(get('hour'), 10); if (hour === 24) hour = 0;
      const minute = parseInt(get('minute'), 10);
      if (weekday && Number.isFinite(hour) && Number.isFinite(minute)) {
        return { day: weekday, minutes: hour * 60 + minute };
      }
    }
  } catch (_) { /* invalid zone: fall back to device local time */ }
  return { day: DAY_KEYS[now.getDay()], minutes: now.getHours() * 60 + now.getMinutes() };
}

function inScheduleWindow(sched, now) {
  if (!sched || sched.enabled === false) return false;
  const days = (sched.daysOfWeek && sched.daysOfWeek.length ? sched.daysOfWeek : ['MON','TUE','WED','THU','FRI'])
    .map(d => String(d).toUpperCase().slice(0,3));
  const parts = zonedParts(now || new Date(), sched.timeZone);
  if (!days.includes(parts.day)) return false;
  const cur = parts.minutes;
  const toMin = t => { const [h,m] = String(t||'00:00').split(':').map(Number); return h*60+m; };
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

// Network routes for image/video result modes (All/Web remains accessible).
const GOOGLE_SEARCH_DOMAIN_RE = '(?:[a-z0-9-]+\\.)*google\\.(?:com(?:\\.[a-z]{2})?|co\\.[a-z]{2}|[a-z]{2,})';
const MEDIA_SEARCH_FILTERS = [
  {regexFilter:'^https?://' + GOOGLE_SEARCH_DOMAIN_RE + '/search\\?(?:[^#]*&)?(?:tbm=isch|udm=2)(?:&|#|$)',label:'google-images'},
  {regexFilter:'^https?://' + GOOGLE_SEARCH_DOMAIN_RE + '/search\\?(?:[^#]*&)?(?:tbm=vid|udm=7|udm=vid)(?:&|#|$)',label:'google-videos'},
  {regexFilter:'^https?://' + GOOGLE_SEARCH_DOMAIN_RE + '/imghp(?:[/?#]|$)',label:'google-images-home'},
  {requestDomains:['bing.com'],urlFilter:'*/images/search*',label:'bing-images'},
  {requestDomains:['bing.com'],urlFilter:'*/videos/search*',label:'bing-videos'},
  {requestDomains:['duckduckgo.com'],urlFilter:'*ia=images*',label:'duckduckgo-images'},
  {requestDomains:['duckduckgo.com'],urlFilter:'*ia=videos*',label:'duckduckgo-videos'},
  {requestDomains:['search.yahoo.com'],urlFilter:'*/search/images*',label:'yahoo-images'},
  {requestDomains:['search.yahoo.com'],urlFilter:'*/search/video*',label:'yahoo-videos'},
  {requestDomains:['search.yahoo.com'],urlFilter:'*/search/videos*',label:'yahoo-videos'}
];

function isMediaSearchUrl(value) {
  try {
    const u = new URL(value), host = u.hostname.toLowerCase(), path = u.pathname.toLowerCase();
    if (new RegExp('(^|\\.)google\\.(?:com(?:\\.[a-z]{2})?|co\\.[a-z]{2}|[a-z]{2,})$').test(host)) {
      if (/^\/imghp(?:\/|$)/.test(path)) return true;
      return ['isch','vid'].includes(u.searchParams.get('tbm'))
        || ['2','7','vid'].includes(u.searchParams.get('udm'));
    }
    if (/(^|\.)bing\.com$/.test(host)) return /^\/(images|videos)\/search(?:\/|$)/.test(path);
    if (/(^|\.)duckduckgo\.com$/.test(host)) return ['images','videos'].includes(u.searchParams.get('ia'))
      || ['images','videos'].includes(u.searchParams.get('iax'));
    if (host === 'search.yahoo.com') return /\/search\/(images|video|videos)(?:\/|$)/.test(path);
  } catch (_) { /* invalid URL */ }
  return false;
}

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

function dnrQuotas(api) {
  return {
    total: Number(api && api.MAX_NUMBER_OF_DYNAMIC_RULES) || 5000,
    unsafe: Number(api && api.MAX_NUMBER_OF_UNSAFE_DYNAMIC_RULES) || 5000,
    regex: Number(api && api.MAX_NUMBER_OF_REGEX_RULES) || 1000
  };
}

function feedDomainGroups(feedRules) {
  const groups = [];
  for (const category of Object.keys(feedRules || {}).sort()) {
    const sources = feedRules[category] || {};
    for (const source of Object.keys(sources).sort()) {
      const domains = [...new Set((sources[source] || []).map(toRequestDomain).filter(Boolean))].sort();
      for (let offset = 0; offset < domains.length; offset += 500) {
        groups.push({category, source, domains: domains.slice(offset, offset + 500)});
      }
    }
  }
  return groups;
}

/* Build a deterministic plan. Explicit user rules keep their current DNR
   behavior; category/feed/media rules use safe `block` actions to consume the
   larger safe quota. User navigation rules are considered before feed batches. */
function planDnrRules(payload, now, quotaOverrides) {
  const quotas = {...{total: 30000, unsafe: 5000, regex: 1000}, ...(quotaOverrides || {})};
  const candidates = [];
  const add = (rule, source, entries = 1) => {
    if (!rule) return false;
    candidates.push({rule, source, entries});
    return true;
  };
  const activeSchedules = (payload.schedules || []).filter(s => inScheduleWindow(s, now || new Date()));
  const scheduled = new Set();
  activeSchedules.forEach(s => (s.categories || []).forEach(c => scheduled.add(String(c).trim())));
  const toggles = payload.toggles || {};
  const details = payload.ruleDetails || [];
  let invalidEntries = 0;

  SELF_HOSTS.forEach(host => add({priority: 3000, action: {type: 'allow'},
    condition: {urlFilter: '*://' + host + '*', resourceTypes: ['main_frame','sub_frame']}}, 'self-host'));

  // The configured post-block redirect target must never be blocked itself, or the
  // blocked page would bounce between blocked.html and the destination forever.
  try {
    const redir = payload.screen && payload.screen.redirect ? String(payload.screen.redirect).trim() : '';
    if (redir) {
      const u = new URL(redir);
      if ((u.protocol === 'http:' || u.protocol === 'https:') && u.hostname) {
        const dom = toRequestDomain(u.hostname);
        if (dom) add({priority: 2500, action: {type: 'allow'},
          condition: {requestDomains: [dom], resourceTypes: ['main_frame']}}, 'redirect-target');
      }
    }
  } catch (_) { /* invalid redirect URL: backend already validates it */ }

  const scopeOk = r => !r.deviceScope || ['all','browser'].includes(r.deviceScope);
  for (const r of details.filter(r => r.listType === 'white' && r.enabled !== false && scopeOk(r))) {
    const condition = conditionFor(r, ['main_frame','sub_frame']);
    if (!condition) { invalidEntries++; continue; }
    add({priority: 2000, action: {type: 'allow'}, condition}, 'whitelist');
  }

  for (const r of details.filter(r => r.listType === 'block' && r.enabled !== false && scopeOk(r))
      .sort((a,b) => (a.priority ?? 100) - (b.priority ?? 100) || String(a.id || '').localeCompare(String(b.id || '')))) {
    if (r.category && toggles[r.category] === false) continue;
    const condition = conditionFor(r, ['main_frame']);
    if (!condition) { invalidEntries++; continue; }
    add({priority: 1000, action: {type: 'redirect', redirect: {extensionPath: '/blocked.html'}}, condition}, 'user-block');
    for (const domain of KEYWORD_ALIASES[String(r.value).toLowerCase().trim()] || []) {
      const requestDomain = toRequestDomain(domain);
      if (requestDomain) add({priority: 1000, action: {type: 'redirect', redirect: {extensionPath: '/blocked.html'}},
        condition: {requestDomains: [requestDomain], resourceTypes: ['main_frame']}}, 'user-alias');
    }
  }

  const categoryDomains = payload.categoryDomains || {};
  const enabledCategories = new Set(Object.keys(categoryDomains).filter(c => toggles[c] === true));
  scheduled.forEach(c => enabledCategories.add(c));
  const seenCategory = new Set();
  for (const category of [...enabledCategories].sort()) {
    for (const value of categoryDomains[category] || []) {
      const raw = String(value).toLowerCase().trim();
      if (seenCategory.has(category + ':' + raw)) continue;
      seenCategory.add(category + ':' + raw);
      const condition = categoryCondition(raw, ['main_frame','sub_frame']);
      if (!condition) { invalidEntries++; continue; }
      add({priority: 800, action: {type: 'block'}, condition}, 'category');
    }
  }

  // Schedule-scoped sites/keywords: enforced only while a schedule window is active.
  const seenScheduleSite = new Set();
  for (const sched of activeSchedules) {
    for (const site of sched.sites || []) {
      const raw = String(site).toLowerCase().trim();
      if (!raw || seenScheduleSite.has(raw)) continue;
      seenScheduleSite.add(raw);
      const condition = conditionFor({value: raw}, ['main_frame']);
      if (!condition) { invalidEntries++; continue; }
      add({priority: 900, action: {type: 'redirect', redirect: {extensionPath: '/blocked.html'}},
        condition}, 'schedule-site');
    }
  }

  const mediaEnabled = toggles.media === true || scheduled.has('media');
  if (mediaEnabled) {
    for (const filter of MEDIA_SEARCH_FILTERS) {
      const {label, ...condition} = filter;
      // Redirect to the MindFort blocked page (not a bare network error) so both
      // image and video search surfaces show the same consistent blocked screen.
      add({priority: 850, action: {type: 'redirect', redirect: {extensionPath: '/blocked.html'}},
        condition: {...condition, resourceTypes: ['main_frame','sub_frame']}}, 'media-search:' + label);
    }
  }

  const activeFeedGroups = toggles.adult === true || scheduled.has('adult')
    ? feedDomainGroups(payload.feedRules || {}) : [];
  const feedDomainsPlanned = activeFeedGroups.reduce((sum, group) => sum + group.domains.length, 0);
  for (const group of activeFeedGroups) {
    add({priority: 790, action: {type: 'block'},
      condition: {requestDomains: group.domains, resourceTypes: ['main_frame','sub_frame']}},
      'feed:' + group.category + ':' + group.source, group.domains.length);
  }

  const rules = [];
  const skippedBySource = {};
  let unsafeUsed = 0, regexUsed = 0, entriesSkipped = invalidEntries;
  let rulesSkipped = 0, feedDomainsInstalled = 0, feedDomainsSkipped = 0;
  for (const candidate of candidates) {
    const isUnsafe = candidate.rule.action.type === 'redirect' || candidate.rule.action.type === 'modifyHeaders';
    const usesRegex = !!candidate.rule.condition.regexFilter;
    if (rules.length >= Math.max(0, quotas.total)
        || (isUnsafe && unsafeUsed >= Math.max(0, quotas.unsafe))
        || (usesRegex && regexUsed >= Math.max(0, quotas.regex))) {
      rulesSkipped++;
      entriesSkipped += candidate.entries;
      skippedBySource[candidate.source] = (skippedBySource[candidate.source] || 0) + 1;
      if (candidate.source.startsWith('feed:')) feedDomainsSkipped += candidate.entries;
      continue;
    }
    rules.push({...candidate.rule, id: rules.length + 1});
    if (isUnsafe) unsafeUsed++;
    if (usesRegex) regexUsed++;
    if (candidate.source.startsWith('feed:')) feedDomainsInstalled += candidate.entries;
  }

  const categoryEntryCount = [...enabledCategories].reduce((sum, c) => sum + (categoryDomains[c] || []).length, 0);
  const mediaEntryCount = mediaEnabled ? MEDIA_SEARCH_FILTERS.length : 0;
  const rawFeedDomains = (payload.feedRules && payload.feedRules.adult)
    ? Object.values(payload.feedRules.adult).reduce((n, values) => n + (values || []).length, 0) : 0;
  return {
    rules,
    stats: {
      rulesReceived: details.length + rawFeedDomains + categoryEntryCount + mediaEntryCount,
      rulesGenerated: candidates.length,
      rulesInstalled: rules.length,
      rulesSkipped,
      entriesSkipped,
      feedDomainsReceived: rawFeedDomains,
      feedDomainsInstalled,
      feedDomainsSkipped: Math.max(0, rawFeedDomains - feedDomainsInstalled),
      feedDomainsPlanned,
      skippedBySource,
      invalidEntries,
      unsafeRulesGenerated: candidates.filter(c => c.rule.action.type === 'redirect' || c.rule.action.type === 'modifyHeaders').length,
      quotas
    }
  };
}

function buildDnrRules(payload, now, quotas) {
  return planDnrRules(payload, now, quotas).rules;
}

async function replaceRulesAtomically(dnr, api) {
  const existing = await api.getDynamicRules();
  await api.updateDynamicRules({removeRuleIds: existing.map(r => r.id), addRules: dnr});
  return api.getDynamicRules();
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

function dnrRuleMatches(rule, request) {
  const c = rule.condition || {};
  const details = typeof request === 'string' ? {url: request, type: 'main_frame'} : (request || {});
  const url = String(details.url || '');
  const type = String(details.type || 'main_frame');
  const initiatorHost = normHost(details.initiator || '');
  const u = url.toLowerCase();
  let host = '';
  try { host = new URL(url).hostname.toLowerCase(); } catch (e) { return false; }
  // excludedRequestDomains / excludedInitiatorDomains support
  const excl = c.excludedRequestDomains || [];
  if (excl.some(d => host === d || host.endsWith('.' + d))) return false;
  if (c.requestDomains && c.requestDomains.length
      && !c.requestDomains.some(d => host === d || host.endsWith('.' + d))) return false;
  if (c.urlFilter && !urlFilterMatch(c.urlFilter, u)) return false;
  if (c.regexFilter) {
    try { if (!new RegExp(c.regexFilter).test(u)) return false; } catch (_) { return false; }
  }
  if (c.initiatorDomains && c.initiatorDomains.length
      && !c.initiatorDomains.some(d => domainMatches(String(d).toLowerCase(), initiatorHost))) return false;
  const rt = c.resourceTypes || [];
  if (rt.length && !rt.includes(type)) return false;
  return true;
}

/* Given installed DNR rules and a URL, return matching rules sorted by
   priority desc plus the winning action (allow beats block on ties). */
function diagnoseUrl(rules, url) {
  const matches = (rules || []).filter(r => dnrRuleMatches(r, {url, type: 'main_frame'}));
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

if (typeof module !== 'undefined') { module.exports = { evaluateUrl, buildDnrRules, planDnrRules, dnrQuotas, feedDomainGroups, replaceRulesAtomically, inScheduleWindow, ruleMatchesTarget, diagnoseUrl, dnrRuleMatches, urlFilterMatch, categoryCondition, conditionFor, isMediaSearchUrl, MEDIA_SEARCH_FILTERS }; }
