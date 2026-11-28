/* MindFort: YouTube Shorts SPA enforcement.
   DNR catches full page loads of /shorts; this catches client-side
   navigation inside the YouTube SPA when the 'shorts' toggle is on.
   Normal YouTube pages are untouched. */
'use strict';

function checkShorts() {
  if (!location.pathname.startsWith('/shorts')) return;
  chrome.storage.local.get(['mf_rules_payload'], d => {
    const p = d.mf_rules_payload;
    if (p && p.toggles && p.toggles.shorts === true) {
      location.replace(chrome.runtime.getURL('blocked.html'));
    }
  });
}

checkShorts();
// YouTube is an SPA: poll the path cheaply instead of heavy DOM observation
setInterval(checkShorts, 1000);
