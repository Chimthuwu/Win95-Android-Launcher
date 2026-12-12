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
};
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

module.exports = { PORT, DISCOVERY, newCode, normalizeCode, formatCode, pairLink, mac, sameMac, seal, unseal, isLanAddress, commands, area };
