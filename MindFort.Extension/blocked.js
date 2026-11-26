const p = new URLSearchParams(location.search);
document.getElementById('msg').textContent = p.get('msg') || 'This page is blocked by your MindFort rules.';
document.getElementById('det').textContent = p.get('rule') ? ('Rule: ' + p.get('rule')) : '';
