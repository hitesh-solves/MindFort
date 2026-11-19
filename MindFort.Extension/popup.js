const el = document.getElementById('st');
function render(s){
  if(!s || s.lastError === 'not_configured') { el.textContent = 'Not configured — open extension options.'; return; }
  if(s.lastSyncOk) el.textContent = `Connected · ${s.ruleCount} rules · synced ${new Date(s.lastSyncAt).toLocaleTimeString()}`;
  else el.textContent = `Offline — using cached rules (${s.ruleCount||0}) · last sync ${s.lastSyncAt?new Date(s.lastSyncAt).toLocaleString():'never'}`;
}
chrome.runtime.sendMessage({type:'MF_STATUS'}, render);
document.getElementById('sync').onclick = () => {
  el.textContent = 'Syncing…';
  chrome.runtime.sendMessage({type:'MF_SYNC'}, () => setTimeout(()=>chrome.runtime.sendMessage({type:'MF_STATUS'}, render), 1500));
};
