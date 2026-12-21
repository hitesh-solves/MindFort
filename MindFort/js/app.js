(() => {
  'use strict';
  const KEY = 'mindfort.v2';
  const $ = id => document.getElementById(id);
  const ic = (id, cls='') => `<svg class="ic ${cls}"><use href="#i-${id}"/></svg>`;
  const MYSELF_LIMIT = 60;            // seconds allowed to type the random text
  const DELAY_MS = 24 * 60 * 60 * 1000; // TimeDelay waiting period

  const GROUPS = [
    {title:'Content Blocking', icon:'globe', rows:[
      {k:'adult', t:'Block adult content', info:'Blocks adult websites and content.'},
      {k:'media', t:'Block image & video search', info:'Hides image and video results in search engines.'},
      {k:'shorts', t:'Block Youtube Shorts', info:'Blocks the Shorts section on YouTube.'},
      {k:'wachan', t:'Block WhatsApp channels', info:'Blocks WhatsApp channels and updates.'},
      {k:'tgsearch', t:'Block Telegram search', info:'Blocks the search feature inside Telegram.'}]},
    {title:'Advanced Blocking', icon:'ban', rows:[
      {k:'uninstall', t:'Uninstall protection', info:'Locks protected dashboard settings for a chosen duration. It cannot prevent removal of an extension on an unmanaged browser.'}]},
    {title:'Customize Blocked screen', icon:'phone', rows:[
      {k:'msg', t:'Blocked screen message', edit:true, info:'The message shown when something is blocked.'},
      {k:'count', t:'Blocked screen countdown', edit:true, info:'How many seconds the blocked screen stays before closing.'},
      {k:'redir', t:'Redirect after closing (any URL)', edit:true, info:'Open this address after the blocked screen closes. Leave empty for none.'}]}
  ];
  const MODES = {
    friend: {t:'Friend', d:'A trusted person approves requests by email.'},
    myself: {t:'Myself', d:'Type a random challenge within the time limit.'},
    timedelay: {t:'TimeDelay', d:'Wait 24 hours before turning protection off.'}
  };
  const DEFAULTS = {
    toggles:{}, lists:{block:{apps:[],sites:[]}, white:{apps:[],sites:[]}},
    partnerMode:'', partnerEmail:'', pending:{friend:null, delay:{}},
    uninstallProtection:{active:false,startedAt:null,expiresAt:null,remainingMillis:0,
      backendSettingsLocked:false,extensionRemovalEnforced:false,managedPolicyRequired:true},
    modeSwitch:null,
    screen:{msg:'This page is blocked.', count:3, redirect:''},
    schedules:[], focusEnd:0
  };
  const clone = o => JSON.parse(JSON.stringify(o));
  let state = load(), mainTab = 'block', subTab = 'apps', focus = null, authMode = 'signup', pendingAuth = null, syncTimer = null;
  let otpPolicy = {resendCooldownSeconds:60, expiryMinutes:15};
  let otpCooldownUntil = 0, otpTimer = null, otpOrigin = null;
  let resetStage = 'request', resetEmailForReset = '';
  let draftPartnerMode = null, partnerApprovalStatus = 'none';

  function applyState(raw){
    const d = Object.assign(clone(DEFAULTS), raw || {});
    d.toggles = Object.assign({}, d.toggles || {});
    d.lists = {
      block: { apps: Array.isArray(d.lists?.block?.apps) ? d.lists.block.apps : [], sites: Array.isArray(d.lists?.block?.sites) ? d.lists.block.sites : [] },
      white: { apps: Array.isArray(d.lists?.white?.apps) ? d.lists.white.apps : [], sites: Array.isArray(d.lists?.white?.sites) ? d.lists.white.sites : [] }
    };
    d.pending = Object.assign({friend:null, delay:{}}, d.pending);
    d.pending.delay = d.pending.delay || {};
    d.uninstallProtection = Object.assign({}, DEFAULTS.uninstallProtection, d.uninstallProtection || {});
    d.screen = Object.assign({}, DEFAULTS.screen, d.screen);
    d.schedules = Array.isArray(d.schedules) ? d.schedules : [];
    d.focusEnd = raw && raw.focus && raw.focus.endTime ? Number(raw.focus.endTime) : Number(d.focusEnd || 0);
    return d;
  }
  function load(){
    let s = null;
    try{ s = JSON.parse(localStorage.getItem(KEY)); }catch(e){}
    return applyState(s);
  }
  function isApiAuthed(){
    return !!(window.MFAuth && MFAuth.mode() === 'api' && MFAuth.current());
  }
  async function saveToServer(){
    if(!isApiAuthed()) return true;
    try{
      const updated = await MFAuth.request('/user/data', 'PUT', {
        toggles: state.toggles,
        lists: state.lists,
        partnerMode: state.partnerMode,
        partnerEmail: state.partnerEmail,
        pending: state.pending,
        screen: state.screen
      });
      state = applyState(updated);
      try{ localStorage.setItem(KEY, JSON.stringify(state)); }catch(e){}
      return true;
    }catch(err){
      toast(err.message || 'Failed to save changes to server.');
      return false;
    }
  }
  async function syncFromServer(){
    if(!isApiAuthed()) return false;
    try{
      const remote = await MFAuth.request('/user/data', 'GET');
      state = applyState(remote);
      try{ localStorage.setItem(KEY, JSON.stringify(state)); }catch(e){}
      restoreFocusTimer();
      renderBlocking();
      renderList();
      renderFocus();
      return true;
    }catch(err){
      toast(err.message || 'Could not load your saved data from the server.');
      renderAccount();
      return false;
    }
  }
  const save = (skipRemote = false) => {
    try{ localStorage.setItem(KEY, JSON.stringify(state)); }catch(e){}
    if(!skipRemote && isApiAuthed()){
      clearTimeout(syncTimer);
      syncTimer = setTimeout(() => { saveToServer(); }, 80);
    }
  };
  function toast(m){ const t=$('toast'); t.textContent=m; t.classList.add('show'); clearTimeout(toast.i); toast.i=setTimeout(()=>t.classList.remove('show'),2600); }

  /* dialog helper */
  const dlg = $('dlg');
  let dlgDone = null;
  function ask({title, body='', input=null, value='', ok='OK', cancel=true, cancelText='Cancel', select=null}){
    return new Promise(res => {
      $('dlgTitle').textContent = title; $('dlgBody').textContent = body; $('dlgBody').hidden = !body;
      const inp = $('dlgInput'); inp.hidden = !input; inp.value = value; inp.placeholder = input || '';
      $('dlgErr').hidden = true; $('dlgOk').textContent = ok; $('dlgCancel').hidden = !cancel; $('dlgCancel').textContent = cancelText;
      document.querySelectorAll('#dlg select').forEach(s => s.remove());
      let sel = null;
      if(select){ sel = document.createElement('select'); sel.className='dd'; select.forEach(o => sel.add(new Option(o.l, o.v))); inp.before(sel); }
      dlgDone = {res, inp, sel};
      dlg.showModal(); if(input){ inp.focus(); inp.select(); }
    });
  }
  function closeDlg(val){ if(!dlgDone) return; const d = dlgDone; dlgDone = null; const i=$('dlgInput'); if(i){i.onpaste=null;i.ondrop=null;} if(dlg.open) dlg.close(); d.res(val); }
  $('dlgCancel').onclick = () => closeDlg(null);
  dlg.addEventListener('cancel', e => { e.preventDefault(); closeDlg(null); });
  dlg.addEventListener('click', e => { if(e.target === dlg) closeDlg(null); });
  $('dlgForm').onsubmit = e => { e.preventDefault(); if(!dlgDone) return; closeDlg(dlgDone.sel ? dlgDone.sel.value : (dlgDone.inp.hidden ? true : dlgDone.inp.value)); };

  function setPartnerOpen(open){
    const card=$('partnerCard'), body=$('partnerBody'), button=$('partnerToggle');
    if(!card||!body||!button) return;
    card.classList.toggle('is-open',!!open); body.hidden=!open;
    button.setAttribute('aria-expanded',String(!!open));
  }
  $('partnerToggle').onclick=()=>setPartnerOpen($('partnerBody').hidden);
  setPartnerOpen(false);

  /* navigation */
  const views = ['blocking','blocklist','account'];
  function updateAcctNotice(){
    const u = MFAuth.current();
    const api = MFAuth.mode() === 'api';
    if(!u || $('acctIn').hidden) return;
    const noticeParts = [];
    if(api && !u.emailVerified){
      noticeParts.push('Your email is not verified. Use Verify email below to receive and enter the 6-digit code.');
    }
    if(protectionIsActive()){
      noticeParts.push('Uninstall Protection is enabled. Direct logout is restricted until Uninstall Protection is disabled through the authorised process.');
    }
    setMsg('acctNotice', noticeParts.join(' '));
  }
  function route(){
    let v = location.hash.slice(1);
    if(v === 'login'){
      v = 'account';
      if(!MFAuth.current()){
        authMode = 'login';
        renderAccount();
      }
    }
    if(v === 'settings') v = 'account'; // old links
    if(!views.includes(v)) v = 'blocking';
    if(v !== 'account' && pendingAuth && MFAuth.current()) pendingAuth = null;
    views.forEach(n => $('view-'+n).hidden = n !== v);
    document.querySelectorAll('[data-view]').forEach(a => {
      const on = a.dataset.view === v; a.classList.toggle('is-active', on);
      on ? a.setAttribute('aria-current','page') : a.removeAttribute('aria-current');
    });
    $('fabFocus').hidden = v !== 'blocking'; $('fabAdd').hidden = v !== 'blocklist';
    $('empty').hidden = v !== 'blocklist' || currentItems().length > 0;
    if(v === 'account' && MFAuth.current()) updateAcctNotice();
    document.title = v[0].toUpperCase()+v.slice(1)+' · MindFort';
    window.scrollTo(0,0);
  }
  function openLogin(opts = {}){
    if(MFAuth.current()){
      if(typeof opts.action === 'function') opts.action();
      return;
    }
    pendingAuth = opts.action || opts.view ? { view: opts.view || 'blocking', action: opts.action || null } : null;
    authMode = 'login';
    setMsg('authErr');
    setMsg('authOk', opts.message || '');
    renderAccount();
    location.hash = '#account';
    requestAnimationFrame(() => $('authEmail').focus());
  }
  function requireAuth(opts){
    if(MFAuth.current()) return true;
    openLogin(opts);
    return false;
  }

  /* ---------- Accountability gate: decides whether a feature may be turned OFF ---------- */
  const rnd = n => { const a='ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789', b=crypto.getRandomValues(new Uint32Array(n)); return [...b].map(x=>a[x%a.length]).join(''); };
  function fmtDur(ms){
    const m = Math.max(0, Math.ceil(ms/60000)), h = Math.floor(m/60);
    return h ? `${h}h ${m%60}m` : `${m}m`;
  }
  function protectionIsActive(){
    const expiry=Date.parse(state.uninstallProtection?.expiresAt||'');
    return Number.isFinite(expiry) && expiry>Date.now();
  }
  function fmtProtectionRemaining(ms){
    const minutes=Math.max(0,Math.ceil(ms/60000)), days=Math.floor(minutes/1440), hours=Math.floor((minutes%1440)/60);
    return days ? `${days}d ${hours}h` : hours ? `${hours}h ${minutes%60}m` : `${minutes}m`;
  }
  async function gate(label, key){
    // Protection only gates when a partner is actually configured — otherwise
    // the user would be permanently locked out of their own settings.
    if(state.uninstallProtection && state.uninstallProtection.active
        && String(state.partnerEmail||'').trim()){
      return gateFriend(label,key);
    }
    switch(state.partnerMode){
      case 'myself':    return gateMyself(label, key);
      case 'timedelay': return gateDelay(label, key);
      case 'friend':    return gateFriend(label, key);
      default: return true;
    }
  }
  async function gateMyself(label, featureKey){
    const useApi=isApiAuthed(), key=featureKey || 'partner';
    let text=rnd(18);
    if(useApi){
      try{ const challenge=await MFAuth.request('/accountability/myself/challenge','POST',{featureKey:key}); text=challenge.challenge; }
      catch(e){toast(e.message||'Could not start the Myself challenge.');return false;}
    }
    let left = MYSELF_LIMIT;
    const body = () => `Type the text below exactly within ${left} seconds to turn off “${label}”.\n\n${text}`;
    const p = ask({title:'Type to confirm', body:body(), input:'Type the text here', ok:'Confirm'});
    const timer = setInterval(() => {
      left--; $('dlgBody').textContent = body();
      if(left <= 0) closeDlg('__timeout__');
    }, 1000);
    const v = await p;
    clearInterval(timer); $('dlgInput').onpaste = null;
    if(v === '__timeout__'){ toast('Time ran out. Nothing was changed.'); return false; }
    if(v === null){ return false; }
      if(v === text){
        if(useApi){
          try{ await MFAuth.request('/accountability/myself/verify','POST',{featureKey:key,response:v}); return true; }
          catch(e){toast(e.message||'The challenge could not be verified.');return false;}
        }
        return true;
      }
    toast('The text did not match. Nothing was changed.'); return false;
  }
  async function gateDelay(label, key){
    const k = key || 'partner', now = Date.now(), at = state.pending.delay[k];
    const useApi = isApiAuthed();
    if(at && now >= at){
      if(useApi){
        try{ await MFAuth.request('/accountability/delay/cancel', 'POST', { featureKey: k }); }
        catch(err){ toast(err.message); return false; }
      }
      delete state.pending.delay[k]; save(true); return true;
    }
    if(at){
      const r = await ask({title:'Waiting period', body:`“${label}” can be turned off in ${fmtDur(at-now)}.`, ok:'Cancel request', cancelText:'Keep waiting'});
      if(r){
        if(useApi){
          try{ await MFAuth.request('/accountability/delay/cancel', 'POST', { featureKey: k }); }
          catch(err){ toast(err.message); return false; }
        }
        delete state.pending.delay[k]; save(true); renderBlocking(); toast('Request cancelled');
      }
      return false;
    }
    const r = await ask({title:'24-hour waiting period', body:`To turn off “${label}”, MindFort waits 24 hours first. Start the waiting period now? Afterwards, turn it off again to confirm.`, ok:'Start waiting'});
    if(r){
      let unlockAt = now + DELAY_MS;
      if(useApi){
        try{
          const res = await MFAuth.request('/accountability/delay/start', 'POST', { featureKey: k });
          if(res && res.unlockAt) unlockAt = res.unlockAt;
        }catch(err){ toast(err.message); return false; }
      }
      state.pending.delay[k] = unlockAt; save(true); renderBlocking(); toast('Waiting period started');
    }
    return false;
  }
  async function gateFriend(label, key){
    const useApi = isApiAuthed();
    const featureKey = key || 'partner';
    if(!useApi) return true; // local mode: no enforcement anyway
    // Check status of any existing request for this feature.
    try{
      const st = await MFAuth.request('/accountability/friend/status','POST',{featureKey});
      if(st.status === 'approved'){
        const c = await MFAuth.request('/accountability/friend/consume','POST',{featureKey});
        if(c.consumed){ partnerApprovalStatus='none'; toast('Your partner approved this requested change.'); return true; }
      }
      if(st.status === 'pending'){
        partnerApprovalStatus='pending'; renderBlocking();
        await ask({title:'Authorization request pending', ok:'Refresh status', cancelText:'Close',
          body:'Your Accountability Partner has an email with Accept and Reject actions. This request expires in 24 hours.'});
        return false;
      }
      if(st.status === 'rejected'){
        partnerApprovalStatus='rejected'; renderBlocking();
        toast('Your trusted friend declined this request. Protection stays on.');
        return false;
      }
    }catch(e){ toast(e.message); return false; }

    // No request yet: create one — the trusted person receives an email approval code.
    try{
      const res = await MFAuth.request('/accountability/friend/request','POST',{featureLabel:label,featureKey});
      partnerApprovalStatus='pending';
      state.pending.friend = { label, at: Date.now() };
      save(true); renderBlocking();
      toast(res.message || 'Approval request sent to your trusted friend.');
    }catch(e){ toast(e.message); }
    return false;
  }

  /* ---------- Accountability partner request ---------- */
  let friendsData = null, partnerPollTimer = null, loadingFriends = false;
  // States in which an invitation still awaits the recipient's decision.
  const OPEN_INVITE_STATES = new Set(['pending','sent','created']);
  // Explicit display state model, mirroring the backend EmailInvitation.Status
  // enum. Every state gets its own badge so an expired or undelivered
  // invitation is never mislabelled as "Rejected".
  const STATUS_META = {
    accepted:{rank:5,label:'Accepted',cls:'partner-state-accepted'},
    pending:{rank:4,label:'Pending',cls:'partner-state-pending'},
    sent:{rank:4,label:'Pending',cls:'partner-state-pending'},
    created:{rank:4,label:'Pending',cls:'partner-state-pending'},
    expired:{rank:3,label:'Expired',cls:'partner-state-expired'},
    failed:{rank:2,label:'Not delivered',cls:'partner-state-failed'},
    rejected:{rank:1,label:'Rejected',cls:'partner-state-rejected'},
    revoked:{rank:0,label:'Removed',cls:'partner-state-rejected'}
  };
  const stateMeta = status => STATUS_META[String(status||'').toLowerCase()]
    || {rank:0,label:'Unknown',cls:'partner-state-rejected'};
  async function loadFriends(){
    const box = $('friendsBox'); if(!box || loadingFriends) return;
    if(!isApiAuthed()){ friendsData = null; renderFriends(); return; }
    loadingFriends = true;
    // Show a loading state only on the very first fetch (or after an error cleared the
    // box). The 7s poll reuses loadFriends, so a blanket message here would flicker.
    if(!box.childElementCount && !friendsData) box.textContent = 'Loading Accountability Partner status…';
    try{
      const prevMode = state.partnerMode, prevEmail = state.partnerEmail;
      const remote = await MFAuth.request('/user/data', 'GET');
      state = applyState(remote);
      try{ localStorage.setItem(KEY, JSON.stringify(state)); }catch(e){}
      const results = await Promise.all([
        MFAuth.request('/accountability/friends', 'GET'),
        MFAuth.request('/accountability/invites', 'GET'),
        MFAuth.request('/accountability/partner/removal-status', 'GET').catch(() => null)
      ]);
      const friendResult = results[0] || {};
      friendsData = {
        friends: Array.isArray(friendResult) ? friendResult : (Array.isArray(friendResult.friends) ? friendResult.friends : []),
        sent: Array.isArray(friendResult.sent) ? friendResult.sent : [],
        received: Array.isArray(friendResult.received) ? friendResult.received : [],
        emailInvites: results[1],
        removalStatus: results[2]
      };
      if(prevMode !== state.partnerMode || prevEmail !== state.partnerEmail){
        renderPartnerUiOnly();
      }
      renderFriends();
    }catch(e){
      box.textContent = 'Could not load Accountability Partner status (' + (e.status || 'network') + '): ' + (e.message || 'request failed');
      if(partnerPollTimer){ clearInterval(partnerPollTimer); partnerPollTimer = null; }
    }finally{ loadingFriends = false; }
  }
  async function respondToIncomingInvite(item, accept){
    const path = item.kind === 'email'
      ? '/accountability/invites/' + encodeURIComponent(item.id) + '/respond'
      : '/accountability/friends/' + encodeURIComponent(item.id) + '/' + (accept ? 'accept' : 'reject');
    const payload = item.kind === 'email' ? { accept } : {};
    await MFAuth.request(path, 'POST', payload);
    draftPartnerMode = null;
    await syncFromServer();
    await loadFriends();
    toast(accept ? 'Accountability Partner connected.' : 'Invitation rejected.');
  }
  function renderFriends(){
    const box = $('friendsBox'); if(!box) return;
    box.innerHTML = '';
    const data = friendsData || {}, ei = data.emailInvites || { sent:[], received:[] };
    const pendingReceived = [];
    const seenRec = new Set();
    (ei.received || []).forEach(x => {
      const st = String(x.status || 'pending').toLowerCase();
      const email = String(x.fromEmail || '').trim();
      // The backend reports an unanswered invitation as "sent" (legacy rows use
      // "pending"); both are still awaiting a decision and must be actionable.
      if(OPEN_INVITE_STATES.has(st) && email && !seenRec.has('email:' + x.id)){
        seenRec.add('email:' + x.id);
        pendingReceived.push({ id: x.id, fromEmail: email, kind: 'email' });
      }
    });
    (data.received || []).forEach(x => {
      const email = String(x.fromEmail || '').trim();
      if(email && !pendingReceived.some(p => p.fromEmail.toLowerCase() === email.toLowerCase())){
        pendingReceived.push({ id: x.id, fromEmail: email, kind: 'friend' });
      }
    });

    if(isApiAuthed() && pendingReceived.length){
      pendingReceived.forEach(item => {
        const row = document.createElement('div'); row.className = 'partner-status-row';
        const info = document.createElement('span'); info.className = 'partner-status-email';
        info.textContent = item.fromEmail + ' invited you';
        const actions = document.createElement('span'); actions.className = 'sched-actions';
        const acc = document.createElement('button'); acc.type = 'button'; acc.className = 'pill pill-solid'; acc.textContent = 'Accept';
        const rej = document.createElement('button'); rej.type = 'button'; rej.className = 'pill pill-outline'; rej.textContent = 'Reject';
        acc.onclick = async () => {
          acc.disabled = true; rej.disabled = true;
          try{ await respondToIncomingInvite(item, true); }
          catch(e){ toast(e.message || 'Could not accept invitation.'); acc.disabled = false; rej.disabled = false; }
        };
        rej.onclick = async () => {
          acc.disabled = true; rej.disabled = true;
          try{ await respondToIncomingInvite(item, false); }
          catch(e){ toast(e.message || 'Could not reject invitation.'); acc.disabled = false; rej.disabled = false; }
        };
        actions.append(acc, rej);
        row.append(info, actions);
        box.append(row);
      });
    }

    if(state.partnerMode!=='friend' && draftPartnerMode!=='friend') return;
    if(!isApiAuthed()){
      const note=document.createElement('p'); note.className='partner-note';
      note.textContent='Log in to send an Accountability Partner request.'; box.append(note); return;
    }
    const statuses=[];
    const add=(email,status)=>{if(email&&status)statuses.push({email:String(email).trim(),status:String(status).toLowerCase()});};
    (ei.sent||[]).forEach(x=>add(x.email,x.status));
    (ei.received||[]).filter(x=>String(x.status||'').toLowerCase()==='accepted').forEach(x=>add(x.fromEmail,'accepted'));
    (data.friends||[]).forEach(x=>add(x.email,'accepted'));
    (data.sent||[]).forEach(x=>add(x.toEmail,'pending'));
    const preferred=String(state.partnerEmail||'').trim();
    const match=preferred ? statuses.filter(x=>x.email.toLowerCase()===preferred.toLowerCase()) : statuses;
    const current=match.sort((a,b)=>stateMeta(b.status).rank-stateMeta(a.status).rank)[0]||null;
    const currentActive = !!current && (current.status==='accepted' || OPEN_INVITE_STATES.has(current.status));
    const btnPartner = $('btnPartner');
    if(btnPartner){
      btnPartner.hidden = currentActive || !(draftPartnerMode || state.partnerMode);
    }
    if(current){
      const row=document.createElement('div'); row.className='partner-status-row';
      // Keep the address and its status badge in one group so they always stay
      // together, with the action button aligned to the right edge.
      const main=document.createElement('span'); main.className='partner-status-main';
      const email=document.createElement('span'); email.className='partner-status-email'; email.textContent=current.email;
      const meta=stateMeta(current.status);
      const pill=document.createElement('span');
      pill.className='partner-state '+meta.cls;
      pill.textContent=meta.label;
      main.append(email,pill);
      row.append(main); box.append(row);
      if(current.status==='accepted' && state.partnerMode!=='friend'){
        const activate=document.createElement('button'); activate.type='button';
        activate.className='pill pill-solid';
        activate.textContent='Switch to Friend mode';
        activate.onclick=()=>chooseMode('friend', current.email);
        row.append(activate);
      }
      if(currentActive && state.partnerMode==='friend'){
        const remove=document.createElement('button'); remove.type='button';
        remove.className='pill pill-outline partner-remove';
        remove.textContent=current.status==='accepted'?'Remove partner':'Cancel request';
        remove.onclick=async()=>{
          remove.disabled=true;
          try{
            const res=await MFAuth.request('/accountability/partner','DELETE');
            if(res && res.removalPending){
              partnerApprovalStatus='pending';
              await ask({title:'Removal request sent', ok:'OK', cancel:false,
                body:'Your Accountability Partner must approve ending the arrangement. '
                   + 'It stays active until they respond to the email; nothing changes if they '
                   + 'reject it or the request expires.'});
            }else{
              draftPartnerMode=null; partnerApprovalStatus='none';
              toast('Accountability Partner removed.');
            }
            await loadFriends(); renderPartner();
          }catch(e){toast(e.message||'The partner could not be removed.');}
          finally{remove.disabled=false;}
        };
        row.append(remove);
      }
    }
    // Owner-visible removal status + the documented recovery path (only offered while
    // Uninstall Protection is not active; the backend enforces that limit).
    const removal=data.removalStatus;
    if(removal && removal.status && removal.status!=='none'){
      const REMOVAL_LABEL={pending:'Pending approval',approved:'Removal approved',rejected:'Removal rejected',expired:'Request expired',failed:'Removal could not be applied'};
      const srow=document.createElement('div'); srow.className='partner-status-row';
      const sinfo=document.createElement('span'); sinfo.className='partner-status-email';
      sinfo.textContent='Partner removal: ' + (REMOVAL_LABEL[removal.status] || removal.status);
      srow.append(sinfo); box.append(srow);
    }
    if(removal && removal.hasPartner && removal.partnerEmail
        && (!state.uninstallProtection || !state.uninstallProtection.active)){
      const rrow=document.createElement('div'); rrow.className='partner-status-row';
      const rinfo=document.createElement('span'); rinfo.className='partner-status-email';
      rinfo.textContent='Cannot reach this partner account?';
      const rbtn=document.createElement('button'); rbtn.type='button';
      rbtn.className='pill pill-outline'; rbtn.textContent='Recover access';
      rbtn.onclick=async()=>{
        const ok=await ask({title:'End partnership without the partner?', ok:'End partnership',
          body:'Only use this if the partner account is inaccessible or abandoned. '
             + 'This is audit-logged and is only allowed while Uninstall Protection is not active.'});
        if(!ok) return;
        rbtn.disabled=true;
        try{
          await MFAuth.request('/accountability/partner/recovery','POST',{});
          state.partnerMode=''; state.partnerEmail=''; draftPartnerMode=null;
          await syncFromServer(); await loadFriends(); renderPartner();
          toast('Partnership ended via the recovery path.');
        }catch(e){toast(e.message||'Recovery is not available right now.');}
        finally{rbtn.disabled=false;}
      };
      rrow.append(rinfo,rbtn); box.append(rrow);
    }
    if(!currentActive){
      const form=document.createElement('form'); form.className='partner-request-form';
      const label=document.createElement('label'); label.className='field'; label.append(document.createTextNode("Enter your friend's Gmail address"));
      const input=document.createElement('input'); input.type='email'; input.name='partnerEmail'; input.autocomplete='off'; input.required=true;
      input.placeholder='friend@gmail.com'; input.value='';
      label.append(input);
      const button=document.createElement('button'); button.type='submit'; button.className='btn'; button.textContent='Send Request';
      form.append(label,button); box.append(form);
      form.onsubmit=async event=>{
        event.preventDefault();
        const emailValue=input.value.trim().toLowerCase();
        if(!EMAIL_RE.test(emailValue)){ toast('Enter a valid email address.'); input.focus(); return; }
        const me=MFAuth.current();
        if(me&&String(me.email).toLowerCase()===emailValue){toast('Choose someone other than yourself.');return;}
        button.disabled=true; button.textContent='Sending…';
        try{
          const inviteRes = await MFAuth.request('/accountability/friends/invite','POST',{email:emailValue});
          if(inviteRes && inviteRes.modeChanged){
            draftPartnerMode=null; state.partnerMode='friend'; state.partnerEmail=emailValue; save(true);
          }
          await syncFromServer();
          await loadFriends();
          toast((inviteRes && inviteRes.message) || ('Invitation sent to ' + emailValue));
        }catch(e){
          toast(e.message||'The request could not be sent.');
          await loadFriends();
        }finally{ button.disabled=false; button.textContent='Send Request'; }
      };
    }
    if(current && OPEN_INVITE_STATES.has(current.status)){
      if(!partnerPollTimer) partnerPollTimer=setInterval(loadFriends,7000);
    }else if(partnerPollTimer){ clearInterval(partnerPollTimer); partnerPollTimer=null; }
  }
  /* ---------- Blocking page ---------- */
  function subFor(r){
    if(r.k === 'msg') return state.screen.msg;
    if(r.k === 'count') return state.screen.count + (state.screen.count === 1 ? ' second' : ' seconds');
    if(r.k === 'redir') return state.screen.redirect || 'Not set';
    if(r.k === 'uninstall'){
      if(protectionIsActive()){
        const expiry=new Date(state.uninstallProtection.expiresAt);
        const auth=partnerApprovalStatus==='pending'?' Partner authorization pending.':partnerApprovalStatus==='rejected'?' Partner rejected the last request.':'';
        return `Dashboard settings locked until ${expiry.toLocaleString()} · ${fmtProtectionRemaining(expiry.getTime()-Date.now())} remaining.${auth} Extension removal is not enforced.`;
      }
      if(state.uninstallProtection?.expiresAt) return 'Duration ended. You can turn off this setting or start a new lock.';
      return 'Locks dashboard setting changes for a duration; unmanaged browser removal is not prevented.';
    }
    const d = state.pending.delay[r.k];
    if(state.partnerMode === 'timedelay' && d) return Date.now() >= d ? 'Waiting period over: you can turn it off' : 'Can be turned off in ' + fmtDur(d - Date.now());
    if(state.partnerMode === 'friend' && state.pending.friend && state.pending.friend.label === r.t) return 'Waiting for friend approval';
    return '';
  }
  async function editScreen(k){
    const prev = clone(state.screen);
    if(k === 'msg'){
      const v = await ask({title:'Blocked screen message', input:'Message', value:state.screen.msg, ok:'Save'});
      if(typeof v !== 'string') return;
      if(!v.trim() || v.trim().length > 80){ toast('Enter a message of 1–80 characters'); return; }
      state.screen.msg = v.trim();
    } else if(k === 'count'){
      const v = await ask({title:'Blocked screen countdown', input:'Seconds (1–60)', value:String(state.screen.count), ok:'Save'});
      if(typeof v !== 'string') return;
      const n = Number(v.trim());
      if(!Number.isInteger(n) || n < 1 || n > 60){ toast('Enter a whole number from 1 to 60'); return; }
      state.screen.count = n;
    } else {
      const v = await ask({title:'Redirect after closing', body:'Enter a full web address, or leave empty for none.', input:'https://example.com', value:state.screen.redirect, ok:'Save'});
      if(typeof v !== 'string') return;
      const t = v.trim();
      if(t){ try{ const u = new URL(t); if(!/^https?:$/.test(u.protocol)) throw 0; }catch(e){ toast('Enter a valid http(s) address'); return; } }
      state.screen.redirect = t;
    }
    if(isApiAuthed()){
      const ok = await saveToServer();
      if(!ok){ state.screen = prev; renderBlocking(); return; }
    } else {
      save(true);
    }
    renderBlocking(); toast('Saved');
  }

  function renderPartnerUiOnly(){
    const host=$('partnerOptions'); if(!host) return;
    host.innerHTML='';
    // Always highlight the server-authoritative active mode — never show a draft switch as active.
    const activeMode=state.partnerMode || '';
    Object.entries(MODES).forEach(([key, value])=>{
      const b=document.createElement('button'); b.type='button'; b.className='opt'+(activeMode===key?' on':'');
      b.setAttribute('role','radio'); b.setAttribute('aria-checked', String(activeMode===key));
      const dot=document.createElement('span'); dot.className='dot';
      const txt=document.createElement('span'); txt.className='opt-t';
      const title=document.createElement('strong'); title.textContent=value.t;
      const desc=document.createElement('small'); desc.textContent=value.d;
      txt.append(title,desc); b.append(dot,txt); b.onclick=()=>chooseMode(key); host.append(b);
    });
    $('btnPartner').hidden=!activeMode || activeMode==='friend';
    const modePending = state.modeSwitch && state.modeSwitch.status === 'pending';
    const modeRejected = state.modeSwitch && state.modeSwitch.status === 'rejected';
    let msg = activeMode==='friend'?'Send an invitation to one trusted person.':activeMode==='myself'?MODES.myself.d:activeMode==='timedelay'?MODES.timedelay.d:'Choose how you want accountability enforced.';
    if(draftPartnerMode==='friend' && activeMode!=='friend'){
      msg += ' Invite a partner below. Your current mode (' + (MODES[activeMode] ? MODES[activeMode].t : 'none') + ') stays active until the invitation is accepted and you complete the authorization step.';
    }
    if(modePending){
      msg += ' A mode-change request is awaiting your partner\u2019s approval; the current mode stays active until they respond.';
    }else if(modeRejected){
      msg += ' Your last mode-change request was rejected by your partner; the current mode remains active.';
    }
    $('partnerInstructions').textContent = msg;
  }
  function renderPartner(){
    renderPartnerUiOnly();
    loadFriends();
  }
  function findAcceptedFriendEmail(){
    const data = friendsData || {}, ei = data.emailInvites || { sent:[], received:[] };
    const sentAcc = (ei.sent || []).find(x => String(x.status || '').toLowerCase() === 'accepted');
    if(sentAcc && sentAcc.email) return String(sentAcc.email).trim().toLowerCase();
    const recAcc = (ei.received || []).find(x => String(x.status || '').toLowerCase() === 'accepted');
    if(recAcc && recAcc.fromEmail) return String(recAcc.fromEmail).trim().toLowerCase();
    const fr = (data.friends || []).find(x => x && x.email);
    if(fr && fr.email) return String(fr.email).trim().toLowerCase();
    return '';
  }
  const EMAIL_RE = /^[^\s@]+@[^\s@]+\.[^\s@]{2,}$/;
  async function chooseMode(mode, explicitPartnerEmail = ''){
    const activeMode = state.partnerMode || '';
    if(activeMode === mode && !explicitPartnerEmail) return;

    // Surface any pending partner approval request immediately rather than pretending a switch started.
    if(activeMode === 'friend' && state.modeSwitch && state.modeSwitch.status === 'pending'){
      await ask({
        title:'Mode change awaiting partner approval',
        ok:'OK',
        cancel:false,
        body:'A mode-change request is already pending with your Accountability Partner. '
           + 'Friend mode stays active until your partner approves or rejects the request.'
      });
      await syncFromServer();
      renderPartner();
      return;
    }

    if(mode === 'friend' && !requireAuth({view:'blocking',message:'Log in to use Friend accountability.',action:()=>chooseMode('friend')})) return;

    // Switching TO Friend mode:
    if(mode === 'friend'){
      const partnerEmail = explicitPartnerEmail || findAcceptedFriendEmail();
      if(!partnerEmail){
        if(activeMode === 'myself' || activeMode === 'timedelay'){
          await ask({
            title:'Accepted partner required before switching',
            ok:'Open partner invite',
            cancel:false,
            body:'You are currently in ' + MODES[activeMode].t + ' mode.\n\n'
               + 'Switching to Friend mode requires an accepted Accountability Partner invitation AND '
               + 'completing your ' + MODES[activeMode].t + ' authorization. '
               + 'Your current mode stays active until both steps are finished.'
          });
        }
        draftPartnerMode = 'friend';
        renderPartner(); renderBlocking();
        return;
      }
      // Accepted partner exists — enforce current mode authorization BEFORE changing state.
      if(isApiAuthed()){
        if(activeMode === 'myself' || activeMode === 'timedelay' || protectionIsActive()){
          const okGate = await gate('Switch accountability mode to Friend', 'partner');
          if(!okGate){ renderPartner(); renderBlocking(); return; }
        }
        try{
          const updated = await MFAuth.request('/user/data', 'PUT', {
            partnerMode: 'friend',
            partnerEmail
          });
          state = applyState(updated);
          draftPartnerMode = null;
          try{ localStorage.setItem(KEY, JSON.stringify(state)); }catch(e){}
          renderPartner(); renderBlocking();
          toast('Friend mode is now active');
        }catch(err){
          await syncFromServer();
          renderPartner(); renderBlocking();
          await ask({title:'Could not switch to Friend mode', ok:'OK', cancel:false,
            body: err.message || 'Complete the required authorization before switching modes.'});
        }
        return;
      }
      // Local mode fallback
      if(activeMode && !(await gate('Switch accountability mode to Friend', 'partner'))) return;
      state.partnerMode = 'friend'; state.partnerEmail = partnerEmail; draftPartnerMode = null;
      save(true); renderPartner(); renderBlocking(); toast('Friend mode is now active');
      return;
    }

    // Switching TO Myself mode (from none, TimeDelay, OR Friend):
    // Always show the prominent 4-5 line confirmation + acknowledgement + random text challenge.
    if(mode === 'myself'){
      if(activeMode === 'timedelay'){
        const delayOk = await gateDelay('Switch from TimeDelay to Myself', 'partner');
        if(!delayOk){ renderPartner(); renderBlocking(); return; }
      }
      const subtitle = activeMode === 'friend'
        ? 'Switching from Friend mode requires typing the verification text below. Uninstall Protection will be turned off once it is accepted.'
        : (activeMode === 'timedelay' ? 'TimeDelay waiting period verified.' : '');
      const confirmed = await myselfModeSwitchFlow(subtitle);
      if(!confirmed){ renderPartner(); renderBlocking(); return; }

      if(isApiAuthed()){
        try{
          const updated = await MFAuth.request('/user/data', 'PUT', {
            partnerMode: 'myself',
            partnerEmail: ''
          });
          state = applyState(updated);
          draftPartnerMode = null;
          try{ localStorage.setItem(KEY, JSON.stringify(state)); }catch(e){}
          renderPartner(); renderBlocking();
          toast('Myself mode is now active');
        }catch(err){
          await syncFromServer();
          renderPartner(); renderBlocking();
          await ask({
            title: err.status === 409 ? 'Partner approval required' : 'Mode switch restricted',
            ok: 'OK',
            cancel: false,
            body: err.message || 'Your current accountability mode remains active until the required authorization is completed.'
          });
        }
        return;
      }
      state.partnerMode = 'myself'; state.partnerEmail = ''; draftPartnerMode = null;
      save(true); renderPartner(); renderBlocking(); toast('Myself mode is now active');
      return;
    }

    // Switching TO TimeDelay mode (from none, Myself, OR Friend):
    if(mode === 'timedelay'){
      if(activeMode === 'myself'){
        const okGate = await gate('Switch from Myself to TimeDelay', 'partner');
        if(!okGate){ renderPartner(); renderBlocking(); return; }
      }
      if(isApiAuthed()){
        try{
          const updated = await MFAuth.request('/user/data', 'PUT', {
            partnerMode: 'timedelay',
            partnerEmail: ''
          });
          state = applyState(updated);
          draftPartnerMode = null;
          try{ localStorage.setItem(KEY, JSON.stringify(state)); }catch(e){}
          renderPartner(); renderBlocking();
          toast('TimeDelay is now active');
        }catch(err){
          await syncFromServer();
          renderPartner(); renderBlocking();
          await ask({
            title: err.status === 409 ? 'Partner approval required' : 'Mode switch restricted',
            ok: 'OK',
            cancel: false,
            body: err.message || 'Your current accountability mode remains active until the required authorization is completed.'
          });
        }
        return;
      }
      if(activeMode === 'friend'){
        toast('Switching from Friend mode requires backend partner approval.');
        return;
      }
      state.partnerMode = 'timedelay'; state.partnerEmail = ''; draftPartnerMode = null;
      save(true); renderPartner(); renderBlocking(); toast('TimeDelay is now active');
    }
  }

  async function changeUninstallProtection(){
    if(!isApiAuthed()){
      if(!requireAuth({view:'blocking',message:'Log in to configure duration-based protection.'})) return;
      return;
    }
    if(protectionIsActive()){
      await disableUninstallProtection();
      return;
    }
    // Friend mode needs a configured partner so protected settings can be
    // authorized. Myself mode is self-sufficient — no Friend required.
    if(state.partnerMode === 'friend' && !String(state.partnerEmail||'').trim()){
      const setup = await ask({title:'Accountability Partner required',
        body:'Friend mode needs an Accountability Partner so protected settings can only be changed with their approval.\n\nSet one up first under Accountability Partner → Friend.',
        ok:'Open partner settings', cancelText:'Cancel'});
      if(setup !== null){ setPartnerOpen(true); $('partnerCard')?.scrollIntoView({behavior:'smooth'}); }
      return;
    }
    let choice=await ask({title:'Lock your protection',body:'How many days do you want to lock your protection?',ok:'Next',select:[
      {l:'1 day',v:'1'},{l:'3 days',v:'3'},{l:'7 days',v:'7'},{l:'15 days',v:'15'},{l:'30 days',v:'30'},{l:'Custom number of days',v:'custom'}
    ]});
    if(choice===null) return;
    let days=Number(choice);
    if(choice==='custom'){
      const value=await ask({title:'Custom protection duration',body:'Enter a whole number from 1 to 365 days.',input:'Days',ok:'Next'});
      if(typeof value!=='string') return;
      days=Number(value.trim());
    }
    if(!Number.isInteger(days)||days<1||days>365){toast('Choose a whole number from 1 to 365 days.');return;}
    const expiry=new Date(Date.now()+days*86400000);
    const confirmed=await ask({title:'Confirm protection lock',body:`Lock dashboard setting changes for ${days} day${days===1?'':'s'}, until ${expiry.toLocaleString()}? A normal Chrome extension cannot prevent removal or disabling on an unmanaged browser.`,ok:'Start lock'});
    if(!confirmed) return;
    try{
      const protection=await MFAuth.request('/protection/start','POST',{days});
      state.uninstallProtection=protection; state.toggles.uninstall=true;
      save(true); renderBlocking(); toast('Dashboard settings locked until '+new Date(protection.expiresAt).toLocaleString());
    }catch(e){toast(e.message||'Protection could not be started.');}
  }

  /* Turning Uninstall Protection OFF. The backend owns the decision (mode + waiting
     period); this UI only drives it. "friend" mode emails the Accountability Partner,
     "myself" mode requires a server-issued random phrase plus the waiting period. */
  async function disableUninstallProtection(){
    let st;
    try{ st = await MFAuth.request('/protection/disable/status','GET'); }
    catch(e){ toast(e.message||'Could not read the Uninstall Protection status.'); return; }
    if(st.mode === 'friend'){
      let res = null;
      try{ res = await MFAuth.request('/protection/disable/request','POST',{}); }
      catch(e){ toast(e.message||'The approval request could not be sent.'); return; }
      await ask({title:'Approval request sent', ok:'OK', cancel:false,
        body:'Uninstall Protection stays ON until your Accountability Partner approves.'
           + (st.partnerEmail ? '\n\nRequest sent to ' + st.partnerEmail + '.' : '')
           + (res && res.message ? '\n\n' + res.message : '')});
      renderBlocking();
      return;
    }
    // Myself mode: get a fresh random phrase; the waiting period is server-timed and
    // survives a refresh or a clock change.
    let req;
    try{ req = await MFAuth.request('/protection/disable/request','POST',{}); }
    catch(e){ toast(e.message||'The confirmation could not be started.'); return; }
    const phrase = String(req.phrase || '');
    const waitMs = Math.max(0, Number(req.remainingMillis) || 0);
    const mode = String(req.mode || st.mode || 'myself');
    const waitText = waitMs > 0 ? fmtProtectionRemaining(waitMs) : '';
    const bodyText = mode === 'friend'
      ? 'Your protection is currently enabled. This action requires the configured waiting period'
        + (waitText ? ' (' + waitText + ')' : '')
        + " and your Accountability Partner's approval. Complete the required confirmation process after the restrictions are satisfied."
      : 'Your protection is currently enabled. To disable it, enter the complete random confirmation text below.'
        + (waitText ? ' A waiting period of ' + waitText + ' also applies.' : '')
        + ' Once confirmed, your protection will be turned OFF.';
    const typed = await ask({
      title:'Are you sure you want to disable Uninstall Protection?',
      body:bodyText + '\n\nType this exact phrase to confirm:\n\n' + phrase,
      input:phrase, ok:'Confirm'});
    if(typeof typed !== 'string') return;
    let out;
    try{ out = await MFAuth.request('/protection/disable/confirm','POST',{phrase:typed}); }
    catch(e){ toast(e.message||'The confirmation text did not match. Nothing was changed.'); return; }
    if(out.disabled){
      state.toggles.uninstall = false;
      state.uninstallProtection = { active:false, startedAt:null, expiresAt:null, remainingMillis:0,
        backendSettingsLocked:false, extensionRemovalEnforced:false, managedPolicyRequired:true };
      save(true); renderBlocking(); toast('Uninstall Protection is now off.');
      return;
    }
    await ask({title:'Confirmation accepted — waiting period active', ok:'OK', cancel:false,
      body:'Your confirmation was accepted, but Uninstall Protection stays ON for another '
         + fmtProtectionRemaining(Number(out.remainingMillis) || 0)
         + '.\n\nReturn after the waiting period and confirm again to finish.'});
    renderBlocking();
  }

  function renderBlocking(){
    renderPartner();
    const host = $('sections'); host.innerHTML = '';
    GROUPS.forEach(g => {
      const sec = document.createElement('div'); sec.className = 'sec';
      sec.innerHTML = `<div class="sec-head">${ic(g.icon,'fill')}${g.title}</div><div class="card"></div>`;
      const card = sec.querySelector('.card');
      g.rows.forEach(r => {
        const row = document.createElement('div'); row.className = 'row frow';
        const label = document.createElement('div'); label.className = 'label';
        const wrap = document.createElement('span');
        const name = document.createElement('span'); name.className = 'name'; name.textContent = r.t; wrap.append(name);
        const sub = subFor(r);
        if(sub){ const sm = document.createElement('small'); sm.textContent = sub; wrap.append(sm); }
        label.append(wrap); row.append(label);

        if(r.k==='uninstall'){
          const cb=document.createElement('input'); cb.type='checkbox'; cb.className='switch';
          cb.setAttribute('aria-label',r.t);
          cb.checked=protectionIsActive() || !!state.toggles.uninstall;
          cb.onchange=async()=>{
            const requested=cb.checked;
            cb.checked=!requested;
            await changeUninstallProtection();
            renderBlocking();
          };
          row.append(cb);
        } else if(r.edit){
          const b = document.createElement('button'); b.className = 'edit'; b.setAttribute('aria-label', 'Edit ' + r.t); b.innerHTML = ic('pencil','fill');
          b.onclick = () => editScreen(r.k); row.append(b);
        } else {
          const cb = document.createElement('input'); cb.type = 'checkbox'; cb.className = 'switch'; cb.setAttribute('aria-label', r.t);
          cb.checked = !!state.toggles[r.k];
          cb.onchange = async () => {
            const want = cb.checked;
            if(!want && (state.partnerMode || protectionIsActive())){
              cb.checked = true;                       // stay ON until the partner check passes
              const ok = await gate(r.t, r.k);
              if(!ok){ renderBlocking(); return; }
            }
            const prev = !!state.toggles[r.k];
            state.toggles[r.k] = want;
            if(isApiAuthed()){
              const ok = await saveToServer();
              if(!ok){ state.toggles[r.k] = prev; renderBlocking(); return; }
            } else {
              save(true);
            }
            renderBlocking();
          };
          row.append(cb);
        }
        const i = document.createElement('button'); i.className = 'info'; i.setAttribute('aria-label', 'About ' + r.t); i.innerHTML = ic('info');
        i.onclick = () => ask({title:r.t, body:r.info, ok:'Got it', cancel:false}); row.append(i);
        card.append(row);
      });
      host.append(sec);
    });

    // Blocking Schedules section
    const sSec = document.createElement('div'); sSec.className = 'sec';
    sSec.innerHTML = `<div class="sec-head">${ic('clock','')}Blocking Schedules</div><div class="card"></div>`;
    const sCard = sSec.querySelector('.card');
    (state.schedules || []).forEach((sched, idx) => {
      const row = document.createElement('div'); row.className = 'row frow frow-sched';
      const label = document.createElement('div'); label.className = 'label';
      const wrap = document.createElement('span');
      const name = document.createElement('span'); name.className = 'name'; name.textContent = sched.name;
      const cats = (sched.categories && sched.categories.length) ? ' · ' + sched.categories.join(', ') : '';
      const siteList = Array.isArray(sched.sites) ? sched.sites : [];
      const siteTxt = siteList.length ? ' · sites: ' + siteList.slice(0, 3).join(', ') + (siteList.length > 3 ? '…' : '') : '';
      const tzTxt = sched.timeZone ? ' · ' + sched.timeZone : '';
      const sm = document.createElement('small'); sm.textContent = `${sched.startTime}–${sched.endTime} · ${(sched.daysOfWeek || ['MON','TUE','WED','THU','FRI']).join(', ')}${cats}${siteTxt}${tzTxt}`;
      wrap.append(name, sm); label.append(wrap); row.append(label);

      const cb = document.createElement('input'); cb.type = 'checkbox'; cb.className = 'switch'; cb.setAttribute('aria-label', 'Toggle ' + sched.name);
      cb.checked = !!sched.enabled;
      cb.onchange = async () => {
        const want = cb.checked;
        if(!want && (state.partnerMode || protectionIsActive())){
          cb.checked = true;
          if(!(await gate(sched.name, 'sched_' + sched.id))){ renderBlocking(); return; }
        }
        if(isApiAuthed() && sched.id){
          try{
            const updated = await MFAuth.request('/schedules/' + encodeURIComponent(sched.id), 'PUT', { enabled: want });
            state.schedules[idx] = updated;
          }catch(err){
            toast(err.message);
            renderBlocking();
            return;
          }
        } else {
          sched.enabled = want;
        }
        save(true); renderBlocking();
      };
      row.append(cb);

      const actWrap = document.createElement('div');
      actWrap.className = 'sched-actions';
      const ed = document.createElement('button'); ed.className = 'edit'; ed.setAttribute('aria-label', 'Edit ' + sched.name); ed.innerHTML = ic('pencil','fill');
      ed.onclick = () => editSchedule(idx);
      const rm = document.createElement('button'); rm.className = 'info'; rm.setAttribute('aria-label', 'Delete ' + sched.name); rm.innerHTML = ic('trash');
      rm.onclick = async () => {
        if(sched.enabled && (state.partnerMode || protectionIsActive()) && !(await gate(sched.name, 'sched_' + sched.id))) return;
        if(isApiAuthed() && sched.id){
          try{ await MFAuth.request('/schedules/' + encodeURIComponent(sched.id), 'DELETE'); }
          catch(err){ toast(err.message); return; }
        }
        state.schedules.splice(idx, 1); save(true); renderBlocking(); toast('Schedule removed');
      };
      actWrap.append(ed, rm);
      row.append(actWrap);
      sCard.append(row);
    });
    const addRow = document.createElement('div'); addRow.className = 'row frow frow-add';
    addRow.innerHTML = `<div class="label"><span><span class="name">Add blocking schedule</span><small>Automatically enforce blocking during set hours</small></span></div>`;
    const addBtn = document.createElement('button'); addBtn.className = 'pill pill-outline'; addBtn.textContent = 'Add';
    addBtn.onclick = addSchedule;
    addRow.append(addBtn);
    sCard.append(addRow);
    host.append(sSec);
  }

  const STRICT_TIME_RE = /^([01]\d|2[0-3]):[0-5]\d-([01]\d|2[0-3]):[0-5]\d$/;
  const VALID_CATS = ['adult','media','shorts','wachan','tgsearch'];
  const VALID_DAYS = ['MON','TUE','WED','THU','FRI','SAT','SUN'];

  async function promptScheduleDetails(defaults = {}){
    const name = await ask({title: defaults.id ? 'Edit schedule' : 'New blocking schedule', body:'Name your schedule (e.g. Deep Work).', input:'Work hours', value: defaults.name || '', ok:'Next'});
    if(typeof name !== 'string') return null;
    const cleanName = name.trim();
    if(!cleanName || cleanName.length > 60){ toast('Schedule name must be 1–60 characters'); return null; }

    const defWindow = `${defaults.startTime || '09:00'}-${defaults.endTime || '17:00'}`;
    const windowStr = await ask({title:'Schedule hours', body:'Enter daily active window as HH:MM-HH:MM (24-hour format, 00:00–23:59).', input:'09:00-17:00', value:defWindow, ok:'Next'});
    if(typeof windowStr !== 'string') return null;
    const m = windowStr.trim().match(/^(([01]\d|2[0-3]):[0-5]\d)\s*-\s*(([01]\d|2[0-3]):[0-5]\d)$/);
    if(!m){ toast('Use valid 24h HH:MM-HH:MM format (e.g. 09:00-17:00)'); return null; }

    const defDays = (defaults.daysOfWeek && defaults.daysOfWeek.length ? defaults.daysOfWeek : ['MON','TUE','WED','THU','FRI']).join(',');
    const daysStr = await ask({title:'Active days', body:'Comma-separated days (MON,TUE,WED,THU,FRI,SAT,SUN).', input:'MON,TUE,WED,THU,FRI', value:defDays, ok:'Next'});
    if(typeof daysStr !== 'string') return null;
    const days = daysStr.split(',').map(x => x.trim().toUpperCase().slice(0,3)).filter(d => VALID_DAYS.includes(d));
    if(!days.length){ toast('Enter at least one valid day (MON–SUN)'); return null; }

    const defCats = (defaults.categories && defaults.categories.length ? defaults.categories : ['shorts','media']).join(',');
    const catStr = await ask({title:'Categories to block', body:'Comma-separated keys: adult, media, shorts, wachan, tgsearch', input:'shorts,media', value:defCats, ok:'Next'});
    if(typeof catStr !== 'string') return null;
    const categories = catStr.split(',').map(x => x.trim().toLowerCase()).filter(c => VALID_CATS.includes(c));

    const defSites = (defaults.sites && defaults.sites.length ? defaults.sites : []).join(',');
    const sitesStr = await ask({title:'Schedule sites/keywords', body:'Optional. Comma-separated websites or keywords blocked only during this schedule (e.g. reddit.com, shopping). Leave empty for none.', input:'site or keyword', value:defSites, ok:'Next'});
    if(typeof sitesStr !== 'string') return null;
    const sites = sitesStr.split(',').map(x => x.trim().toLowerCase()).filter(Boolean).slice(0, 50);

    const defTz = defaults.timeZone || (Intl.DateTimeFormat().resolvedOptions().timeZone || '');
    const tzStr = await ask({title:'Time zone', body:'Optional IANA time zone for this schedule (e.g. Asia/Kolkata). Leave empty to use this device\u2019s default.', input:'UTC', value:defTz, ok:'Save'});
    if(typeof tzStr !== 'string') return null;
    const timeZone = tzStr.trim();
    if(timeZone){
      try{ new Intl.DateTimeFormat('en-US', { timeZone }); }
      catch(e){ toast('Unknown time zone. Use an IANA id like Asia/Kolkata or UTC.'); return null; }
    }

    return { name: cleanName, startTime: m[1], endTime: m[3], daysOfWeek: days, categories, sites, timeZone, enabled: defaults.enabled !== undefined ? !!defaults.enabled : true };
  }

  async function addSchedule(){
    const payload = await promptScheduleDetails();
    if(!payload) return;
    if(isApiAuthed()){
      try{
        const created = await MFAuth.request('/schedules', 'POST', payload);
        state.schedules.push(created);
        save(true); renderBlocking(); toast('Schedule saved');
      }catch(err){ toast(err.message); }
    } else {
      state.schedules.push({ id: 'local_' + Date.now(), ...payload });
      save(true); renderBlocking(); toast('Schedule saved');
    }
  }

  async function editSchedule(idx){
    const sched = state.schedules[idx];
    if(!sched) return;
    if(sched.enabled && (state.partnerMode || protectionIsActive())
        && !(await gate(sched.name, 'sched_' + sched.id))) return;
    const payload = await promptScheduleDetails(sched);
    if(!payload) return;
    if(isApiAuthed() && sched.id){
      try{
        const updated = await MFAuth.request('/schedules/' + encodeURIComponent(sched.id), 'PUT', payload);
        state.schedules[idx] = updated;
        save(true); renderBlocking(); toast('Schedule updated');
      }catch(err){ toast(err.message); }
    } else {
      state.schedules[idx] = Object.assign({}, sched, payload);
      save(true); renderBlocking(); toast('Schedule updated');
    }
  }

  function fmt(s){ return String(Math.floor(s/60)).padStart(2,'0')+':'+String(s%60).padStart(2,'0'); }
  function renderFocus(){
    $('fabFocusText').textContent = focus ? fmt(Math.max(0,Math.ceil((focus.end-Date.now())/1000))) : 'Focus Mode';
  }
  function restoreFocusTimer(){
    if(focus && focus.id){ clearInterval(focus.id); focus = null; }
    if(state.focusEnd && state.focusEnd > Date.now()){
      const end = state.focusEnd;
      focus = { end };
      focus.id = setInterval(() => {
        if(Date.now() >= focus.end){
          clearInterval(focus.id); focus = null; state.focusEnd = 0; save(true);
          toast('Focus session complete');
        }
        renderFocus();
      }, 500);
    } else if(state.focusEnd){
      state.focusEnd = 0; save(true);
    }
  }
  async function focusClick(){
    if(focus){
      const r = await ask({title:'Focus Mode', body:'End your focus session now?', ok:'End session'});
      if(r){
        if(isApiAuthed()){
          try{ await MFAuth.request('/focus/stop', 'POST', {}); }
          catch(err){ toast(err.message); return; }
        }
        clearInterval(focus.id); focus = null; state.focusEnd = 0; save(true);
        renderFocus();
      }
      return;
    }
    const v = await ask({title:'Focus Mode', body:'Choose how long to stay focused.', ok:'Start',
      select:[15,25,45,60].map(m => ({v:m, l:m+' minutes'}))});
    if(!v) return;
    const mins = Number(v);
    let end = Date.now() + mins * 60000;
    if(isApiAuthed()){
      try{
        const res = await MFAuth.request('/focus/start', 'POST', { durationMinutes: mins });
        if(res.focus && res.focus.endTime) end = res.focus.endTime;
      }catch(err){ toast(err.message); return; }
    }
    state.focusEnd = end;
    save(true);
    restoreFocusTimer();
    renderFocus();
  }

  /* ---------- Blocklist ---------- */
  const currentItems = () => state.lists[mainTab][subTab];
  function renderList(){
    const L = state.lists[mainTab];
    const [a, b] = $('segSub').children;
    a.textContent = `Apps (${L.apps.length})`; b.textContent = `Keywords/websites (${L.sites.length})`;
    a.classList.toggle('on', subTab==='apps'); b.classList.toggle('on', subTab==='sites');
    [...$('segMain').children].forEach(x => x.classList.toggle('on', x.dataset.v === mainTab));
    const ul = $('items'); ul.innerHTML = '';
    currentItems().forEach((name, idx) => {
      const li = document.createElement('li');
      const s = document.createElement('span'); s.className='nm'; s.textContent = name;
      const ed = document.createElement('button'); ed.className='edit'; ed.setAttribute('aria-label','Edit '+name); ed.innerHTML = ic('pencil','fill');
      ed.onclick = () => editItem(idx);
      const rm = document.createElement('button'); rm.className='rm'; rm.setAttribute('aria-label','Remove '+name); rm.innerHTML = ic('trash');
      rm.onclick = () => removeItem(idx);
      li.append(s, ed, rm); ul.append(li);
    });
    $('empty').hidden = location.hash.slice(1) !== 'blocklist' || currentItems().length > 0;
  }
  function norm(v){
    v = v.trim();
    if(subTab === 'apps') return v.length ? v : null;
    const d = v.toLowerCase().replace(/^https?:\/\//,'').replace(/^www\./,'').split(/[/?#]/)[0];
    if(/^[a-z0-9-]+(\.[a-z0-9-]+)+$/.test(d)) return d;
    return /^[^\s]+$/.test(v) && v.length ? v.toLowerCase() : null; // single keyword
  }
  async function addItem(){
    const list = mainTab === 'block' ? 'Blocklist' : 'Whitelist';
    const v = await ask({title:'Add to '+list, input: subTab==='apps' ? 'Enter app name...' : 'Enter keyword or website...', ok:'Add'});
    if(v === null || v === true) return;
    const n = norm(v);
    if(!n){ toast('Enter a valid '+(subTab==='apps'?'app name':'keyword or website')); return; }
    if(currentItems().some(x => x.toLowerCase() === n.toLowerCase())){ toast('Already in the list'); return; }
    if(isApiAuthed()){
      try{
        const res = await MFAuth.request('/blocklist', 'POST', { listType: mainTab, itemType: subTab, value: n });
        if(res && res.lists) state.lists = res.lists;
        else currentItems().unshift(n);
        save(true); renderList(); toast('Added');
      }catch(err){ toast(err.message); }
      return;
    }
    currentItems().unshift(n); save(true); renderList();
  }
  async function editItem(idx){
    const oldVal = currentItems()[idx];
    if(oldVal === undefined) return;
    const list = mainTab === 'block' ? 'Blocklist' : 'Whitelist';
    const v = await ask({title:'Edit rule in '+list, input: subTab==='apps' ? 'Enter app name...' : 'Enter keyword or website...', value: oldVal, ok:'Save'});
    if(typeof v !== 'string') return;
    const n = norm(v);
    if(!n){ toast('Enter a valid '+(subTab==='apps'?'app name':'keyword or website')); return; }
    if(n.toLowerCase() === oldVal.toLowerCase() && n === oldVal) return;
    if(currentItems().some((x, i) => i !== idx && x.toLowerCase() === n.toLowerCase())){ toast('Already in the list'); return; }
    if(isApiAuthed()){
      try{
        const res = await MFAuth.request('/blocklist', 'PUT', { listType: mainTab, itemType: subTab, oldValue: oldVal, newValue: n });
        if(res && res.lists) state.lists = res.lists;
        else currentItems()[idx] = n;
        save(true); renderList(); toast('Updated');
      }catch(err){ toast(err.message); }
      return;
    }
    currentItems()[idx] = n;
    save(true); renderList(); toast('Updated');
  }
  async function removeItem(idx){
    const val = currentItems()[idx];
    if(val === undefined) return;
    // The backend is authoritative: while Accountability OR Uninstall Protection is ON it
    // refuses direct deletion and requires the active Accountability authorization mechanism.
    if(isApiAuthed()){
      const q = `?listType=${encodeURIComponent(mainTab)}&itemType=${encodeURIComponent(subTab)}&value=${encodeURIComponent(val)}`;
      try{
        const res = await MFAuth.request('/blocklist' + q, 'DELETE');
        if(res && res.lists) state.lists = res.lists;
        else currentItems().splice(idx, 1);
        save(true); renderList();
      }catch(err){
        if(err.status === 403){
          // The backend decides the active mode: Friend -> partner email approval;
          // TimeDelay -> 24-hour waiting period; Myself -> persisted confirmation phrase (+ wait if locked).
          try{
            const st = await MFAuth.request('/accountability/blocklist/approval?listType='
              + encodeURIComponent(mainTab) + '&itemType=' + encodeURIComponent(subTab)
              + '&value=' + encodeURIComponent(val), 'GET');
            if(st.mode === 'myself'){
              await myselfDeleteFlow(st.featureKey, val, idx);
            }else if(st.mode === 'timedelay'){
              const ok = await gateDelay('Remove "' + val + '" from Blocklist', st.featureKey);
              if(ok){
                const res2 = await MFAuth.request('/blocklist' + q, 'DELETE');
                if(res2 && res2.lists) state.lists = res2.lists;
                else currentItems().splice(idx, 1);
                save(true); renderList(); toast('Removed');
              }
            }else{
              await ask({title:'Partner approval required', ok:'OK', cancel:false,
                body:(err.message || 'Your Accountability Partner must approve this removal.')
                   + '\n\nAn approval email has been sent to your partner. The entry stays in place '
                   + 'until they approve it, and is untouched if they reject the request or it expires.'});
            }
          }catch(e2){ toast(e2.message || err.message); }
        }else{
          toast(err.message);
        }
      }
      return;
    }
    if((state.partnerMode || protectionIsActive())
        && !(await gate('Remove "' + val + '" from Blocklist', 'blocklist:' + mainTab + ':' + subTab + ':' + val.toLowerCase()))){
      return;
    }
    currentItems().splice(idx, 1); save(true); renderList();
  }

  /* Prominent, spacious Myself mode confirmation dialog requiring:
     1) reading a 5-line warning about taking personal responsibility,
     2) explicitly checking the acknowledgement box,
     3) typing the exact random verification text. */
  function confirmMyselfModeModal({ title='Confirm Myself Accountability Mode', phrase, waitMillis=0, subtitle='' }){
    return new Promise(resolve => {
      const mDlg = $('myselfDlg');
      const form = $('myselfDlgForm');
      const ack = $('myselfAck');
      const inp = $('myselfInput');
      const okBtn = $('myselfOk');
      const cancelBtn = $('myselfCancel');
      const errEl = $('myselfErr');
      const subEl = $('myselfDlgSub');
      const phraseEl = $('myselfPhrase');

      $('myselfDlgTitle').textContent = title;
      const notes = [];
      if(subtitle) notes.push(subtitle);
      if(waitMillis > 0) notes.push('Server waiting period active: ' + fmtProtectionRemaining(waitMillis) + ' remaining.');
      subEl.textContent = notes.join(' · ');
      subEl.hidden = !subEl.textContent;

      phraseEl.textContent = phrase;
      ack.checked = false;
      inp.value = '';
      errEl.textContent = ''; errEl.hidden = true;

      const normText = s => String(s || '').replace(/\r\n/g, '\n').replace(/\r/g, '\n').trim();
      const updateReady = () => {
        okBtn.disabled = !(ack.checked && normText(inp.value) === phrase);
      };
      updateReady();

      let finished = false;
      const finish = val => {
        if(finished) return;
        finished = true;
        ack.onchange = null;
        inp.oninput = null;
        inp.onpaste = null;
        inp.ondrop = null;
        phraseEl.oncopy = null;
        phraseEl.oncut = null;
        cancelBtn.onclick = null;
        form.onsubmit = null;
        mDlg.removeEventListener('cancel', onCancel);
        if(mDlg.open) mDlg.close();
        resolve(val);
      };
      const onCancel = e => { e.preventDefault(); finish(null); };

      ack.onchange = () => {
        errEl.hidden = true;
        updateReady();
      };
      inp.oninput = () => {
        errEl.hidden = true;
        updateReady();
      };
      cancelBtn.onclick = () => finish(null);
      mDlg.addEventListener('cancel', onCancel);
      form.onsubmit = e => {
        e.preventDefault();
        if(!ack.checked){
          errEl.textContent = 'Please check the acknowledgement box to confirm you understand.';
          errEl.hidden = false;
          return;
        }
        const typed = normText(inp.value);
        if(typed !== phrase){
          errEl.textContent = 'The verification text did not match exactly. Check every character and try again.';
          errEl.hidden = false;
          inp.focus();
          return;
        }
        finish(typed);
      };

      mDlg.showModal();
    });
  }

  /* Switching to Myself mode confirmation: phrase + server-side waiting period live in
     ProtectedActionState, so refresh/restart cannot reset them. Returns true only
     when the backend will accept the mode change on the next save. */
  async function myselfModeSwitchFlow(subtitle = ''){
    const key = 'partner:mode:myself';
    if(!isApiAuthed()){
      const phrase = rnd(18);
      const typed = await confirmMyselfModeModal({ phrase, waitMillis: 0, subtitle });
      return typed === phrase;
    }
    for(let attempt = 0; attempt < 3; attempt++){
      let cur;
      try{ cur = await MFAuth.request('/accountability/myself/status?actionKey=' + encodeURIComponent(key), 'GET'); }
      catch(e){ toast(e.message); return false; }
      if(cur.ready) return true;
      let start;
      try{ start = await MFAuth.request('/accountability/myself/start', 'POST', { actionKey: key }); }
      catch(e){ toast(e.message); return false; }
      const phrase = String(start.phrase || '');
      const wait = Math.max(0, Number(start.remainingMillis) || 0);
      const typed = await confirmMyselfModeModal({ phrase, waitMillis: wait, subtitle });
      if(typeof typed !== 'string') return false;
      let out;
      try{ out = await MFAuth.request('/accountability/myself/confirm', 'POST', { actionKey: key, phrase: typed }); }
      catch(e){
        if(/expired/i.test(e.message || '')) continue; // fresh phrase, same waiting period
        toast(e.message); return false;
      }
      if(out.ready) return true;
      await ask({title:'Confirmation accepted — waiting period active', ok:'OK', cancel:false,
        body:'Your confirmation was accepted. Switching to Myself mode stays locked until the waiting period ends ('
          + fmtProtectionRemaining(Number(out.remainingMillis) || 0)
          + '). Try switching to Myself again afterwards.'});
      return false;
    }
    toast('Could not complete the confirmation. Try again.');
    return false;
  }

  /* Myself-mode blocklist deletion: the phrase and waiting period live on the
     server (ProtectedActionState), so refresh/restart cannot reset them. */
  async function myselfDeleteFlow(featureKey, val, idx){
    const q = `?listType=${encodeURIComponent(mainTab)}&itemType=${encodeURIComponent(subTab)}&value=${encodeURIComponent(val)}`;
    const retryDelete = async () => {
      try{
        const res = await MFAuth.request('/blocklist' + q, 'DELETE');
        if(res && res.lists) state.lists = res.lists; else currentItems().splice(idx, 1);
        save(true); renderList(); toast('Removed'); return true;
      }catch(e){ toast(e.message); return false; }
    };
    for(let attempt = 0; attempt < 3; attempt++){
      let cur;
      try{ cur = await MFAuth.request('/accountability/myself/status?actionKey=' + encodeURIComponent(featureKey), 'GET'); }
      catch(e){ toast(e.message); return; }
      if(cur.ready){ await retryDelete(); return; }
      let start;
      try{ start = await MFAuth.request('/accountability/myself/start', 'POST', { actionKey: featureKey }); }
      catch(e){ toast(e.message); return; }
      const phrase = String(start.phrase || '');
      const wait = Math.max(0, Number(start.remainingMillis) || 0);
      const typed = await ask({title:'Confirm deletion', ok:'Confirm', cancelText:'Cancel',
        body:'Removing “' + val + '” from the Blocklist requires your Myself confirmation'
          + (wait > 0 ? ' and the server-side waiting period (' + fmtProtectionRemaining(wait) + ').' : '.')
          + '\n\nType this exact phrase:\n\n' + phrase,
        input:phrase});
      if(typeof typed !== 'string') return;
      let out;
      try{ out = await MFAuth.request('/accountability/myself/confirm', 'POST', { actionKey: featureKey, phrase: typed }); }
      catch(e){
        if(/expired/i.test(e.message || '')) continue; // fresh phrase, same waiting period
        toast(e.message); return;
      }
      if(out.ready){ await retryDelete(); return; }
      await ask({title:'Confirmation accepted', ok:'OK', cancel:false,
        body:'Your confirmation was accepted. “' + val + '” stays in the Blocklist until the waiting period ends ('
          + fmtProtectionRemaining(Number(out.remainingMillis) || 0) + ').'});
      return;
    }
    toast('Could not complete the confirmation. Try again.');
  }

  /* ---------- Account ---------- */
  function setMsg(id, text){ const el = $(id); el.textContent = text || ''; el.hidden = !text; }
  function stopOtpTimer(){ if(otpTimer){ clearInterval(otpTimer); otpTimer = null; } }
  function applyOtpPolicy(p){
    if(!p || typeof p !== 'object') return;
    const secs = Number(p.resendCooldownSeconds);
    if(Number.isFinite(secs) && secs >= 0) otpPolicy.resendCooldownSeconds = secs;
    const mins = Number(p.expiryMinutes);
    if(Number.isFinite(mins) && mins > 0) otpPolicy.expiryMinutes = mins;
  }
  function updateOtpCooldown(){
    const rem = Math.max(0, Math.ceil((otpCooldownUntil - Date.now()) / 1000));
    $('otpResend').disabled = rem > 0;
    $('otpCooldown').textContent = rem > 0
      ? 'Resend available in ' + rem + 's'
      : 'Code expires in ' + otpPolicy.expiryMinutes + ' minutes.';
    if(rem > 0){ if(!otpTimer) otpTimer = setInterval(updateOtpCooldown, 1000); }
    else stopOtpTimer();
  }
  async function loadOtpPolicy(){
    try{ applyOtpPolicy(await MFAuth.otpPolicy()); }
    catch(_e){}
    updateOtpCooldown();
  }
  function closeAuthPanels(){
    stopOtpTimer();
    $('otpPanel').hidden = true;
    $('resetPanel').hidden = true;
  }
  function renderAccount(){
    const u = MFAuth.current();
    const api = MFAuth.mode() === 'api';
    closeAuthPanels();
    $('acctOut').hidden = !!u; $('acctIn').hidden = !u;
    if(u){
      $('acctEmail').textContent = u.email;
      $('acctAvatar').textContent = (u.email[0] || 'M').toUpperCase();
      const since = u.created ? ' · Member since ' + new Date(u.created).toLocaleDateString(undefined,{year:'numeric',month:'short',day:'numeric'}) : '';
      const verified = api ? (u.emailVerified ? ' · Verified' : ' · Email unverified') : '';
      $('acctMeta').textContent = (api ? 'Signed in' : 'Local account on this device') + verified + since;
      $('btnVerifyEmail').hidden = !api || !!u.emailVerified;
      const protOn = protectionIsActive();
      const noticeParts = [];
      if(api && !u.emailVerified){
        noticeParts.push('Your email is not verified. Use Verify email below to receive and enter the 6-digit code.');
      }
      if(protOn){
        noticeParts.push('Uninstall Protection is enabled. Direct logout is restricted until Uninstall Protection is disabled through the authorised process.');
      }
      setMsg('acctNotice', noticeParts.join(' '));
    } else {
      setMsg('acctNotice');
      $('btnVerifyEmail').hidden = true;
    }
    const isLogin = authMode === 'login';
    $('authTitle').textContent = isLogin ? 'Login' : 'Create Account';
    $('authSubmit').textContent = isLogin ? 'Login' : 'Create Account';
    $('authPass').autocomplete = isLogin ? 'current-password' : 'new-password';
    $('authPass').placeholder = isLogin ? 'Enter your password' : 'At least 8 characters';
    $('authSwitchText').textContent = isLogin ? "Don't have an account?" : 'Already have an account?';
    $('authSwitchBtn').textContent = isLogin ? 'Create account' : 'Login';
    $('forgotRow').hidden = !isLogin;
    $('authNote').textContent = api
      ? 'Your account and blocking preferences are synced securely with the MindFort server.'
      : 'Local mode: accounts are stored securely in this browser. Connect a backend API in config.js for cross-device sync and email verification.';
  }
  async function showOtpPanel(origin, message, data){
    otpOrigin = origin;
    closeAuthPanels();
    $('acctOut').hidden = true; $('acctIn').hidden = true;
    $('otpPanel').hidden = false;
    const email = (data && data.email) || (MFAuth.current() ? MFAuth.current().email : $('authEmail').value.trim());
    // Never tell the user to read a code that was not actually delivered.
    const notSent = !!data && (data.otpSent === false || data.sent === false);
    $('otpTitle').textContent = 'Verify email';
    $('otpNotice').textContent = notSent
      ? (email ? 'No verification code was sent to ' + email + ' yet. Use Resend OTP below.' : 'No verification code was sent yet. Use Resend OTP below.')
      : (email ? 'Enter the 6-digit code sent to ' + email + '.' : 'Enter the 6-digit code from your email.');
    $('otpBack').textContent = origin === 'signup' ? 'Back to sign up' : 'Back to account';
    setMsg('otpErr'); setMsg('otpOk', message || '');
    $('otpCode').value = '';
    applyOtpPolicy(data && data.otpPolicy);
    const until = Number(data && data.cooldownUntil);
    otpCooldownUntil = until > Date.now()
      ? until
      : Date.now() + otpPolicy.resendCooldownSeconds * 1000;
    updateOtpCooldown();
    if(!data || !data.otpPolicy) await loadOtpPolicy();
    $('otpCode').focus();
  }
  function otpErrorMessage(err){
    const m = (err && err.message) || 'Verification failed.';
    if(err && err.status === 429) return m;
    if(/expired/i.test(m)) return 'That verification code has expired. Request a new one.';
    return m;
  }
  function otpSendFailure(res, fallback){
    const message=(res&&res.message)||fallback;
    const safeClass=res&&/^[A-Za-z0-9_.$]{1,120}$/.test(res.emailFailureClass||'')?res.emailFailureClass:'';
    return safeClass ? message+' (SMTP error type: '+safeClass+')' : message;
  }
  async function resendOtp(){
    setMsg('otpErr'); setMsg('otpOk');
    const btn = $('otpResend'); btn.disabled = true;
    try{
      const res = await MFAuth.sendOtp();
      applyOtpPolicy(res && res.otpPolicy);
      const until = Number(res && res.cooldownUntil);
      otpCooldownUntil = until > Date.now() ? until : Date.now() + otpPolicy.resendCooldownSeconds * 1000;
      if(res && res.sent === false) setMsg('otpErr', otpSendFailure(res,'Verification email could not be sent.'));
      else setMsg('otpOk', res && res.message ? res.message : 'A new verification code was sent.');
    }catch(err){
      setMsg('otpErr', err.message);
      await loadOtpPolicy();
    }
    btn.disabled = false;
    updateOtpCooldown();
  }
  async function submitOtp(e){
    e.preventDefault(); setMsg('otpErr'); setMsg('otpOk');
    const code = $('otpCode').value.trim();
    if(!/^\d{6}$/.test(code)){ setMsg('otpErr', 'Enter the 6-digit verification code.'); return; }
    const btn = $('otpSubmit'); const origin = otpOrigin; btn.disabled = true;
    try{
      await MFAuth.verifyOtp(code);
      closeAuthPanels();
      renderAccount();
      toast('Email verified');
      if(origin === 'signup' && pendingAuth){
        const next = pendingAuth;
        pendingAuth = null;
        if(next.view) location.hash = '#' + next.view;
        if(typeof next.action === 'function') setTimeout(() => next.action(), 0);
      }
    }catch(err){ setMsg('otpErr', otpErrorMessage(err)); }
    btn.disabled = false;
  }
  async function verifyEmailFlow(){
    const email = MFAuth.current() ? MFAuth.current().email : '';
    try{
      const res = await MFAuth.sendOtp();
      await showOtpPanel('account', res.sent === false ? '' : (res.message || 'Verification code sent.'),
        Object.assign({email}, res || {}));
      if(res.sent === false) setMsg('otpErr', otpSendFailure(res,'Verification email could not be sent.'));
    }catch(err){
      await showOtpPanel('account', '', {email});
      setMsg('otpErr', err.message);
    }
  }
  function showResetPanel(){
    closeAuthPanels();
    $('acctOut').hidden = true; $('acctIn').hidden = true;
    $('resetPanel').hidden = false;
    resetStage = 'request'; resetEmailForReset = '';
    $('resetTitle').textContent = 'Forgot password';
    $('resetRequestForm').hidden = false; $('resetForm').hidden = true;
    $('resetEmail').value = ''; $('resetToken').value = '';
    $('resetNewPass').value = ''; $('resetConfirm').value = '';
    setMsg('resetErr'); setMsg('resetOk'); setMsg('resetErr2'); setMsg('resetOk2');
    $('resetEmail').focus();
  }
  async function submitResetRequest(e){
    e.preventDefault(); setMsg('resetErr'); setMsg('resetOk');
    const email = $('resetEmail').value.trim();
    if(!email){ setMsg('resetErr', 'Enter your email address.'); return; }
    const btn = $('resetRequestSubmit'); btn.disabled = true;
    try{
      const res = await MFAuth.forgotPassword(email);
      if(res && res.deliveryConfigured === false){
        setMsg('resetErr', res.message || 'Email delivery is not configured.');
        return;
      }
      resetEmailForReset = email;
      resetStage = 'reset';
      $('resetRequestForm').hidden = true; $('resetForm').hidden = false;
      $('resetTitle').textContent = 'Choose a new password';
      setMsg('resetOk', res && res.message ? res.message : 'Check your email for reset instructions.');
      $('resetToken').focus();
    }catch(err){ setMsg('resetErr', err.message); }
    btn.disabled = false;
  }
  async function submitReset(e){
    e.preventDefault(); setMsg('resetErr2'); setMsg('resetOk2');
    const token = $('resetToken').value.trim();
    const pass = $('resetNewPass').value;
    const confirm = $('resetConfirm').value;
    if(!token){ setMsg('resetErr2', 'Enter the reset token from your email.'); return; }
    if(String(pass).length < 8){ setMsg('resetErr2', 'Password must be at least 8 characters.'); return; }
    if(pass !== confirm){ setMsg('resetErr2', 'Passwords do not match.'); return; }
    const btn = $('resetSubmit'); btn.disabled = true;
    try{
      const res = await MFAuth.resetPassword(resetEmailForReset, token, pass, confirm);
      await MFAuth.clearSession();
      authMode = 'login';
      closeAuthPanels();
      setMsg('authErr'); setMsg('authOk', res && res.message ? res.message : 'Password updated. Log in with your new password.');
      renderAccount();
      toast('Password updated');
    }catch(err){ setMsg('resetErr2', err.message); }
    btn.disabled = false;
  }
  async function submitAuth(e){
    e.preventDefault(); setMsg('authErr'); setMsg('authOk');
    const email = $('authEmail').value, pass = $('authPass').value, signup = authMode === 'signup';
    const btn = $('authSubmit'); btn.disabled = true;
    try{
      const localSchedules = signup ? (state.schedules || []).filter(s => String(s.id || '').startsWith('local_')) : [];
      const r = signup ? await MFAuth.signup(email, pass) : await MFAuth.login(email, pass);
      const needsOtp = signup && !!r.verificationRequired;
      if(!needsOtp) $('authForm').reset();
      if(signup){
        if(!state.ruleVersion){
          await MFAuth.request('/user/data', 'PUT', {
            toggles: state.toggles,
            lists: state.lists,
            screen: state.screen
          }).catch(()=>{});
        }
        for(const s of localSchedules){
          try{
            await MFAuth.request('/schedules', 'POST', {
              name: s.name, startTime: s.startTime, endTime: s.endTime,
              daysOfWeek: s.daysOfWeek, categories: s.categories, enabled: s.enabled
            });
          }catch(_e){}
        }
      }
      await syncFromServer();
      if(needsOtp){
        await showOtpPanel('signup', r.otpSent === false ? '' : 'Account created. Enter the code from your email to verify it.', r);
        if(r.otpSent === false) setMsg('otpErr', r.message || 'The verification email could not be sent. Use Resend OTP to try again.');
        btn.disabled = false;
        return;
      }
      renderAccount();
      toast(signup ? 'Account created' : 'Logged in');
      if(!signup && r.verificationRequired){
        // unverified account: send OTP automatically, then show the verify panel
        try{
          const sr = await MFAuth.sendOtp();
          await showOtpPanel('login', sr.sent === false ? '' : 'Enter the verification code sent to your email.', sr);
          if(sr.sent === false) setMsg('otpErr', sr.message || 'Verification email could not be sent. Use Resend OTP to try again.');
          btn.disabled = false;
          return;
        }catch(e2){
          await showOtpPanel('login', '', { email: (MFAuth.current() && MFAuth.current().email) || email });
          setMsg('otpErr', e2.message || 'Could not send verification email.');
          btn.disabled = false;
          return;
        }
      }
      if(pendingAuth){
        const next = pendingAuth;
        pendingAuth = null;
        if(next.view) location.hash = '#' + next.view;
        if(typeof next.action === 'function') setTimeout(() => next.action(), 0);
      }
    }catch(err){ setMsg('authErr', err.message); }
    btn.disabled = false;
  }

  /* ---------- Email invitation link flow (#invite/<token>) ---------- */
  async function handleInviteLink(user){
    const m = location.hash.match(/^#invite\/(\S+)/);
    if(!m) return;
    const token = m[1];
    let info;
    try{ info = await MFAuth.request('/accountability/invite/info?token='+encodeURIComponent(token), 'GET'); }
    catch(e){ toast(e.message || 'Invalid or expired invitation link.'); return; }
    if(info.status !== 'pending' || info.expired){ toast('This invitation is no longer valid.'); return; }
    const proceed = async () => {
      const ok = await ask({title:'Accountability invitation', cancel:false, ok:'Review',
        body: info.inviterEmail + ' invited ' + info.inviteeEmail + ' to be an accountability partner in MindFort.\n\nAccept or decline inside MindFort — opening this link alone does not approve anything.'});
      if(ok === null) return;
      const authed = !!MFAuth.current();
      const accept = await ask({title:'Respond to invitation', ok:'Accept', cancelText:'Decline',
        body:'Accept the accountability partner invitation from ' + info.inviterEmail + '?'});
      try{
        let res;
        if(authed){
          res = await MFAuth.request('/accountability/invite/respond','POST',{token, accept: accept !== null});
        }else{
          res = await MFAuth.request('/accountability/invite/respond-public','POST',{token, accept: accept !== null});
        }
        toast(accept !== null ? 'Invitation accepted — you are now connected.' : 'Invitation declined.');
        if(authed){ await syncFromServer(); await loadFriends(); }
      }catch(e){ toast(e.message); }
    };
    proceed(); // anonymous accept/reject via secure token — no account needed
  }

  let logoutPollTimer = null;
  function completeLogout(){
    if(logoutPollTimer){ clearInterval(logoutPollTimer); logoutPollTimer = null; }
    if(partnerPollTimer){ clearInterval(partnerPollTimer); partnerPollTimer = null; }
    pendingAuth = null;
    draftPartnerMode = null;
    friendsData = null;
    authMode = 'signup';
    state = clone(DEFAULTS);
    try{ localStorage.removeItem(KEY); }catch(e){}
    restoreFocusTimer();
    setMsg('authErr'); setMsg('authOk');
    renderBlocking(); renderList(); renderFocus(); renderAccount();
    toast('Logged out');
  }

  /* Protected logout (API mode). Returns true only when the server session is
     actually gone — never clears local credentials while protection is active. */
  async function protectedLogout(){
    let st;
    try{ st = await MFAuth.request('/auth/logout/status', 'GET'); }
    catch(e){ toast(e.message || 'Could not check the logout status.'); return false; }
    if(st.loggedOut) return true;
    if(!st.protectionActive){
      try{ await MFAuth.logout(); return true; }
      catch(e){ toast(e.message || 'Logout failed.'); return false; }
    }
    const modeLabel = st.mode === 'friend'
      ? 'your Accountability Partner\u2019s approval'
      : 'your Myself confirmation and waiting period';
    const choice = await ask({
      title:'Logout blocked — Uninstall Protection is ON',
      ok:'Go to Blocking settings',
      cancelText:'Close',
      body:'You cannot log out directly while Uninstall Protection is enabled.\n\n'
        + 'To log out, you must first disable Uninstall Protection through the authorised process '
        + '(' + modeLabel + ') under Blocking \u2192 Advanced Blocking.'
        + (st.status === 'pending'
          ? '\n\nAn authorised logout request is currently pending.'
          : '')
    });
    if(choice){
      location.hash = '#blocking';
    }
    return false;
  }

  function init(){
    $('dlgBody').style.whiteSpace = 'pre-line';
    $('year').textContent = new Date().getFullYear();
    $('fabFocus').onclick = focusClick;
    $('fabAdd').onclick = addItem;
    $('segMain').onclick = e => { const b = e.target.closest('button'); if(b){ mainTab = b.dataset.v; renderList(); } };
    $('segSub').onclick = e => { const b = e.target.closest('button'); if(b){ subTab = b === $('segSub').children[0] ? 'apps' : 'sites'; renderList(); } };
    $('authSwitchBtn').onclick = () => {
      authMode = authMode === 'signup' ? 'login' : 'signup';
      setMsg('authErr'); setMsg('authOk');
      renderAccount();
    };
    document.querySelectorAll('[data-view="account"]').forEach(link => {
      link.addEventListener('click', () => {
        if(!MFAuth.current()){
          pendingAuth = null;
          authMode = 'signup';
          setMsg('authErr'); setMsg('authOk');
          renderAccount();
        }
      });
    });
    $('authForm').onsubmit = submitAuth;
    $('btnForgot').onclick = () => { authMode = 'login'; showResetPanel(); };
    $('btnVerifyEmail').onclick = () => verifyEmailFlow();
    $('otpForm').onsubmit = submitOtp;
    $('otpResend').onclick = resendOtp;
    $('otpBack').onclick = () => renderAccount();
    $('btnPartner').onclick = async () => {
      if(!(await gate('Accountability settings','partner'))) return;
      const previous={mode:state.partnerMode,email:state.partnerEmail,pending:clone(state.pending),draft:draftPartnerMode};
      draftPartnerMode=null; state.partnerMode=''; state.partnerEmail=''; state.pending={friend:null,delay:{}};
      if(isApiAuthed() && !(await saveToServer())){
        draftPartnerMode=previous.draft; state.partnerMode=previous.mode; state.partnerEmail=previous.email; state.pending=previous.pending; renderBlocking(); return;
      }
      save(true); renderBlocking(); toast('Accountability turned off');
    };
    $('resetRequestForm').onsubmit = submitResetRequest;
    $('resetForm').onsubmit = submitReset;
    $('resetBack').onclick = () => { authMode = 'login'; renderAccount(); };
    const pairDlg = $('pairDlg');
    let pairTimerId = null, pairExpiresAt = 0, currentPairCode = '';
    const stopPairTimer = () => { if(pairTimerId){ clearInterval(pairTimerId); pairTimerId = null; } };
    const updatePairCountdown = () => {
      const rem = Math.max(0, Math.ceil((pairExpiresAt - Date.now()) / 1000));
      const m = Math.floor(rem / 60), s = String(rem % 60).padStart(2, '0');
      $('pairTimer').textContent = rem > 0 ? `${m}:${s}` : 'Expired';
      if(rem <= 0){
        stopPairTimer();
        $('pairCopyBtn').disabled = true;
        setMsg('pairErr', 'This pairing code has expired. Click "New Code" to generate a fresh one.');
      }
    };
    const generatePairCode = async () => {
      stopPairTimer();
      setMsg('pairCopyMsg'); setMsg('pairErr');
      $('pairCode').textContent = '…';
      $('pairCopyBtn').disabled = true;
      $('pairRegenBtn').disabled = true;
      currentPairCode = '';
      try{
        const r = await MFAuth.request('/device/pair','POST',{});
        currentPairCode = String(r.code || '').trim();
        const ttlSec = Number(r.expiresInSeconds) > 0 ? Number(r.expiresInSeconds) : 300;
        pairExpiresAt = Date.now() + ttlSec * 1000;
        $('pairCode').textContent = currentPairCode || '--------';
        $('pairCopyBtn').disabled = !currentPairCode;
        updatePairCountdown();
        pairTimerId = setInterval(updatePairCountdown, 1000);
      }catch(e){
        $('pairCode').textContent = '--------';
        setMsg('pairErr', e.message || 'Could not generate a pairing code. Please try again.');
      }finally{
        $('pairRegenBtn').disabled = false;
      }
    };
    const copyPairCode = async () => {
      if(!currentPairCode) return;
      setMsg('pairErr');
      let copied = false;
      try{
        if(navigator.clipboard && navigator.clipboard.writeText){
          await navigator.clipboard.writeText(currentPairCode);
          copied = true;
        }
      }catch(_){ copied = false; }
      if(!copied){
        try{
          const ta = document.createElement('textarea');
          ta.value = currentPairCode;
          ta.style.position = 'fixed'; ta.style.opacity = '0';
          pairDlg.appendChild(ta); ta.select();
          copied = document.execCommand('copy');
          ta.remove();
        }catch(_){ copied = false; }
      }
      if(copied){
        setMsg('pairCopyMsg', 'Code copied! Now paste it into your browser extension.');
        $('pairCopyBtn').textContent = 'Copied';
        setTimeout(() => { if($('pairCopyBtn')) $('pairCopyBtn').textContent = 'Copy Code'; }, 1800);
      }else{
        setMsg('pairErr', 'Could not copy automatically. Select the code and press Ctrl+C.');
      }
    };
    $('pairCopyBtn').onclick = copyPairCode;
    $('pairRegenBtn').onclick = generatePairCode;
    $('pairCloseBtn').onclick = () => { stopPairTimer(); if(pairDlg.open) pairDlg.close(); };
    pairDlg.addEventListener('close', stopPairTimer);
    pairDlg.addEventListener('click', e => { if(e.target === pairDlg){ stopPairTimer(); pairDlg.close(); } });
    $('btnPairExt').onclick = async () => {
      if(!isApiAuthed()){
        toast('Log in to connect your browser extension.');
        return;
      }
      if(!pairDlg.open) pairDlg.showModal();
      await generatePairCode();
    };
    $('btnLogout').onclick = async () => {
      if(isApiAuthed()){
        // While Uninstall Protection is ON, direct logout is refused on both backend and UI.
        // Do not clear local state or timers until the server actually ends the session.
        if(!(await protectedLogout())){
          renderBlocking(); renderAccount();
          return;
        }
        completeLogout();
        return;
      }
      if(protectionIsActive() || state.toggles.uninstall){
        await ask({
          title:'Logout blocked — Uninstall Protection is ON',
          ok:'OK',
          cancel:false,
          body:'You cannot log out directly while Uninstall Protection is enabled. '
            + 'Disable Uninstall Protection first through the authorised process.'
        });
        return;
      }
      await MFAuth.logout();
      completeLogout();
    };
    $('btnDeleteAcct').onclick = async () => {
      if(!(await ask({title:'Delete account', body:'This permanently deletes your account. This cannot be undone.', ok:'Delete'}))) return;
      try{
        pendingAuth = null;
        draftPartnerMode = null;
        friendsData = null;
        if(partnerPollTimer){ clearInterval(partnerPollTimer); partnerPollTimer = null; }
        authMode = 'signup';
        await MFAuth.remove();
        state = clone(DEFAULTS);
        try{ localStorage.removeItem(KEY); }catch(e){}
        restoreFocusTimer();
        setMsg('authErr'); setMsg('authOk');
        renderBlocking(); renderList(); renderFocus(); renderAccount();
        toast('Account deleted');
      }catch(e){ toast(e.message); }
    };
    window.MFApp = { openLogin, requireAuth };
    window.addEventListener('hashchange', route);
    restoreFocusTimer();
    renderBlocking(); renderList(); renderFocus(); renderAccount(); route();
    MFAuth.init().then(async u => {
      renderAccount();
      if(u) await syncFromServer();
      handleInviteLink(u);
    });
    setInterval(async () => {
      if(dlg.open) return;
      if(Object.keys(state.pending.delay).length && !$('view-blocking').hidden) renderBlocking();
      if(!state.uninstallProtection?.expiresAt) return;
      if(protectionIsActive()) { if(!$('view-blocking').hidden) renderBlocking(); return; }
      if(state.toggles.uninstall && isApiAuthed()){
        try{
          await MFAuth.request('/protection/status','GET');
          state=applyState(await MFAuth.request('/user/data','GET'));
          save(true); renderBlocking();
        }catch(_){ /* backend remains the protection authority */ }
      }
    }, 60000);
  }
  init();
})();
