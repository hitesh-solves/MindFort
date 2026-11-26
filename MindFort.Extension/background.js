/* MindFort MV3 service worker: syncs /api/device/rules, caches snapshot,
   installs declarativeNetRequest rules, re-syncs periodically. */
'use strict';
importScripts('engine.js');

const ALARM = 'mf-sync';
const STATE_KEY = 'mf_state';

async function getConfig() {
  const c = await chrome.storage.local.get(['mf_apiBase', 'mf_token']);
  return {
    apiBase: (c.mf_apiBase || 'http://localhost:8080/api').replace(/\/$/, ''),
    token: c.mf_token || ''
  };
}

async function fetchRules(cfg) {
  const res = await fetch(cfg.apiBase + '/device/rules', {
    headers: { 'Authorization': 'Bearer ' + cfg.token, 'Accept': 'application/json' }
  });
  if (res.status === 401) throw new Error('unauthorized');
  if (!res.ok) throw new Error('http_' + res.status);
  return res.json();
}

async function rebuildRules(payload, source) {
  const dnr = payload.dnrRules !== undefined ? payload.dnrRules : buildDnrRules(payload);
  const existing = await chrome.declarativeNetRequest.getDynamicRules();
  await chrome.declarativeNetRequest.updateDynamicRules({
    removeRuleIds: existing.map(r => r.id),
    addRules: dnr
  });
  await chrome.storage.local.set({ mf_rules_payload: payload });
  const state = {
    lastSyncAt: Date.now(),
    lastSyncOk: true,
    ruleCount: dnr.length,
    version: payload.version || null,
    source
  };
  await chrome.storage.local.set({ [STATE_KEY]: state });
  return state;
}

async function sync() {
  const cfg = await getConfig();
  if (!cfg.token) {
    await chrome.storage.local.set({ [STATE_KEY]: { lastSyncOk: false, lastError: 'not_configured' } });
    return;
  }
  try {
    const payload = await fetchRules(cfg);
    payload.dnrRules = buildDnrRules(payload);
    await rebuildRules(payload, 'live');
  } catch (e) {
    // fail-open: if we have never successfully loaded rules, ensure nothing is blocked
    const st = (await chrome.storage.local.get(STATE_KEY))[STATE_KEY] || {};
    if(!st.lastSyncAt){
      const ex = await chrome.declarativeNetRequest.getDynamicRules();
      if(ex.length) await chrome.declarativeNetRequest.updateDynamicRules({removeRuleIds: ex.map(r=>r.id)});
    }
    // keep last-known-good rules; record failure with an actionable message
    const msg = String(e && e.message || e);
    const friendly = msg === 'unauthorized'
      ? 'auth_expired: session token rejected (401) — re-pair in Extension settings'
      : msg;
    const cur = (await chrome.storage.local.get(STATE_KEY))[STATE_KEY] || {};
    await chrome.storage.local.set({ [STATE_KEY]: { ...cur, lastSyncOk: false, lastError: friendly, lastAttemptAt: Date.now() } });
  }
}

chrome.runtime.onInstalled.addListener(() => {
  chrome.alarms.create(ALARM, { periodInMinutes: 1 });
  sync();
});
chrome.runtime.onStartup.addListener(() => { sync(); });
chrome.alarms.onAlarm.addListener(a => { if (a.name === ALARM) sync(); });

chrome.runtime.onMessage.addListener((msg, sender, sendResponse) => {
  if (msg && msg.type === 'MF_SYNC') {
    sync().then(() => sendResponse({ ok: true })).catch(e => sendResponse({ ok: false, error: String(e) }));
    return true;
  }
  if (msg && msg.type === 'MF_STATUS') {
    chrome.storage.local.get(STATE_KEY).then(s => sendResponse(s[STATE_KEY] || {}));
    return true;
  }
});
