'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const engine = require('../engine.js');
const shorts = require('../shorts.js');
const whatsapp = require('../whatsapp.js');
const telegram = require('../telegram.js');
const mediaContent = require('../content.js');

const base = () => ({
  toggles: {adult:true, media:false, shorts:false, wachan:false},
  ruleDetails: [{id:1, value:'work.example', listType:'white'}, {id:2, value:'blocked.example', listType:'block'}],
  categoryDomains: {adult:['built-in-adult.example'], shorts:['youtube.com/shorts'], wachan:['whatsapp.com/channel']},
  feedRules: {adult:{'sb-porn':['feed.example','sub.feed.example'], 'oisd':['oisd.example']}}
});

test('parses device snapshot and gates adult feed on category toggle', () => {
  const payload = base();
  let plan = engine.planDnrRules(payload, new Date('2026-11-29T12:00:00Z'));
  assert.equal(plan.stats.feedDomainsReceived, 3);
  assert.equal(plan.stats.feedDomainsInstalled, 3);
  assert.ok(plan.rules.some(r => r.condition.requestDomains?.includes('feed.example')));
  payload.toggles.adult = false;
  plan = engine.planDnrRules(payload, new Date('2026-11-29T12:00:00Z'));
  assert.equal(plan.stats.feedDomainsInstalled, 0);
  assert.equal(plan.stats.feedDomainsSkipped, 3);
  assert.ok(!plan.rules.some(r => r.condition.requestDomains?.includes('feed.example')));
});

test('prioritizes whitelist and explicit block before lower-priority categories', () => {
  const rules = engine.buildDnrRules(base(), new Date('2026-11-29T12:00:00Z'));
  const white = rules.find(r => r.condition.requestDomains?.includes('work.example'));
  const block = rules.find(r => r.condition.requestDomains?.includes('blocked.example'));
  const feed = rules.find(r => r.condition.requestDomains?.includes('feed.example'));
  assert.equal(white.action.type, 'allow');
  assert.equal(block.action.type, 'redirect');
  assert.equal(feed.action.type, 'block');
  assert.ok(white.priority > block.priority && block.priority > feed.priority);
});

test('chunks feeds and deterministically accounts for quota skips', () => {
  const payload = base();
  payload.feedRules.adult.big = Array.from({length:1001}, (_,i) => `d${String(i).padStart(4,'0')}.example`);
  const a = engine.planDnrRules(payload, new Date('2026-11-29T12:00:00Z'), {total:4, unsafe:1, regex:1});
  const b = engine.planDnrRules(payload, new Date('2026-11-29T12:00:00Z'), {total:4, unsafe:1, regex:1});
  assert.deepEqual(a.rules, b.rules);
  assert.equal(a.rules.length, 4);
  assert.ok(a.stats.rulesSkipped > 0);
  assert.ok(a.stats.feedDomainsSkipped > 0);
  assert.equal(a.stats.rulesInstalled, a.rules.length);
});

test('respects unsafe dynamic and regex quotas independently', () => {
  const payload = {toggles:{}, ruleDetails:[
    {id:1, value:'alpha', listType:'block'},
    {id:2, value:'beta', listType:'block'},
    {id:3, value:'gamma', listType:'block', matchWholeWord:true}
  ]};
  const plan = engine.planDnrRules(payload, new Date(), {total:20, unsafe:1, regex:0});
  assert.equal(plan.rules.filter(r => r.action.type === 'redirect').length, 1);
  assert.ok(plan.stats.rulesSkipped >= 2);
  assert.equal(plan.stats.unsafeRulesGenerated, 3);
  const regexPlan = engine.planDnrRules(payload, new Date(), {total:20, unsafe:10, regex:0});
  assert.ok(!regexPlan.rules.some(r => r.condition.regexFilter));
  assert.equal(regexPlan.stats.skippedBySource['user-block'], 1);
});

test('media toggle blocks supported image/video search routes without blocking ordinary media', () => {
  const payload = base(); payload.toggles.media = true;
  let rules = engine.buildDnrRules(payload, new Date());
  assert.ok(rules.some(r => r.condition.regexFilter?.includes('tbm=isch')));
  assert.ok(rules.some(r => r.condition.regexFilter?.includes('udm=7')));
  assert.ok(rules.some(r => r.condition.regexFilter?.includes('/imghp')));
  assert.equal(engine.isMediaSearchUrl('https://www.google.com/search?q=cats&udm=2'), true);
  assert.equal(engine.isMediaSearchUrl('https://www.google.co.in/search?q=cats&tbm=isch'), true);
  assert.equal(engine.isMediaSearchUrl('https://www.google.com/search?q=chatgpt&udm=vid'), true);
  assert.equal(engine.isMediaSearchUrl('https://www.google.co.in/imghp?hl=en'), true);
  assert.equal(engine.isMediaSearchUrl('https://www.google.com/search?q=cats'), false);
  assert.equal(mediaContent.mediaSearchKind('https://www.google.co.in/search?q=cats&tbm=isch'),'images');
  assert.equal(mediaContent.mediaSearchKind('https://www.google.co.in/imghp?hl=en'),'images');
  assert.equal(mediaContent.allSearchUrl('https://www.google.co.in/search?q=cats&tbm=isch'),'https://www.google.co.in/search?q=cats');
  assert.equal(engine.diagnoseUrl(rules,'https://www.google.co.in/search?q=cats&tbm=isch').finalAction,'block');
  assert.equal(engine.diagnoseUrl(rules,'https://www.google.com/search?q=cats').finalAction,'allow');
  assert.ok(!rules.some(r => r.condition.resourceTypes?.some(t => ['image','media'].includes(t))));
  assert.deepEqual(mediaContent.mediaSearchKind('https://www.bing.com/videos/search?q=dogs'), 'videos');
  assert.equal(mediaContent.mediaSearchKind('https://www.google.com/search?q=chatgpt&udm=vid'),'videos');
  assert.equal(mediaContent.allSearchUrl('https://www.google.com/search?q=cats&tbm=isch'), 'https://www.google.com/search?q=cats');
  payload.toggles.media = false;
  rules = engine.buildDnrRules(payload, new Date());
  assert.ok(!rules.some(r => r.condition.urlFilter?.includes('tbm=isch')));
});

test('Shorts route matcher covers direct and nested paths but not normal YouTube pages', () => {
  for (const path of ['/shorts/abc', '/shorts', '/shorts/feed']) assert.equal(shorts.isShortsUrl('https://www.youtube.com'+path), true);
  assert.equal(shorts.isShortsUrl('https://www.youtube.com/watch?v=abc'), false);
  assert.equal(shorts.isShortsUrl('https://youtube.com.evil.test/shorts/abc'), false);
});

test('Shorts guard responds to SPA history and stops when the toggle is disabled', async () => {
  const oldObserver = global.MutationObserver, oldDocument = global.document;
  global.MutationObserver = class { observe() {} };
  global.document = {documentElement:{}};
  const listeners = {};
  const payload = {toggles:{shorts:true}};
  let blocked = 0;
  const loc = {href:'https://www.youtube.com/', replace(){blocked++;}};
  const api = {
    storage:{local:{get(_keys, cb){cb({mf_rules_payload:payload});}}, onChanged:{addListener(fn){listeners.changed=fn;}}},
    runtime:{getURL:()=>'extension://mindfort/blocked.html'}
  };
  const win = {
    history:{pushState(_state,_title,path){loc.href=new URL(path,loc.href).href;}, replaceState(_state,_title,path){loc.href=new URL(path,loc.href).href;}},
    addEventListener(name,fn){listeners[name]=fn;}, setInterval(){return 1;}
  };
  try {
    shorts.installShortsGuard(api,loc,win);
    win.history.pushState({},'', '/shorts/recommendation');
    await new Promise(resolve=>setImmediate(resolve));
    assert.equal(blocked,1);
    payload.toggles.shorts=false;
    listeners.changed({mf_rules_payload:{newValue:payload}});
    loc.href='https://www.youtube.com/';
    listeners.popstate();
    loc.href='https://www.youtube.com/shorts/next';
    listeners.popstate();
    await new Promise(resolve=>setImmediate(resolve));
    assert.equal(blocked,1);
  } finally { global.MutationObserver=oldObserver; global.document=oldDocument; }
});

test('WhatsApp channel matcher recognizes public and Web routes only', () => {
  assert.equal(whatsapp.isWhatsAppChannelUrl('https://web.whatsapp.com/channel/123'), true);
  assert.equal(whatsapp.isWhatsAppChannelUrl('https://www.whatsapp.com/channels/123'), true);
  assert.equal(whatsapp.isWhatsAppChannelUrl('https://web.whatsapp.com/'), false);
  assert.equal(whatsapp.isWhatsAppChannelUrl('https://evil.test/channel/123'), false);
});

test('Telegram search guard targets public discovery labels while leaving ordinary chats alone', () => {
  assert.equal(telegram.isTelegramDiscoveryLabel('Public Posts'), true);
  assert.equal(telegram.isTelegramDiscoveryLabel('Channels'), true);
  assert.equal(telegram.isTelegramDiscoveryLabel('Search'), false);
  assert.equal(telegram.isTelegramDiscoveryLabel('Chats'), false);
});

test('DNR replacement is atomic and rejected update does not trigger a clear operation', async () => {
  const calls = [];
  const api = {
    getDynamicRules: async () => [{id:9}],
    updateDynamicRules: async update => { calls.push(update); throw new Error('quota exceeded'); }
  };
  await assert.rejects(engine.replaceRulesAtomically([{id:1}], api), /quota exceeded/);
  assert.deepEqual(calls, [{removeRuleIds:[9], addRules:[{id:1}]}]);
});



