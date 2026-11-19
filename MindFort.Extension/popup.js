const el = document.getElementById('st');
function render(s){
  if(!s || s.lastError === 'not_configured') { el.textContent = 'Not configured — open Extension settings.'; return; }
  if(s.lastSyncOk) el.textContent = `Protected · ${s.ruleCount} rules · synced ${new Date(s.lastSyncAt).toLocaleTimeString()}`;
  else el.textContent = `Offline — cached rules (${s.ruleCount||0}) · last ok ${s.lastSyncAt?new Date(s.lastSyncAt).toLocaleString():'never'}\n${s.lastError||''}`;
}
chrome.runtime.sendMessage({type:'MF_STATUS'}, render);
document.getElementById('sync').onclick = () => {
  el.textContent = 'Syncing…';
  chrome.runtime.sendMessage({type:'MF_SYNC'}, () => setTimeout(()=>chrome.runtime.sendMessage({type:'MF_STATUS'}, render), 2000));
};
document.getElementById('opts').onclick = () => chrome.runtime.openOptionsPage();
