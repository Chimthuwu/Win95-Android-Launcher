const $ = (id) => document.getElementById(id);

function show(s) {
  $('on').checked = s.enabled;
  $('details').hidden = !s.enabled;
  $('code').textContent = s.code;
  $('name').textContent = s.name;
  $('address').textContent = s.address || 'not on a network';
  $('error').textContent = s.error || '';
  $('state').textContent = !s.enabled ? 'Remote control is off.' : s.connected ? 'A phone is controlling this PC.' : 'Waiting for your phone...';
  $('disconnect').disabled = !s.connected;
}

window.remote.onStatus(show);
window.remote.status().then(show);
$('on').addEventListener('change', (e) => window.remote.enable(e.target.checked));
$('revoke').addEventListener('click', () => window.remote.newCode());
$('disconnect').addEventListener('click', () => window.remote.disconnect());
