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
      {k:'uninstall', t:'Uninstall protection', info:'Makes it harder to remove MindFort while blocking is active.'},
      {k:'browsers', t:'Block unsupported browsers', info:'Blocks browsers that MindFort cannot filter.'},
      {k:'newapps', t:'Block newly installed apps', info:'Automatically blocks apps as soon as they are installed.'}]},
    {title:'Customize Blocked screen', icon:'phone', rows:[
      {k:'msg', t:'Blocked screen message', edit:true, info:'The message shown when something is blocked.'},
      {k:'count', t:'Blocked screen countdown', edit:true, info:'How many seconds the blocked screen stays before closing.'},
      {k:'redir', t:'Redirect after closing (any URL)', edit:true, info:'Open this address after the blocked screen closes. Leave empty for none.'}]}
  ];
  const MODES = {
    friend:    {t:'Friend',    d:'Needs email approval from a trusted person to turn features off.'},
    myself:    {t:'Myself',    d:'Type random text within a time limit to turn features off.'},
    timedelay: {t:'TimeDelay', d:'Wait 24 hours before a feature can be turned off.'}
  };
  const DEFAULTS = {
    toggles:{}, lists:{block:{apps:[],sites:[]}, white:{apps:[],sites:[]}},
    partnerMode:'', partnerEmail:'', pending:{friend:null, delay:{}},
    screen:{msg:'This page is blocked.', count:3, redirect:''},
    schedules:[], focusEnd:0
  };
  const clone = o => JSON.parse(JSON.stringify(o));
  let state = load(), mainTab = 'block', subTab = 'apps', focus = null, authMode = 'signup', pendingAuth = null, syncTimer = null;
  let otpPolicy = {resendCooldownSeconds:60, expiryMinutes:15};
  let otpCooldownUntil = 0, otpTimer = null, otpOrigin = null;
  let resetStage = 'request', resetEmailForReset = '';

  function applyState(raw){
    const d = Object.assign(clone(DEFAULTS), raw || {});
    d.toggles = Object.assign({}, d.toggles || {});
    d.lists = {
      block: { apps: Array.isArray(d.lists?.block?.apps) ? d.lists.block.apps : [], sites: Array.isArray(d.lists?.block?.sites) ? d.lists.block.sites : [] },
      white: { apps: Array.isArray(d.lists?.white?.apps) ? d.lists.white.apps : [], sites: Array.isArray(d.lists?.white?.sites) ? d.lists.white.sites : [] }
    };
    d.pending = Object.assign({friend:null, delay:{}}, d.pending);
    d.pending.delay = d.pending.delay || {};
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
  function closeDlg(val){ if(!dlgDone) return; const d = dlgDone; dlgDone = null; if(dlg.open) dlg.close(); d.res(val); }
  $('dlgCancel').onclick = () => closeDlg(null);
  dlg.addEventListener('cancel', e => { e.preventDefault(); closeDlg(null); });
  dlg.addEventListener('click', e => { if(e.target === dlg) closeDlg(null); });
  $('dlgForm').onsubmit = e => { e.preventDefault(); if(!dlgDone) return; closeDlg(dlgDone.sel ? dlgDone.sel.value : (dlgDone.inp.hidden ? true : dlgDone.inp.value)); };

  /* navigation */
  const views = ['blocking','blocklist','account'];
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
  async function gate(label, key){
    switch(state.partnerMode){
      case 'myself':    return gateMyself(label);
      case 'timedelay': return gateDelay(label, key);
      case 'friend':    return gateFriend(label, key);
      default: return true;
    }
  }
  async function gateMyself(label){
    const text = rnd(18); let left = MYSELF_LIMIT;
    const body = () => `Type the text below exactly within ${left} seconds to turn off “${label}”.\n\n${text}`;
    const p = ask({title:'Type to confirm', body:body(), input:'Type the text here', ok:'Confirm'});
    $('dlgInput').onpaste = e => e.preventDefault();
    const timer = setInterval(() => {
      left--; $('dlgBody').textContent = body();
      if(left <= 0) closeDlg('__timeout__');
    }, 1000);
    const v = await p;
    clearInterval(timer); $('dlgInput').onpaste = null;
    if(v === '__timeout__'){ toast('Time ran out. Nothing was changed.'); return false; }
    if(v === null){ return false; }
    if(v === text) return true;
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
    // Ensure a trusted friend is connected; offer to invite if none.
    try{
      const fr = await MFAuth.request('/accountability/friends', 'GET');
      if(!(fr.friends||[]).length){
        const inv = await ask({title:'Connect a trusted friend', ok:'Send invite', cancelText:'Cancel',
          body:'Friend approval requires a connected trusted friend.\n\nEnter their MindFort account email to send an invitation. They must accept it before approvals work.'});
        if(typeof inv !== 'string') return false;
        try{ await MFAuth.request('/accountability/friends/invite','POST',{email:inv.trim()}); }
        catch(e){ toast(e.message); return false; }
        toast('Invitation sent — ask your friend to accept it in their dashboard.');
        return false;
      }
    }catch(e){ toast(e.message||'Could not check friends.'); return false; }

    // Check status of any existing request for this feature.
    try{
      const st = await MFAuth.request('/accountability/friend/status','POST',{featureKey});
      if(st.status === 'approved'){
        const c = await MFAuth.request('/accountability/friend/consume','POST',{featureKey});
        if(c.consumed){ toast('Friend approved — change applied.'); return true; }
      }
      if(st.status === 'pending'){
        const r = await ask({title:'Waiting for friend approval', ok:'Cancel request', cancelText:'Keep waiting',
          body:'Your trusted friend has not responded yet. The approval link in their email expires in 24 hours.'});
        if(r){
          try{ await MFAuth.request('/accountability/friend/request','POST',{featureLabel:label,featureKey}); }catch(_e){}
          toast('Request cancelled');
        }
        return false;
      }
      if(st.status === 'rejected'){
        toast('Your trusted friend declined this request. Protection stays on.');
        return false;
      }
    }catch(e){ toast(e.message); return false; }

    // No request yet: create one — the friend gets a secure emailed link.
    try{
      const res = await MFAuth.request('/accountability/friend/request','POST',{featureLabel:label,featureKey});
      state.pending.friend = { label, at: Date.now() };
      save(true); renderBlocking();
      toast(res.message || 'Approval request sent to your trusted friend.');
    }catch(e){ toast(e.message); }
    return false;
  }

  /* ---------- Accountability friends (real invitation workflow) ---------- */
  let friendsData = null;
  async function loadFriends(){
    const box = $('friendsBox'); if(!box) return;
    if(!(isApiAuthed() && state.partnerMode === 'friend')){ box.innerHTML=''; friendsData=null; return; }
    try{
      friendsData = await MFAuth.request('/accountability/friends', 'GET');
      try{ friendsData.emailInvites = await MFAuth.request('/accountability/invites', 'GET'); }
      catch(e2){ friendsData.emailInvites = {sent:[],received:[]}; }
    }
    catch(e){ box.innerHTML = '<div class="row"><small class="muted-t">Could not load friends: '+(e.message||'')+'</small></div>'; return; }
    renderFriends();
  }
  function friendRow(html){ const d=document.createElement('div'); d.className='row frow'; d.innerHTML=html; return d; }
  function renderFriends(){
    const box = $('friendsBox'); if(!box || !friendsData) return;
    box.innerHTML='';
    // One row per email, one status: pending (red) / accepted (green) / rejected.
    const rows = new Map(); // emailLower -> {email, status, sub, actions:[{t,fn,cls}]}
    const put = (email, status, sub, actions) => {
      const k = String(email).toLowerCase();
      const rank = {accepted:3, pending:2, rejected:1, invited:0};
      const cur = rows.get(k);
      if(cur && rank[cur.status] >= rank[status]) return;
      rows.set(k, {email, status, sub, actions: actions || []});
    };
    const ei = friendsData.emailInvites || {sent:[],received:[]};
    (friendsData.friends||[]).forEach(f=>put(f.email,'accepted','Accepted accountability partner.',[
      {t:'Remove',fn:async()=>{if(!(await ask({title:'Remove partner',body:'Remove '+f.email+' as your accountability partner?',ok:'Remove'})))return;try{await MFAuth.request('/accountability/friends/'+f.id,'DELETE');toast('Removed');loadFriends();}catch(e){toast(e.message)}}}]));
    (ei.sent||[]).forEach(f=>{
      const st = f.status === 'accepted' ? 'accepted' : f.status === 'rejected' ? 'rejected' : 'pending';
      const sub = st === 'pending' ? 'Invitation sent — waiting for response.'
        : st === 'accepted' ? 'Accepted.' : 'Declined — you can invite again.';
      const actions = st === 'pending' ? [{t:'Cancel',fn:async()=>{try{await MFAuth.request('/accountability/invites/'+f.id,'DELETE');loadFriends();}catch(e){toast(e.message)}}}] : [];
      put(f.email, st, sub, actions);
    });
    (friendsData.sent||[]).forEach(f=>put(f.toEmail,'pending','Invitation sent — waiting for response.',[
      {t:'Cancel',fn:async()=>{try{await MFAuth.request('/accountability/friends/'+f.id,'DELETE');loadFriends();}catch(e){toast(e.message)}}}]));
    // received invitations get Accept/Decline actions
    const receivedAll = [
      ...(ei.received||[]).map(f=>({email:f.fromEmail,id:f.id,kind:'email'})),
      ...(friendsData.received||[]).map(f=>({email:f.fromEmail,id:f.id,kind:'friend'}))
    ];
    receivedAll.forEach(f=>{
      const k = String(f.email).toLowerCase();
      const cur = rows.get(k);
      if(cur && cur.status !== 'rejected') return; // don't override active states
      const respond = f.kind === 'email'
        ? (acc)=>MFAuth.request('/accountability/invites/'+f.id+'/respond','POST',{accept:acc})
        : (acc)=>MFAuth.request('/accountability/friends/'+f.id+(acc?'/accept':'/reject'),'POST',{});
      put(f.email,'pending','Invitation from '+f.email+' — accept or decline.',[
        {t:'Accept',fn:async()=>{try{await respond(true);toast('Connected with '+f.email);loadFriends();}catch(e){toast(e.message)}}},
        {t:'Decline',fn:async()=>{try{await respond(false);loadFriends();}catch(e){toast(e.message)}}}]);
    });
    const statusLabel = {pending:'Pending', accepted:'Accepted', rejected:'Rejected'};
    const statusCls = {pending:'', accepted:'', rejected:''};
    rows.forEach(r=>{
      const row = friendRow(`<div class="label"><span><span class="name">${r.email}</span><small>${r.sub}</small></span><span class="pill ${r.status==='accepted'?'pill-ok':r.status==='pending'?'pill-warn':'pill-outline'}">${statusLabel[r.status]}</span></div>`);
      r.actions.forEach(b=>{const x=document.createElement('button');x.className='pill pill-outline';x.textContent=b.t;x.onclick=b.fn;row.append(x);});
      box.append(row);
    });
    const r=friendRow('<div class="label"><span><span class="name">Invite a friend</span><small>Any valid email address — no account needed</small></span></div>');
    const b=document.createElement('button');b.className='pill pill-outline';b.textContent='Invite';
    b.onclick=async()=>{const v=await ask({title:'Invite friend',body:'Enter any valid email address — they can join even without a MindFort account.',input:'friend@example.com',ok:'Send invite'});if(typeof v!=='string')return;try{const res=await MFAuth.request('/accountability/friends/invite','POST',{email:v.trim()});toast(res.message||'Invitation sent');loadFriends();}catch(e){toast(e.message)}};
    r.append(b);box.append(r);
  }

  /* ---------- Blocking page ---------- */
  function subFor(r){
    if(r.k === 'msg') return state.screen.msg;
    if(r.k === 'count') return state.screen.count + (state.screen.count === 1 ? ' second' : ' seconds');
    if(r.k === 'redir') return state.screen.redirect || 'Not set';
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

  function setPartnerOpen(open){
    const card = $('partnerCard'), btn = $('partnerToggle'), body = $('partnerBody');
    card.classList.toggle('is-open', !!open);
    btn.setAttribute('aria-expanded', open ? 'true' : 'false');
    body.inert = !open;
  }

  function renderPartner(){
    const m = state.partnerMode;
    const statusText = !m ? 'Not set' : `${MODES[m].t} is active` + (m === 'friend' ? ' · ' + state.partnerEmail : '');
    $('partnerSummary').textContent = statusText;
    $('partnerName').textContent = statusText;
    $('btnPartner').hidden = !m;
    const host = $('partnerOptions'); host.innerHTML = '';
    loadFriends();
    Object.keys(MODES).forEach(k => {
      const b = document.createElement('button'); b.type = 'button'; b.className = 'opt' + (m === k ? ' on' : '');
      b.setAttribute('role','radio'); b.setAttribute('aria-checked', m === k);
      const dot = document.createElement('span'); dot.className = 'dot';
      const txt = document.createElement('span'); txt.className = 'opt-t';
      const t = document.createElement('strong'); t.textContent = MODES[k].t;
      const d = document.createElement('small'); d.textContent = MODES[k].d;
      txt.append(t, d); b.append(dot, txt);
      b.onclick = () => chooseMode(k);
      host.append(b);
    });
  }
  const EMAIL_RE = /^[^\s@]+@[^\s@]+\.[^\s@]{2,}$/;
  async function chooseMode(mode){
    if(state.partnerMode === mode) return;
    if(mode === 'friend' && !requireAuth({
      view: 'blocking',
      message: 'Log in to set up a Friend accountability partner.',
      action: () => chooseMode('friend')
    })) return;
    let email = '';
    if(mode === 'friend'){            // collect + validate first so a typo never wastes an approval
      const v = await ask({title:'Friend', body:'Enter the email address of the trusted person who will approve requests. Any valid email works — they can join even without a MindFort account.', input:'friend@example.com', value:state.partnerEmail, ok:'Save'});
      if(typeof v !== 'string') return;
      email = v.trim().toLowerCase();
      if(!EMAIL_RE.test(email)){ toast('Enter a valid email address'); return; }
      const me = window.MFAuth && MFAuth.current();
      if(me && me.email === email){ toast('Choose someone other than yourself'); return; }
    }
    if(state.partnerMode && !(await gate('Accountability Partner settings', 'partner'))) return;
    const prev = { mode: state.partnerMode, email: state.partnerEmail, pending: clone(state.pending) };
    state.partnerMode = mode; state.partnerEmail = email; state.pending = {friend:null, delay:{}};
    if(isApiAuthed()){
      const ok = await saveToServer();
      if(!ok){
        state.partnerMode = prev.mode; state.partnerEmail = prev.email; state.pending = prev.pending;
        renderPartner(); renderBlocking();
        return;
      }
    } else {
      save(true);
    }
    renderPartner(); renderBlocking(); toast(MODES[mode].t + ' is now active');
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

        if(r.edit){
          const b = document.createElement('button'); b.className = 'edit'; b.setAttribute('aria-label', 'Edit ' + r.t); b.innerHTML = ic('pencil','fill');
          b.onclick = () => editScreen(r.k); row.append(b);
        } else {
          const cb = document.createElement('input'); cb.type = 'checkbox'; cb.className = 'switch'; cb.setAttribute('aria-label', r.t);
          cb.checked = !!state.toggles[r.k];
          cb.onchange = async () => {
            const want = cb.checked;
            if(!want && state.partnerMode){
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
      const sm = document.createElement('small'); sm.textContent = `${sched.startTime}–${sched.endTime} · ${(sched.daysOfWeek || ['MON','TUE','WED','THU','FRI']).join(', ')}${cats}`;
      wrap.append(name, sm); label.append(wrap); row.append(label);

      const cb = document.createElement('input'); cb.type = 'checkbox'; cb.className = 'switch'; cb.setAttribute('aria-label', 'Toggle ' + sched.name);
      cb.checked = !!sched.enabled;
      cb.onchange = async () => {
        const want = cb.checked;
        if(!want && state.partnerMode){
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
        if(sched.enabled && state.partnerMode && !(await gate(sched.name, 'sched_' + sched.id))) return;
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
    const catStr = await ask({title:'Categories to block', body:'Comma-separated keys: adult, media, shorts, wachan, tgsearch', input:'shorts,media', value:defCats, ok:'Save'});
    if(typeof catStr !== 'string') return null;
    const categories = catStr.split(',').map(x => x.trim().toLowerCase()).filter(c => VALID_CATS.includes(c));

    return { name: cleanName, startTime: m[1], endTime: m[3], daysOfWeek: days, categories, enabled: defaults.enabled !== undefined ? !!defaults.enabled : true };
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
    const v = await ask({title:'Add to '+list, input: subTab==='apps' ? 'App name' : 'Keyword or website', ok:'Add'});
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
    const v = await ask({title:'Edit rule in '+list, input: subTab==='apps' ? 'App name' : 'Keyword or website', value: oldVal, ok:'Save'});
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
    if(isApiAuthed()){
      try{
        const q = `?listType=${encodeURIComponent(mainTab)}&itemType=${encodeURIComponent(subTab)}&value=${encodeURIComponent(val)}`;
        const res = await MFAuth.request('/blocklist' + q, 'DELETE');
        if(res && res.lists) state.lists = res.lists;
        else currentItems().splice(idx, 1);
        save(true); renderList();
      }catch(err){ toast(err.message); }
      return;
    }
    currentItems().splice(idx, 1); save(true); renderList();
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
      setMsg('acctNotice', api && !u.emailVerified
        ? 'Your email is not verified. Use Verify email below to receive and enter the 6-digit code.'
        : '');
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
    $('otpTitle').textContent = 'Verify email';
    $('otpNotice').textContent = email
      ? 'Enter the 6-digit code sent to ' + email + '.'
      : 'Enter the 6-digit code from your email.';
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
  async function resendOtp(){
    setMsg('otpErr'); setMsg('otpOk');
    const btn = $('otpResend'); btn.disabled = true;
    try{
      const res = await MFAuth.sendOtp();
      applyOtpPolicy(res && res.otpPolicy);
      const until = Number(res && res.cooldownUntil);
      otpCooldownUntil = until > Date.now() ? until : Date.now() + otpPolicy.resendCooldownSeconds * 1000;
      if(res && res.sent === false) setMsg('otpErr', res.message || 'Verification email could not be sent.');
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
      if(res.sent === false) setMsg('otpErr', res.message || 'Verification email could not be sent.');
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
        await saveToServer();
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
        return;
      }
      renderAccount();
      toast(signup ? 'Account created' : 'Logged in');
      if(!signup && r.verificationRequired) toast('Logged in. Your email is unverified — use Verify email.');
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
      const accept = await ask({title:'Respond to invitation', ok:'Accept', cancelText:'Decline',
        body:'Accept the accountability partner invitation from ' + info.inviterEmail + '?'});
      try{
        const res = await MFAuth.request('/accountability/invite/respond','POST',{token, accept: accept !== null});
        toast(accept !== null ? 'Invitation accepted — you are now connected.' : 'Invitation declined.');
        loadFriends();
      }catch(e){ toast(e.message); }
    };
    if(user){ proceed(); }
    else {
      pendingAuth = { action: proceed };
      authMode = 'signup';
      setMsg('authOk', 'Create an account or log in with ' + info.inviteeEmail + ' to respond to this invitation.');
      renderAccount();
      location.hash = '#account';
    }
  }

  function init(){
    $('dlgBody').style.whiteSpace = 'pre-line';
    $('year').textContent = new Date().getFullYear();
    setPartnerOpen(false);
    $('partnerToggle').onclick = () => setPartnerOpen(!$('partnerCard').classList.contains('is-open'));
    $('partnerInfo').onclick = () => ask({title:'Accountability Partner', ok:'Got it', cancel:false,
      body:'Choose who must approve before you can turn a blocking feature off.\n\nFriend: a trusted person approves by email (requires login).\nMyself: you type random text within a time limit.\nTimeDelay: you wait 24 hours.'});
    $('btnPartner').onclick = async () => {
      if(!(await gate('Accountability Partner settings', 'partner'))) return;
      const prev = { mode: state.partnerMode, email: state.partnerEmail, pending: clone(state.pending) };
      state.partnerMode = ''; state.partnerEmail = ''; state.pending = {friend:null, delay:{}};
      if(isApiAuthed()){
        const ok = await saveToServer();
        if(!ok){ state.partnerMode = prev.mode; state.partnerEmail = prev.email; state.pending = prev.pending; renderBlocking(); return; }
      } else {
        save(true);
      }
      renderBlocking(); toast('Accountability Partner turned off');
    };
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
    $('resetRequestForm').onsubmit = submitResetRequest;
    $('resetForm').onsubmit = submitReset;
    $('resetBack').onclick = () => { authMode = 'login'; renderAccount(); };
    $('btnPairExt').onclick = async () => {
      try{
        const r = await MFAuth.request('/device/pair','POST',{});
        await ask({title:'Connect extension', cancel:false, ok:'Done',
          body:'In the extension Options page, choose "Pair with dashboard" and enter this code within 5 minutes:\n\n'+r.code});
      }catch(e){ toast(e.message); }
    };
    $('btnLogout').onclick = async () => {
      pendingAuth = null;
      authMode = 'signup';
      await MFAuth.logout();
      state = clone(DEFAULTS);
      try{ localStorage.removeItem(KEY); }catch(e){}
      restoreFocusTimer();
      setMsg('authErr'); setMsg('authOk');
      renderBlocking(); renderList(); renderFocus(); renderAccount();
      toast('Logged out');
    };
    $('btnDeleteAcct').onclick = async () => {
      if(!(await ask({title:'Delete account', body:'This permanently deletes your account. This cannot be undone.', ok:'Delete'}))) return;
      try{
        pendingAuth = null;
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
    setInterval(() => { if(!dlg.open && Object.keys(state.pending.delay).length && !$('view-blocking').hidden) renderBlocking(); }, 60000);
  }
  init();
})();
