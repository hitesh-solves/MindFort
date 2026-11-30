const el = document.getElementById('st');
function render(s){
  if(!s || s.lastError === 'not_configured') { el.textContent = 'Not configured — open Extension settings.'; return; }
  if(s.lastSyncOk) {
    const inst = s.installedCount != null ? ` · ${s.installedCount} installed` : '';
    el.textContent = `Protected · ${s.ruleCount} installed${inst} · synced ${new Date(s.lastSyncAt).toLocaleTimeString()}\nreceived ${s.rulesReceived||0} · generated ${s.rulesGenerated||0} · skipped ${s.rulesSkipped||0} · feed domains ${s.feedDomainsInstalled||0}/${s.feedDomainsReceived||0}`;
  }
  else {
    const err = (s.lastError||'').startsWith('auth_expired')
      ? 'Session expired — open Extension settings and re-pair.'
      : (s.lastError||'');
    el.textContent = `Offline — cached rules (${s.ruleCount||0}) · last ok ${s.lastSyncAt?new Date(s.lastSyncAt).toLocaleString():'never'}\n${err}`;
    if (s.rulesReceived != null) el.textContent += `\nreceived ${s.rulesReceived} · generated ${s.rulesGenerated||0} · installed ${s.rulesInstalled||0} · skipped ${s.rulesSkipped||0} · feed domains ${s.feedDomainsInstalled||0}/${s.feedDomainsReceived||0}`;
  }
}
chrome.runtime.sendMessage({type:'MF_STATUS'}, render);
document.getElementById('sync').onclick = () => {
  el.textContent = 'Syncing…';
  chrome.runtime.sendMessage({type:'MF_SYNC'}, () => setTimeout(()=>chrome.runtime.sendMessage({type:'MF_STATUS'}, render), 2000));
};
document.getElementById('opts').onclick = () => chrome.runtime.openOptionsPage();
