// The phone's view of the PC. Shows the WebRTC stream and turns touches and typing into input
// messages (see desktop/remote/protocol.js). The app (RemoteActivity) provides window.Win95Pc:
//   prepare()   calls onPrepared(json) with the STUN/relay servers to use (none for Wi-Fi only)
//   offer(sdp)  send our offer to the PC; it calls onAnswer(sdp, 'lan' | 'internet') or
//               onFail(message, fatal) back
//   keyboard()  show the phone's keyboard (a focus from a message can't do that by itself)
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
    if (m.t === 'field') return onField(m.on);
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
    tapped = 0; // a drag, which may end over text without meaning to type
    button('up', 'left', one.at);
  } else if (!cancelled && !one.moved && !one.done) {
    const now = Date.now();
    // A second tap nearby lands on the same spot, so Windows sees a double-click.
    const double = now - lastTap.time < 350 && Math.hypot(one.x - lastTap.x, one.y - lastTap.y) < 40;
    const at = double ? lastTap.at : one.at;
    spot = at;
    tapped = now;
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
    if (Math.abs(m.spread - two.start.spread) > 35) {
      two.kind = 'pinch';
      follow = false; // they've chosen their own view
    }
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

// ---------------------------------------------------------------- zoom to where you're typing

let spot = null; // where the last tap landed, as fractions of the PC's picture
let tapped = 0; // when
let before = null; // the view to go back to once typing is done
let follow = false; // keep the spot in the middle while the keyboard slides in

/** Zoom in on the last tap, close enough to read what's being typed there. */
function focusSpot() {
  if (!spot || !video.videoWidth) return;
  before = before || { zoom, panX, panY };
  follow = true;
  const w = stage.clientWidth;
  const h = stage.clientHeight;
  const scale = Math.min(w / video.videoWidth, h / video.videoHeight);
  const width = video.videoWidth * scale;
  const height = video.videoHeight * scale;
  zoom = Math.max(1, Math.min(6, 0.7 / scale)); // 0.7: phone pixels per PC pixel
  panX = w / 2 - ((w - width) / 2 + spot.x * width) * zoom;
  panY = h / 2 - ((h - height) / 2 + spot.y * height) * zoom;
  place();
}
new ResizeObserver(() => (follow ? focusSpot() : place())).observe(stage);

// ---------------------------------------------------------------- keyboard

const typing = $('typing');
const mods = new Set();
let live = false; // send each keystroke as it's typed, instead of collecting them in the box
let auto = false; // the keyboard opened itself, so it may close itself
// Invisible filler in front of the text, so Backspace in an empty box still reaches the PC.
const pad = () => (live ? ' ' : '\u200b').repeat(8);
const written = () => typing.value.replace(/\u200b/g, '');
let typed = ''; // what the box held last time

function hint() {
  $('hint').hidden = live || !!written();
}

function reset() {
  typing.value = pad();
  typed = live ? pad() : '';
  typing.setSelectionRange(typing.value.length, typing.value.length);
  hint();
}

function showMods() {
  document.querySelectorAll('[data-mod]').forEach((b) => b.classList.toggle('on', mods.has(b.dataset.mod)));
}

function key(k, extra = []) {
  send({ t: 'key', k, mods: [...new Set([...mods, ...extra])] });
  mods.clear();
  showMods();
}

/** A sticky Ctrl/Alt/... plus a typed letter is a shortcut, not text. */
const isShortcut = (s) => mods.size > 0 && /^[a-z0-9 ]$/i.test(s);
const shortcut = (s) => key(s === ' ' ? 'Space' : s.toUpperCase());

function sendText(text) {
  text.split('\n').forEach((line, i) => {
    if (i) send({ t: 'key', k: 'Enter', mods: ['shift'] }); // a new line, without sending the message
    for (let j = 0; j < line.length; j += 512) send({ t: 'text', s: line.slice(j, j + 512) });
  });
}

/** Types what's waiting in the box into the PC. False if there was nothing. */
function flush() {
  if (live || !written()) return false;
  sendText(written());
  reset();
  return true;
}

// Terminals take an Enter that arrives on the heels of text as part of a paste, so leave a gap.
const afterText = (fn) => (flush() ? setTimeout(fn, 150) : fn());
const submit = () => afterText(() => key('Enter'));

/** A button on the key rows. Anything waiting in the box goes to the PC first. */
function press(k, extra) {
  if (k === 'Backspace' && !live && written() && !mods.size) {
    const end = typing.selectionEnd;
    const start = typing.selectionStart === end ? end - 1 : typing.selectionStart;
    typing.setRangeText('', start, end, 'end');
    if (!written()) reset(); else typed = written();
    return;
  }
  afterText(() => key(k, extra));
}

typing.addEventListener('input', () => {
  if (live) return inputLive();
  const now = written();
  if (!typed && !now) {
    for (let i = typing.value.length; i < pad().length; i++) key('Backspace');
    return reset();
  }
  const added = typing.value[typing.selectionStart - 1] || '';
  if (now.length === typed.length + 1 && isShortcut(added)) {
    typing.setRangeText('', typing.selectionStart - 1, typing.selectionStart, 'end');
    flush();
    return shortcut(added);
  }
  if (!now) return reset();
  typed = now;
  hint();
});

// Phone keyboards rewrite words as you type (suggestions, autocorrect), so send the difference.
function inputLive() {
  const now = typing.value;
  let same = 0;
  while (same < now.length && same < typed.length && now[same] === typed[same]) same++;
  for (let i = same; i < typed.length; i++) key('Backspace');
  const added = now.slice(same);
  typed = now;
  if (added) {
    if (isShortcut(added)) shortcut(added);
    else send({ t: 'text', s: added.slice(0, 512) });
  }
  if (now.length < 2 || now.length > 200) reset();
}

// The phone keyboard's Enter sends the box.
typing.addEventListener('keydown', (e) => {
  if (live || e.key !== 'Enter') return;
  e.preventDefault();
  submit();
});
typing.addEventListener('beforeinput', (e) => {
  if (live || e.inputType !== 'insertLineBreak') return;
  e.preventDefault();
  submit();
});

// Buttons must not take focus from the text box, or the keyboard would close.
document.querySelectorAll('button').forEach((b) => b.addEventListener('mousedown', (e) => e.preventDefault()));

document.querySelectorAll('[data-key]').forEach((b) => b.addEventListener('click', () => press(b.dataset.key)));
document.querySelectorAll('[data-combo]').forEach((b) => b.addEventListener('click', () => {
  const [mod, k] = b.dataset.combo.split(' ');
  press(k, [mod]);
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
$('insert').addEventListener('click', flush); // type it, but leave Enter to me
$('send').addEventListener('click', submit);
$('live').addEventListener('click', () => {
  flush();
  live = !live;
  $('live').classList.toggle('on', live);
  $('compose').classList.toggle('live', live);
  reset();
  typing.focus();
});

function setKeys(open) {
  const was = !$('keys').hidden;
  $('keys').hidden = $('compose').hidden = !open;
  $('kbd').classList.toggle('on', open);
  document.body.classList.toggle('typing', open);
  if (open) {
    // an unsent draft is still in the box if the keyboard was closed on it
    if (live || !written()) reset();
    typing.focus();
    if (!was) focusSpot();
    return;
  }
  typing.blur();
  mods.clear();
  showMods();
  follow = false;
  if (before) ({ zoom, panX, panY } = before);
  before = null;
  requestAnimationFrame(place);
}

$('kbd').addEventListener('click', () => {
  auto = false;
  setKeys($('keys').hidden);
});

/** The PC says whether that tap left it pointing at a text field. */
function onField(on) {
  if (Date.now() - tapped > 2000) return;
  if (!on) {
    if (auto && !written()) setKeys(false);
    return;
  }
  if ($('keys').hidden) {
    auto = true;
    setKeys(true);
  }
  focusSpot();
  window.Win95Pc.keyboard?.();
}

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
