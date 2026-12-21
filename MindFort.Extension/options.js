const $ = id => document.getElementById(id);
const st = $('st');
function show(t, ok){
  st.textContent = t;
  st.className = ok === false ? 'err' : (ok === true ? 'ok' : '');
}

(async () => {
  const c = await chrome.storage.local.get(['mf_apiBase','mf_token','mf_state']);
  $('api').value = c.mf_apiBase || 'https://mindfort-backend.onrender.com/api';
  $('tok').value = c.mf_token || '';
  renderState(c.mf_state);
})();
function renderState(s){
  if(!s){ show('Not connected yet. Follow Steps 1 and 2 above to pair this browser.', null); return; }
  const inst = s.installedCount != null ? ` (${s.installedCount} rules active in this browser)` : '';
  if(s.lastSyncOk){
    show(`Paired & synced${inst}\nLast sync: ${s.lastSyncAt ? new Date(s.lastSyncAt).toLocaleString() : 'just now'}`, true);
  }else if(s.lastError === 'not_configured'){
    show('Not connected yet. Follow Steps 1 and 2 above to pair this browser.', null);
  }else{
    show(`Connection needs attention.\nLast sync failed: ${s.lastError || 'unknown error'}`, false);
  }
}
function validApiBase(v){
  try { const u = new URL(v); return /^https?:$/.test(u.protocol); } catch(e){ return false; }
}
$('pair').onclick = async () => {
  const code = $('pcode').value.replace(/\D+/g,'').trim();
  const base = $('api').value.trim().replace(/\/+$/,'');
  if(!validApiBase(base)){ show('Set a valid Backend API URL in Advanced Settings first.', false); return; }
  if(!/^\d{8}$/.test(code)){ show('Enter the 8-digit pairing code copied from your MindFort dashboard.', false); return; }
  const btn = $('pair');
  btn.disabled = true;
  show('Connecting this browser to your MindFort account…', null);
  try{
    const res = await fetch(base + '/device/pair/redeem', {method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({code})});
    const d = await res.json().catch(()=>({}));
    if(!res.ok){ show(d.error || ('Pairing failed (HTTP '+res.status+'). Generate a new code in your dashboard.'), false); return; }
    $('tok').value = d.token || '';
    $('pcode').value = '';
    await chrome.storage.local.set({ mf_apiBase: base, mf_token: d.token });
    show('Paired as ' + ((d.user&&d.user.email)||'your account') + ' — syncing your blocking rules…', true);
    chrome.runtime.sendMessage({type:'MF_SYNC'}, () => setTimeout(async () => {
      const c = await chrome.storage.local.get('mf_state'); renderState(c.mf_state);
    }, 1500));
  }catch(e){
    show('Cannot reach the MindFort server at ' + base + '. Make sure MindFort is running and try again.', false);
  }finally{
    btn.disabled = false;
  }
};
$('save').onclick = async () => {
  const base = $('api').value.trim().replace(/\/+$/,'');
  const tok = $('tok').value.trim();
  if(!validApiBase(base)){ show('Invalid API base URL — must start with http:// or https://', false); return; }
  if(!tok){ show('Paste your MindFort session token first.', false); return; }
  await chrome.storage.local.set({ mf_apiBase: base, mf_token: tok });
  show('Testing connection…');
  try {
    const res = await fetch(base + '/device/rules', { headers: { Authorization: 'Bearer ' + tok, Accept: 'application/json' } });
    if(res.status === 401){ show('Authentication failed (401) — token invalid or expired. Log in to the dashboard again and copy a fresh token.', false); return; }
    if(res.status === 404){ show('Backend reachable but /device/rules not found — is the MindFort backend running?', false); return; }
    if(!res.ok){ show('Backend error: HTTP ' + res.status, false); return; }
    const data = await res.json();
    const n = (data.ruleDetails||[]).length;
    show(`Connected — fetched ${n} rules. Applying…`, true);
    chrome.runtime.sendMessage({type:'MF_SYNC'}, () => setTimeout(async () => {
      const c = await chrome.storage.local.get('mf_state'); renderState(c.mf_state);
    }, 1500));
  } catch(e) {
    show('Cannot reach backend at ' + base + ' — is it running? (' + (e.message||e) + ')', false);
  }
};
