const $ = id => document.getElementById(id);
(async () => {
  const c = await chrome.storage.local.get(['mf_apiBase','mf_token','mf_state']);
  $('api').value = c.mf_apiBase || 'http://localhost:8080/api';
  $('tok').value = c.mf_token || '';
  render(c.mf_state);
})();
function render(s){
  $('st').textContent = s ? `Last sync: ${s.lastSyncOk?'OK':'FAILED'} · ${s.ruleCount||0} rules · ${s.lastSyncAt?new Date(s.lastSyncAt).toLocaleString():''}${s.lastError?'\nError: '+s.lastError:''}` : '';
}
$('save').onclick = async () => {
  await chrome.storage.local.set({ mf_apiBase: $('api').value.trim(), mf_token: $('tok').value.trim() });
  $('st').textContent = 'Syncing…';
  chrome.runtime.sendMessage({type:'MF_SYNC'}, () => setTimeout(async () => {
    const c = await chrome.storage.local.get('mf_state'); render(c.mf_state);
  }, 1500));
};
