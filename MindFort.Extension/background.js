/* MindFort MV3 service worker: syncs /api/device/rules and atomically installs DNR rules. */
'use strict';
importScripts('engine.js');

const ALARM = 'mf-sync';
const STATE_KEY = 'mf_state';

async function getConfig() {
  const c = await chrome.storage.local.get(['mf_apiBase', 'mf_token']);
  return {apiBase: (c.mf_apiBase || 'https://mindfort-backend.onrender.com/api').replace(/\/$/, ''), token: c.mf_token || ''};
}

async function fetchRules(cfg) {
  const res = await fetch(cfg.apiBase + '/device/rules', {
    headers: {'Authorization': 'Bearer ' + cfg.token, 'Accept': 'application/json'}
  });
  if (res.status === 401) throw new Error('unauthorized');
  if (!res.ok) throw new Error('http_' + res.status);
  return res.json();
}

async function rebuildRules(payload, source) {
  const api = chrome.declarativeNetRequest;
  const quotas = dnrQuotas(api);
  const plan = planDnrRules(payload, new Date(), quotas);
  const prior = (await chrome.storage.local.get(STATE_KEY))[STATE_KEY] || {};
  try {
    const installed = await replaceRulesAtomically(plan.rules, api);
    await chrome.storage.local.set({mf_rules_payload: payload});
    const state = {
      ...plan.stats, lastSyncAt: Date.now(), lastSyncOk: true,
      ruleCount: plan.rules.length, installedCount: installed.length,
      rulesInstalled: installed.length, version: payload.version || null, source,
      lastKnownGood: true
    };
    await chrome.storage.local.set({[STATE_KEY]: state});
    return state;
  } catch (e) {
    const msg = String(e && e.message || e);
    await chrome.storage.local.set({[STATE_KEY]: {
      ...prior, ...plan.stats, lastSyncOk: false,
      lastError: 'dnr_rejected: ' + msg, lastAttemptAt: Date.now(),
      rulesInstalled: prior.installedCount || prior.ruleCount || 0,
      installedCount: prior.installedCount || prior.ruleCount || 0,
      feedDomainsAttempted: plan.stats.feedDomainsInstalled,
      feedDomainsInstalled: prior.feedDomainsInstalled || 0,
      lastKnownGood: !!prior.lastSyncAt
    }});
    return {ok: false, error: msg};
  }
}

async function sync() {
  const cfg = await getConfig();
  if (!cfg.token) {
    await chrome.storage.local.set({[STATE_KEY]: {lastSyncOk: false, lastError: 'not_configured'}});
    return;
  }
  try {
    const payload = await fetchRules(cfg);
    await rebuildRules(payload, 'live');
  } catch (e) {
    const msg = String(e && e.message || e);
    const friendly = msg === 'unauthorized'
      ? 'auth_expired: session token rejected (401) — re-pair in Extension settings' : msg;
    const cur = (await chrome.storage.local.get(STATE_KEY))[STATE_KEY] || {};
    await chrome.storage.local.set({[STATE_KEY]: {...cur, lastSyncOk: false, lastError: friendly, lastAttemptAt: Date.now()}});
  }
}

chrome.runtime.onInstalled.addListener(() => { chrome.alarms.create(ALARM, {periodInMinutes: 1}); sync(); });
chrome.runtime.onStartup.addListener(() => { chrome.alarms.create(ALARM, {periodInMinutes: 1}); sync(); });
chrome.alarms.onAlarm.addListener(a => { if (a.name === ALARM) sync(); });

chrome.runtime.onMessage.addListener((msg, sender, sendResponse) => {
  if (msg && msg.type === 'MF_SYNC') { sync().then(() => sendResponse({ok: true})).catch(e => sendResponse({ok: false, error: String(e)})); return true; }
  if (msg && msg.type === 'MF_STATUS') { chrome.storage.local.get(STATE_KEY).then(s => sendResponse(s[STATE_KEY] || {})); return true; }
  if (msg && msg.type === 'MF_TEST_URL') {
    (async () => { const rules = await chrome.declarativeNetRequest.getDynamicRules(); sendResponse(diagnoseUrl(rules, String(msg.url || ''))); })().catch(e => sendResponse({error: String(e)}));
    return true;
  }
});
