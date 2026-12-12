// The phone's view of the PC. Shows the WebRTC stream and turns touches and typing into input
// messages (see desktop/remote/protocol.js). The app (RemoteActivity) provides window.Win95Pc:
//   prepare()   calls onPrepared(json) with the STUN/relay servers to use (none for Wi-Fi only)
//   offer(sdp)  send our offer to the PC; it calls onAnswer(sdp, 'lan' | 'internet') or
//               onFail(message, fatal) back
//   close()     leave the screen
'use strict';

const $ = (id) => document.getElementById(id);
const video = $('screen');
const stage = $('stage');

// ---------------------------------------------------------------- connection

let pc = null;
let channel = null;
let attempts = 0;
let retryTimer = null;
let dropTimer = null;
let route = 'lan'; // how the offer got to the PC
let prepared = null; // resolves the wait for onPrepared

window.onPrepared = (json) => {
  if (prepared) prepared(JSON.parse(json));
  prepared = null;
};

function iceServers() {
  return new Promise((resolve) => {
    prepared = resolve;
    window.Win95Pc.prepare();
    setTimeout(() => resolve([]), 8000);
  });
}

function send(msg) {
  if (channel && channel.readyState === 'open') channel.send(JSON.stringify(msg));
}

function notice(text, retryButton) {
  $('notice').hidden = !text;
  $('message').textContent = text || '';
  $('retry').hidden = !retryButton;
  if (text) $('status').textContent = '';
}

function hangUp() {
  generation++;
  clearTimeout(retryTimer);
  clearTimeout(dropTimer);
  if (pc) {
    pc.onconnectionstatechange = null;
    pc.close();
  }
  pc = null;
  channel = null;
}

let generation = 0;

async function connect() {
  hangUp();
  const attempt = ++generation;
  const servers = await iceServers();
  if (attempt !== generation) return; // hung up or restarted while we waited
  const mine = new RTCPeerConnection({ iceServers: servers });
  pc = mine;
  channel = mine.createDataChannel('input');
  // The PC says which of its monitors this is; the button only shows if there's more than one.
  channel.onmessage = (e) => {
    const m = JSON.parse(e.data);
    if (m.t !== 'screen') return;
    $('screens').textContent = `Screen ${m.n}/${m.of}`;
    $('screens').hidden = m.of < 2;
    cursor.x = cursor.y = 0.5;
    fit();
  };
  mine.addTransceiver('video', { direction: 'recvonly' });
  mine.ontrack = (e) => {
    video.srcObject = e.streams[0] || new MediaStream([e.track]);
    video.play().catch(() => {});
  };
  mine.onconnectionstatechange = () => {
    clearTimeout(dropTimer);
    if (mine.connectionState === 'connected') {
      attempts = 0;
      notice('');
      $('status').textContent = 'Connected';
    } else if (mine.connectionState === 'disconnected') {
      $('status').textContent = 'Weak connection...';
      dropTimer = setTimeout(retry, 6000);
    } else if (mine.connectionState === 'failed') {
      retry();
    }
  };
  channel.onclose = () => { if (pc === mine) retry(); };

  await mine.setLocalDescription(await mine.createOffer());
  await new Promise((resolve) => {
    if (mine.iceGatheringState === 'complete') return resolve();
    mine.addEventListener('icegatheringstatechange', () => { if (mine.iceGatheringState === 'complete') resolve(); });
    setTimeout(resolve, 3000);
  });
  if (pc !== mine) return;
  window.Win95Pc.offer(mine.localDescription.sdp);
  dropTimer = setTimeout(retry, 30000);
}

function retry() {
  hangUp();
  if (++attempts > 10) return notice('The connection to the PC was lost.', true);
  notice('Reconnecting...');
  retryTimer = setTimeout(connect, 2000);
}

window.onAnswer = (sdp, via) => {
  route = via || 'lan';
  if (pc) pc.setRemoteDescription({ type: 'answer', sdp }).catch(retry);
};
window.onFail = (message, fatal) => {
  if (fatal || attempts >= 3) {
    hangUp();
    notice(message, true);
  } else {
    retry();
  }
};

setInterval(async () => {
  if (!pc || pc.connectionState !== 'connected') return;
  let fps = null;
  let rtt = null;
  let relayed = false;
  const stats = await pc.getStats();
  stats.forEach((r) => {
    if (r.type === 'candidate-pair' && r.nominated && r.state === 'succeeded') {
      relayed = [r.localCandidateId, r.remoteCandidateId].some((c) => stats.get(c)?.candidateType === 'relay');
    }
    if (r.type === 'inbound-rtp' && r.kind === 'video') fps = r.framesPerSecond;
    if (r.type === 'candidate-pair' && r.nominated && r.currentRoundTripTime != null) rtt = r.currentRoundTripTime;
  });
  const parts = [relayed ? 'Relay' : route === 'lan' ? 'Wi-Fi' : 'Internet'];
  if (rtt != null) parts.push(`${Math.round(rtt * 1000)} ms`);
  if (fps != null) parts.push(`${Math.round(fps)} fps`);
  $('status').textContent = parts.join(' · ');
}, 2000);

// ---------------------------------------------------------------- picture: zoom and pan

let zoom = 1;
let panX = 0;
let panY = 0;

function place() {
  zoom = Math.max(1, Math.min(6, zoom));
  panX = Math.min(0, Math.max(stage.clientWidth * (1 - zoom), panX));
  panY = Math.min(0, Math.max(stage.clientHeight * (1 - zoom), panY));
  video.style.transform = `translate(${panX}px, ${panY}px) scale(${zoom})`;
}
window.addEventListener('resize', place);

/** Where the PC's picture really is on the page (the video is letterboxed inside its element). */
function picture() {
  const r = video.getBoundingClientRect();
  const vw = video.videoWidth || 16;
  const vh = video.videoHeight || 9;
  const scale = Math.min(r.width / vw, r.height / vh);
  const width = vw * scale;
  const height = vh * scale;
  return { left: r.left + (r.width - width) / 2, top: r.top + (r.height - height) / 2, width, height };
}

const clamp = (n) => Math.max(0, Math.min(1, n));
function toPc(x, y) {
  const p = picture();
  return { x: clamp((x - p.left) / p.width), y: clamp((y - p.top) / p.height) };
}

// ---------------------------------------------------------------- touch

let trackpad = false;
const cursor = { x: 0.5, y: 0.5 }; // trackpad mode: where we've put the PC's pointer
let one = null; // one-finger gesture
let two = null; // two-finger gesture
let lastTap = { time: 0, x: 0, y: 0, at: null };
let pendingMove = null;

// At most one move per frame: Wi-Fi shouldn't have to carry every touch sample.
function move(at) {
  if (!pendingMove) {
    requestAnimationFrame(() => {
      if (pendingMove) send({ t: 'move', ...pendingMove });
      pendingMove = null;
    });
  }
  pendingMove = at;
}

function button(kind, b, at) {
  pendingMove = null;
  send({ t: kind, b, x: at.x, y: at.y });
}

function click(b, at) {
  button('down', b, at);
  button('up', b, at);
}

function endOne(cancelled) {
  if (!one) return;
  clearTimeout(one.timer);
  if (one.holding) {
    button('up', 'left', one.at);
  } else if (!cancelled && !one.moved && !one.done) {
    const now = Date.now();
    // A second tap nearby lands on the same spot, so Windows sees a double-click.
    const double = now - lastTap.time < 350 && Math.hypot(one.x - lastTap.x, one.y - lastTap.y) < 40;
    const at = double ? lastTap.at : one.at;
    click('left', at);
    lastTap = { time: double ? 0 : now, x: one.x, y: one.y, at };
  }
  one = null;
}

function startOne(t) {
  const at = trackpad ? { ...cursor } : toPc(t.clientX, t.clientY);
  one = { x: t.clientX, y: t.clientY, lastX: t.clientX, lastY: t.clientY, at, moved: false, done: false, holding: false };
  // Trackpad: tap, then touch again and drag, holds the button (to drag things).
  one.dragArmed = trackpad && Date.now() - lastTap.time < 300;
  one.timer = setTimeout(() => {
    if (!one || one.moved) return;
    one.done = true;
    click('right', one.at);
    if (navigator.vibrate) navigator.vibrate(30);
  }, 550);
}

function moveOne(t) {
  if (!one || one.done) return;
  if (!one.moved) {
    if (Math.hypot(t.clientX - one.x, t.clientY - one.y) < 9) return;
    one.moved = true;
    clearTimeout(one.timer);
    if (!trackpad || one.dragArmed) {
      one.holding = true;
      button('down', 'left', one.at);
    }
  }
  if (trackpad) {
    const p = picture();
    cursor.x = clamp(cursor.x + ((t.clientX - one.lastX) * 1.5) / p.width);
    cursor.y = clamp(cursor.y + ((t.clientY - one.lastY) * 1.5) / p.height);
    one.at = { ...cursor };
    followCursor();
  } else {
    one.at = toPc(t.clientX, t.clientY);
  }
  one.lastX = t.clientX;
  one.lastY = t.clientY;
  move(one.at);
}

/** Zoomed in with the trackpad: pan so the pointer stays on screen. */
function followCursor() {
  if (zoom <= 1) return;
  const p = picture();
  const s = stage.getBoundingClientRect();
  const x = p.left + cursor.x * p.width - s.left;
  const y = p.top + cursor.y * p.height - s.top;
  const m = 40;
  if (x < m) panX += m - x;
  if (x > s.width - m) panX -= x - (s.width - m);
  if (y < m) panY += m - y;
  if (y > s.height - m) panY -= y - (s.height - m);
  place();
}

function measure(a, b) {
  const s = stage.getBoundingClientRect();
  return {
    x: (a.clientX + b.clientX) / 2 - s.left,
    y: (a.clientY + b.clientY) / 2 - s.top,
    spread: Math.hypot(a.clientX - b.clientX, a.clientY - b.clientY),
  };
}

function startTwo(a, b) {
  endOne(true);
  const m = measure(a, b);
  two = { start: m, last: m, kind: null, zoom, panX, panY, dx: 0, dy: 0 };
}

function moveTwo(a, b) {
  if (!two) return;
  const m = measure(a, b);
  if (!two.kind) {
    if (Math.abs(m.spread - two.start.spread) > 35) two.kind = 'pinch';
    else if (Math.hypot(m.x - two.start.x, m.y - two.start.y) > 12) two.kind = 'scroll';
    else return;
  }
  if (two.kind === 'pinch') {
    zoom = Math.max(1, Math.min(6, two.zoom * (m.spread / two.start.spread)));
    // keep the spot that was between the fingers between the fingers
    panX = m.x - ((two.start.x - two.panX) / two.zoom) * zoom;
    panY = m.y - ((two.start.y - two.panY) / two.zoom) * zoom;
    place();
  } else {
    two.dx -= (m.x - two.last.x) * 4;
    two.dy += (m.y - two.last.y) * 4;
    if (Math.abs(two.dx) >= 40 || Math.abs(two.dy) >= 40) {
      send({ t: 'wheel', dx: Math.round(two.dx), dy: Math.round(two.dy) });
      two.dx = 0;
      two.dy = 0;
    }
  }
  two.last = m;
}

stage.addEventListener('touchstart', (e) => {
  if (e.target.closest('button')) return;
  e.preventDefault();
  if (e.touches.length === 1) startOne(e.touches[0]);
  else if (e.touches.length === 2) startTwo(e.touches[0], e.touches[1]);
}, { passive: false });
stage.addEventListener('touchmove', (e) => {
  e.preventDefault();
  if (e.touches.length === 1 && !two) moveOne(e.touches[0]);
  else if (e.touches.length >= 2) moveTwo(e.touches[0], e.touches[1]);
}, { passive: false });
function lift(e) {
  if (e.target.closest('button')) return;
  e.preventDefault();
  if (!two) endOne(e.type === 'touchcancel');
  if (e.touches.length === 0) {
    two = null;
    one = null;
  }
}
stage.addEventListener('touchend', lift, { passive: false });
stage.addEventListener('touchcancel', lift, { passive: false });

// ---------------------------------------------------------------- keyboard

const typing = $('typing');
const PAD = '        '; // so Backspace always has something to delete
let typed = PAD;
const mods = new Set();

function reset() {
  typing.value = PAD;
  typed = PAD;
  typing.setSelectionRange(PAD.length, PAD.length);
}

function showMods() {
  document.querySelectorAll('[data-mod]').forEach((b) => b.classList.toggle('on', mods.has(b.dataset.mod)));
}

function key(k, extra = []) {
  send({ t: 'key', k, mods: [...new Set([...mods, ...extra])] });
  mods.clear();
  showMods();
}

// Phone keyboards rewrite words as you type (suggestions, autocorrect), so send the difference.
typing.addEventListener('input', () => {
  const now = typing.value;
  let same = 0;
  while (same < now.length && same < typed.length && now[same] === typed[same]) same++;
  for (let i = same; i < typed.length; i++) key('Backspace');
  const added = now.slice(same);
  typed = now;
  if (added) {
    if (mods.size && /^[a-z0-9 ]$/i.test(added)) key(added === ' ' ? 'Space' : added.toUpperCase());
    else send({ t: 'text', s: added.slice(0, 512) });
  }
  if (now.length < 2 || now.length > 200) reset();
});

// Buttons must not take focus from the hidden text box, or the keyboard would close.
document.querySelectorAll('button').forEach((b) => b.addEventListener('mousedown', (e) => e.preventDefault()));

document.querySelectorAll('[data-key]').forEach((b) => b.addEventListener('click', () => key(b.dataset.key)));
document.querySelectorAll('[data-combo]').forEach((b) => b.addEventListener('click', () => {
  const [mod, k] = b.dataset.combo.split(' ');
  key(k, [mod]);
}));
document.querySelectorAll('[data-mod]').forEach((b) => b.addEventListener('click', () => {
  const m = b.dataset.mod;
  if (m === 'win' && mods.has('win')) {
    mods.delete('win');
    key('Win'); // Win twice = the Start menu
    return;
  }
  if (mods.has(m)) mods.delete(m); else mods.add(m);
  showMods();
}));

$('kbd').addEventListener('click', () => {
  const open = $('keys').hidden;
  $('keys').hidden = !open;
  $('kbd').classList.toggle('on', open);
  if (open) {
    reset();
    typing.focus();
  } else {
    typing.blur();
    mods.clear();
    showMods();
  }
  requestAnimationFrame(place);
});

// ---------------------------------------------------------------- toolbar

$('mode').addEventListener('click', () => {
  trackpad = !trackpad;
  $('mode').textContent = trackpad ? 'Trackpad' : 'Touch';
});
$('minimize').addEventListener('click', () => send({ t: 'minimize' })); // whatever is in front
function fit() {
  zoom = 1;
  panX = 0;
  panY = 0;
  place();
}
$('fit').addEventListener('click', fit);
$('screens').addEventListener('click', () => send({ t: 'screen' })); // the PC's next monitor
$('close').addEventListener('click', () => {
  hangUp();
  window.Win95Pc.close();
});
$('retry').addEventListener('click', () => {
  attempts = 0;
  notice('Connecting to your PC...');
  connect();
});

connect();
