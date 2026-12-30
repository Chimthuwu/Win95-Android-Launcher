// Pure rules of the phone -> PC remote control: pairing codes, message authentication, and turning
// the phone's input messages into commands for input.ps1. No Electron in here, so `node --test` runs it.
//
// The WebRTC stream and input channel are encrypted by DTLS. The offer/answer that sets them up go
// over plain TCP, so each carries an HMAC keyed by the pairing code: nobody on the Wi-Fi can swap in
// their own DTLS fingerprint. The code is long (16 characters, ~79 bits) so a captured HMAC can't be
// brute-forced.
const crypto = require('crypto');

const PORT = 8195;
const DISCOVERY = 'WIN95-PC?1';
const ALPHABET = 'ABCDEFGHJKMNPQRSTUVWXYZ23456789'; // no 0/O, 1/I/L
const CODE_LENGTH = 16;

function newCode() {
  let s = '';
  for (let i = 0; i < CODE_LENGTH; i++) s += ALPHABET[crypto.randomInt(ALPHABET.length)];
  return s;
}

/** "abcd-efgh ..." as typed -> the key both sides use. */
const normalizeCode = (code) => String(code).toUpperCase().replace(/[^A-Z0-9]/g, '');
const formatCode = (code) => normalizeCode(code).replace(/(.{4})(?=.)/g, '$1-');

function mac(code, kind, nonce, sdp) {
  return crypto.createHmac('sha256', normalizeCode(code)).update(`${kind}\n${nonce}\n${sdp}`, 'utf8').digest('hex');
}

function sameMac(a, b) {
  const x = Buffer.from(String(a));
  const y = Buffer.from(String(b));
  return x.length === y.length && crypto.timingSafeEqual(x, y);
}

// "link": the phone says how to reach its editor bridge, {port, token}. The token is a password, so
// it travels encrypted (AES-256-GCM, key from the pairing code): iv(12) + data + tag(16), as hex.
const boxKey = (code) => crypto.createHash('sha256').update('win95-link\n' + normalizeCode(code)).digest();

function seal(code, value) {
  const iv = crypto.randomBytes(12);
  const c = crypto.createCipheriv('aes-256-gcm', boxKey(code), iv);
  const data = Buffer.concat([c.update(JSON.stringify(value), 'utf8'), c.final()]);
  return Buffer.concat([iv, data, c.getAuthTag()]).toString('hex');
}

function unseal(code, box) {
  const all = Buffer.from(box, 'hex');
  const d = crypto.createDecipheriv('aes-256-gcm', boxKey(code), all.subarray(0, 12));
  d.setAuthTag(all.subarray(all.length - 16));
  return JSON.parse(Buffer.concat([d.update(all.subarray(12, all.length - 16)), d.final()]).toString('utf8'));
}

/** What the PC app's QR code holds: everything the phone needs to connect (PcLink.parseInvite). */
function pairLink({ host, port, code, name }) {
  const fields = { host, port, code: normalizeCode(code), name };
  return 'win95pc://pair?' + Object.entries(fields).map(([k, v]) => `${k}=${encodeURIComponent(v)}`).join('&');
}

/** Only home-network addresses: never the internet, never VPN (100.64/10) ranges. */
function isLanAddress(ip) {
  const v4 = String(ip).replace(/^::ffff:/, '');
  return /^(10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.|169\.254\.|127\.)/.test(v4);
}

// ---------------------------------------------------------------- input

const VK = {
  Backspace: 8, Tab: 9, Enter: 13, Escape: 27, Space: 32, PageUp: 33, PageDown: 34, End: 35, Home: 36,
  ArrowLeft: 37, ArrowUp: 38, ArrowRight: 39, ArrowDown: 40, Insert: 45, Delete: 46, Win: 91,
  VolumeMute: 173, VolumeDown: 174, VolumeUp: 175, MediaNext: 176, MediaPrev: 177, MediaStop: 178, MediaPlayPause: 179,
};
for (let i = 0; i < 10; i++) VK['Numpad' + i] = 96 + i;
for (let i = 0; i < 26; i++) VK[String.fromCharCode(65 + i)] = 65 + i;
for (let i = 0; i < 10; i++) VK[String(i)] = 48 + i;
for (let i = 1; i <= 12; i++) VK['F' + i] = 111 + i;

const MODS = { ctrl: 17, alt: 18, shift: 16, win: 91 };
const BUTTONS = ['left', 'right', 'middle'];

const has = (o, k) => Object.prototype.hasOwnProperty.call(o, k);
const unit = (n) => typeof n === 'number' && n >= 0 && n <= 1;
const absolute = (m, a) => `M ${Math.round((a.x + m.x * a.w) * 65535)} ${Math.round((a.y + m.y * a.h) * 65535)}`;
const EVERYWHERE = { x: 0, y: 0, w: 1, h: 1 };

/**
 * Where one monitor sits on the whole desktop, as fractions of it, from pixel rectangles
 * {x, y, width, height}. The phone's 0..1 covers that monitor from its first pixel to its last.
 */
function area(one, all) {
  const left = Math.min(...all.map((r) => r.x));
  const top = Math.min(...all.map((r) => r.y));
  const width = Math.max(...all.map((r) => r.x + r.width)) - left - 1;
  const height = Math.max(...all.map((r) => r.y + r.height)) - top - 1;
  return { x: (one.x - left) / width, y: (one.y - top) / height, w: (one.width - 1) / width, h: (one.height - 1) / height };
}
const notch = (n) => (Number.isFinite(n) ? Math.max(-1200, Math.min(1200, Math.round(n))) : 0);

/** One message from the phone -> lines for input.ps1, on the monitor [on] (see area). Anything unexpected gives no lines. */
function commands(msg, on = EVERYWHERE) {
  if (!msg || typeof msg !== 'object') return [];
  switch (msg.t) {
    case 'move':
      return unit(msg.x) && unit(msg.y) ? [absolute(msg, on)] : [];
    case 'down':
    case 'up': {
      if (!BUTTONS.includes(msg.b)) return [];
      const button = `B ${msg.b} ${msg.t === 'down' ? 1 : 0}`;
      return unit(msg.x) && unit(msg.y) ? [absolute(msg, on), button] : [button];
    }
    case 'wheel': {
      const dx = notch(msg.dx);
      const dy = notch(msg.dy);
      return dx || dy ? [`W ${dx} ${dy}`] : [];
    }
    case 'text': {
      if (typeof msg.s !== 'string' || !msg.s || msg.s.length > 512) return [];
      return [`T ${Buffer.from(msg.s, 'utf16le').toString('base64')}`];
    }
    case 'key': {
      if (typeof msg.k !== 'string' || !has(VK, msg.k)) return [];
      const mods = Array.isArray(msg.mods) ? [...new Set(msg.mods)].filter((m) => has(MODS, m)) : [];
      const down = mods.map((m) => `K ${MODS[m]} 1`);
      const up = mods.map((m) => `K ${MODS[m]} 0`).reverse();
      return [...down, `K ${VK[msg.k]} 1`, `K ${VK[msg.k]} 0`, ...up];
    }
    case 'minimize':
      return ['N'];
    default:
      return [];
  }
}

// ---------------------------------------------------------------- media (media.ps1)

const MEDIA = ['toggle', 'next', 'prev', 'stop'];
const base64 = (s) => Buffer.from(s, 'utf8').toString('base64');
const named = (s) => typeof s === 'string' && s.length > 0 && s.length <= 260;

/** A media, app-volume or audio-device message from the phone -> lines for media.ps1. Anything unexpected gives no lines. */
function mediaCommands(msg) {
  if (!msg || typeof msg !== 'object') return [];
  if (msg.t === 'media') {
    const id = named(msg.id) ? base64(msg.id) : '-';
    if (msg.a === 'seek' && Number.isFinite(msg.by)) return [`T seek ${id} ${Math.max(-600000, Math.min(600000, Math.round(msg.by)))}`];
    return MEDIA.includes(msg.a) ? [`T ${msg.a} ${id}`] : [];
  }
  if (msg.t === 'audio') return msg.a === 'set' && named(msg.id) ? [`D ${base64(msg.id)}`] : [];
  if (msg.t === 'appvol' && named(msg.app)) {
    if (msg.a === 'set' && Number.isFinite(msg.v)) return [`V ${base64(msg.app)} ${Math.max(0, Math.min(100, Math.round(msg.v)))}`];
    if (msg.a === 'mute' && typeof msg.on === 'boolean') return [`U ${base64(msg.app)} ${msg.on ? 1 : 0}`];
  }
  return [];
}

// Windows names a player by its app id; the volume mixer only knows process names.
const ALIASES = { '308046b0af4a39cb': 'firefox', 'microsoft.zunemusic': 'microsoft.media.player' };

/** Which of the mixer's [apps] ({name}) is the player with this app id, or null. */
function appOf(id, apps) {
  if (!id) return null;
  let key = String(id).split('!').pop().split('\\').pop().toLowerCase().replace(/\.exe$/, '');
  const family = String(id).split('_')[0].toLowerCase();
  key = ALIASES[key] || ALIASES[family] || key;
  // By file name, then by product name: Helium's file is chrome.exe, but Windows calls the player "Helium.<something>".
  const names = apps.flatMap((a) => [a.name, a.label].filter(Boolean).map((n) => [a.name, n.toLowerCase()]));
  const hit = names.find(([, n]) => n === key || key.startsWith(`${n}.`))
    || names.find(([, n]) => n.length > 3 && (key.includes(n) || n.includes(key)))
    // Firefox and its relatives (Waterfox...) go by a number made from where they are installed.
    || (/^[0-9a-f]{16}$/.test(key) && names.find(([, n]) => ['firefox', 'waterfox', 'librewolf', 'zen'].includes(n)));
  return hit ? hit[0] : null;
}

/** The address a {t:'youtube', q} message asks for, always on youtube.com; null for anything else. */
function youtubeUrl(msg) {
  if (!msg || msg.t !== 'youtube' || typeof msg.q !== 'string' || msg.q.length > 200) return null;
  const q = msg.q.trim();
  return q ? `https://www.youtube.com/results?search_query=${encodeURIComponent(q)}` : 'https://www.youtube.com/';
}

module.exports = { youtubeUrl, mediaCommands, appOf, PORT, DISCOVERY, newCode, normalizeCode, formatCode, pairLink, mac, sameMac, seal, unseal, isLanAddress, commands, area };
