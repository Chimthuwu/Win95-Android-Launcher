#!/usr/bin/env node
/*
 * A fake phone, for developing the desktop editor without a device.
 *
 *   npm install            (once)
 *   npm run mock           (listens on :8095, pairing code TEST-CODE)
 *   npm start              (then connect to 127.0.0.1:8095)
 *
 * Speaks the same protocol as the real launcher (see ../README.md).
 */
'use strict';

const { WebSocketServer } = require('ws');
const zlib = require('zlib');
const http = require('http');
const fs = require('fs');
const path = require('path');

const PORT = Number(process.argv[2] || 8095);
const TOKEN = 'TEST-CODE';

// ---------- tiny PNG writer so we can hand out icons ----------
const crcTable = new Int32Array(256).map((_, n) => {
  let c = n;
  for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1;
  return c;
});
function crc32(buf) {
  let c = -1;
  for (const b of buf) c = crcTable[(c ^ b) & 0xff] ^ (c >>> 8);
  return (c ^ -1) >>> 0;
}
function chunk(type, data) {
  const len = Buffer.alloc(4); len.writeUInt32BE(data.length);
  const td = Buffer.concat([Buffer.from(type), data]);
  const crc = Buffer.alloc(4); crc.writeUInt32BE(crc32(td));
  return Buffer.concat([len, td, crc]);
}
function png(w, h, px) {
  const stride = w * 4 + 1;
  const raw = Buffer.alloc(stride * h);
  for (let y = 0; y < h; y++) {
    for (let x = 0; x < w; x++) {
      const [r, g, b, a] = px(x, y);
      raw.set([r, g, b, a], y * stride + 1 + x * 4);
    }
  }
  const ihdr = Buffer.alloc(13);
  ihdr.writeUInt32BE(w, 0); ihdr.writeUInt32BE(h, 4); ihdr[8] = 8; ihdr[9] = 6;
  return Buffer.concat([
    Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]),
    chunk('IHDR', ihdr), chunk('IDAT', zlib.deflateSync(raw)), chunk('IEND', Buffer.alloc(0)),
  ]);
}
function hsl(hue, s, l) {
  const a = s * Math.min(l, 1 - l);
  const f = (n) => { const k = (n + hue / 30) % 12; return l - a * Math.max(-1, Math.min(k - 3, 9 - k, 1)); };
  return [f(0) * 255, f(8) * 255, f(4) * 255].map(Math.round);
}
function appIcon(seed) {
  const [r, g, b] = hsl((seed * 47) % 360, 0.6, 0.5);
  const [r2, g2, b2] = hsl((seed * 47 + 40) % 360, 0.7, 0.75);
  return png(24, 24, (x, y) => {
    const dx = x - 11.5, dy = y - 11.5;
    if (Math.abs(dx) > 10.5 || Math.abs(dy) > 10.5) return [0, 0, 0, 0];
    if (Math.hypot(dx, dy) < 5) return [r2, g2, b2, 255];
    return [r, g, b, 255];
  });
}
function sysIcon(kind) {
  const col = { computer: [0, 128, 128], folder: [255, 255, 0], bin: [192, 192, 192] }[kind];
  return png(16, 16, (x, y) => (x < 1 || y < 2 || x > 14 || y > 13 ? [0, 0, 0, 0] : x === 1 || y === 2 || x === 14 || y === 13 ? [0, 0, 0, 255] : [...col, 255]));
}

// ---------- fake device state ----------
const APP_NAMES = ['Calculator', 'Calendar', 'Camera', 'Chrome', 'Clock', 'Contacts', 'Files', 'Gallery', 'Gmail', 'Maps',
  'Messages', 'Music', 'Notes', 'Phone', 'Photos', 'Play Store', 'Settings', 'Spotify', 'Weather', 'YouTube'];
const items = [
  { id: 'sys:computer', label: 'My Computer', kind: 'sys', icon: sysIcon('computer').toString('base64') },
  { id: 'sys:docs', label: 'My Documents', kind: 'sys', icon: sysIcon('folder').toString('base64') },
  { id: 'sys:bin', label: 'Recycle Bin', kind: 'sys', icon: sysIcon('bin').toString('base64') },
  ...APP_NAMES.map((n, i) => ({ id: `app:com.example.${n.toLowerCase().replace(/\W/g, '')}/.Main`, label: n, kind: 'app', icon: appIcon(i).toString('base64') })),
];
const known = new Set(items.map((i) => i.id));

const layout = { type: 'layout', desktopW: 392, desktopH: 720, top: 36, nav: 16, padX: 28, cellW: 84, cellH: 100, taskbar: 50, cols: 4, rows: 6 };

let config = {
  v: 1,
  theme: { wallpaper: '#008080', titleStart: '#000080', titleEnd: '#1084D0', label: '#FFFFFF', highlight: '#000080' },
  desktop: [
    { id: 'sys:computer', col: 0, row: 0 }, { id: 'sys:docs', col: 0, row: 1 }, { id: 'sys:bin', col: 0, row: 2 },
    { id: items[3].id, col: 1, row: 0 }, { id: items[5].id, col: 2, row: 0 }, { id: items[7].id, col: 3, row: 0 },
  ],
  labels: {},
  icons: {},
};

/** Roughly what the phone does with a pushed config: sanitise, drop unknown ids, keep icons on the grid. */
function normalise(c) {
  const out = { v: 1, theme: { ...config.theme, ...(c.theme || {}) }, desktop: [], labels: {}, icons: {} };
  const taken = new Set();
  const seen = new Set();
  for (const s of c.desktop || []) {
    if (!known.has(s.id) || seen.has(s.id)) continue;
    seen.add(s.id);
    let { col, row } = s;
    if (col < 0 || col >= layout.cols || row < 0 || row >= layout.rows || taken.has(col + ',' + row)) {
      outer: for (let cc = 0; cc < layout.cols; cc++) for (let rr = 0; rr < layout.rows; rr++) {
        if (!taken.has(cc + ',' + rr)) { col = cc; row = rr; break outer; }
      }
    }
    taken.add(col + ',' + row);
    out.desktop.push({ id: s.id, col, row });
  }
  for (const [k, v] of Object.entries(c.labels || {})) if (v) out.labels[k] = String(v).slice(0, 60);
  for (const [k, v] of Object.entries(c.icons || {})) if (v && v.length < 120000) out.icons[k] = v;
  return out;
}

// ---------- launcher state, for the remote-control messages ----------
const TITLES = {
  myComputer: 'My Computer', programs: 'My Computer', documents: 'Exploring', find: 'Find: Programs', run: 'Run',
  shutDownDialog: 'Shut Down Windows', display: 'Display Properties', icons: 'Icons', lockScreen: 'Lock Screen Properties',
  network: 'Network', windowsUpdate: 'Windows Update', about: 'About Windows', help: 'Windows Help', dateTime: 'Date/Time Properties',
  recycleBin: 'Recycle Bin',
};
const SYS_WINDOWS = { 'sys:computer': 'My Computer', 'sys:docs': 'Exploring', 'sys:bin': 'Recycle Bin' };
let screen = 'Desktop';
let startOpen = false;
let visible = true;
let nextWin = 1;
let windows = []; // bottom to top: {id, title, minimized}

function stateMsg() {
  const top = [...windows].reverse().find((w) => !w.minimized);
  return JSON.stringify({
    type: 'state', screen, visible, startOpen,
    windows: windows.map((w) => ({ id: w.id, kind: 'Mock', title: w.title, minimized: w.minimized, focused: !!top && top.id === w.id })),
  });
}
function openWin(title) {
  startOpen = false;
  const i = windows.findIndex((w) => w.title === title);
  if (i >= 0) windows.push({ ...windows.splice(i, 1)[0], minimized: false });
  else windows.push({ id: nextWin++, title, minimized: false });
}
function front(id) {
  const i = windows.findIndex((w) => w.id === id);
  if (i >= 0) windows.push({ ...windows.splice(i, 1)[0], minimized: false });
}
function doAction(m) {
  const top = [...windows].reverse().find((w) => !w.minimized);
  switch (m.name) {
    case 'start': startOpen = !startOpen; break;
    case 'closeMenus': startOpen = false; break;
    case 'open': if (SYS_WINDOWS[m.id]) openWin(SYS_WINDOWS[m.id]); else { startOpen = false; visible = false; console.log('launch', m.id); } break;
    case 'winToggle': {
      const w = windows.find((x) => x.id === m.win);
      if (!w) break;
      if (w.minimized || !top || top.id !== w.id) front(w.id); else w.minimized = true;
      break;
    }
    case 'winFront': front(m.win); break;
    case 'winMinimize': windows.forEach((w) => { if (w.id === m.win) w.minimized = true; }); break;
    case 'winClose': windows = windows.filter((w) => w.id !== m.win); break;
    case 'shutDown': windows = []; startOpen = false; screen = 'SafeToTurnOff'; break;
    case 'dos': windows = []; startOpen = false; screen = 'Dos'; break;
    case 'restart': case 'wake': screen = 'Desktop'; break;
    case 'home': startOpen = false; visible = true; break;
    case 'back': if (startOpen) startOpen = false; else if (top) windows = windows.filter((w) => w !== top); break;
    default:
      if (TITLES[m.name]) openWin(TITLES[m.name]);
      else console.log('action', m.name, m.id || '');
  }
}

/** A rough picture of the launcher screen, for the live view. */
function frame() {
  const W = 270, H = 600, TB = 30;
  const wall = [0, 128, 128];
  const open = windows.filter((w) => !w.minimized);
  return png(W, H, (x, y) => {
    if (y >= H - TB) return y === H - TB ? [255, 255, 255, 255] : (x < 60 && y > H - TB + 4 && y < H - 4) ? (startOpen ? [160, 160, 160, 255] : [210, 210, 210, 255]) : [192, 192, 192, 255];
    if (startOpen && x < 150 && y > H - TB - 260) return x < 18 ? [0, 0, 128, 255] : [192, 192, 192, 255];
    for (let i = open.length - 1; i >= 0; i--) {
      const ox = 20 + i * 14, oy = 60 + i * 24;
      if (x >= ox && x < ox + 220 && y >= oy && y < oy + 200) return y < oy + 18 ? [0, 0, 128, 255] : [192, 192, 192, 255];
    }
    return [...wall, 255];
  }).toString('base64');
}

// Serve the editor from ../../web like the real phone does, so http://127.0.0.1:PORT/ works in a browser.
const WEB = path.join(__dirname, '..', '..', 'web');
const TYPES = { '.html': 'text/html; charset=utf-8', '.js': 'text/javascript; charset=utf-8', '.css': 'text/css; charset=utf-8' };
const httpServer = http.createServer((req, res) => {
  const name = req.url.split('?')[0] === '/' ? 'index.html' : req.url.split('?')[0].slice(1);
  const ext = path.extname(name);
  if (!TYPES[ext] || name.includes('..') || name.includes('/')) { res.writeHead(404); return res.end('Not found'); }
  fs.readFile(path.join(WEB, name), (err, data) => {
    if (err) { res.writeHead(404); return res.end('Not found'); }
    res.writeHead(200, { 'Content-Type': TYPES[ext], 'Cache-Control': 'no-cache' });
    res.end(data);
  });
});
httpServer.listen(PORT);
const wss = new WebSocketServer({ server: httpServer });
const authed = new Set();
const sendCfg = (sock) => sock.send(JSON.stringify({ type: 'config', config }));

wss.on('connection', (sock, req) => {
  console.log('client connected from', req.socket.remoteAddress);
  const timer = setTimeout(() => sock.close(), 8000);
  sock.on('message', (data) => {
    let m;
    try { m = JSON.parse(data.toString()); } catch { return sock.close(); }
    if (!authed.has(sock)) {
      if (m.type !== 'hello') return sock.close();
      if (String(m.token).replace(/\W/g, '').toUpperCase() !== TOKEN.replace(/\W/g, '')) {
        sock.send(JSON.stringify({ type: 'error', message: 'Wrong pairing code.' }));
        return sock.close();
      }
      clearTimeout(timer);
      authed.add(sock);
      sock.send(JSON.stringify({ type: 'welcome', protocol: 1, app: 'win95-launcher', version: 'mock', device: { name: 'Mock Phone', sdk: 34 }, features: ['state', 'actions', 'screen'] }));
      sock.send(JSON.stringify(layout));
      sock.send(JSON.stringify({ type: 'items', items }));
      sendCfg(sock);
      sock.send(stateMsg());
      return;
    }
    switch (m.type) {
      case 'setConfig':
        config = normalise(m.config || {});
        authed.forEach(sendCfg);
        break;
      case 'getConfig': sendCfg(sock); break;
      case 'getItems': sock.send(JSON.stringify({ type: 'items', items })); break;
      case 'launch': doAction({ name: 'open', id: m.id }); authed.forEach((s) => s.send(stateMsg())); break;
      case 'getState': sock.send(stateMsg()); break;
      case 'action': doAction(m); authed.forEach((s) => s.send(stateMsg())); break;
      case 'frame': sock.send(JSON.stringify(visible ? { type: 'frame', w: 270, h: 600, png: frame() } : { type: 'frame', off: true })); break;
      case 'touch':
        console.log('touch', m.action, m.x.toFixed(2), m.y.toFixed(2));
        if (m.action === 'up' && m.y > 0.95 && m.x < 0.22) { startOpen = !startOpen; authed.forEach((s) => s.send(stateMsg())); }
        break;
      case 'scroll': console.log('scroll', m.dy.toFixed(2)); break;
      case 'type': console.log('type', JSON.stringify(m.text)); break;
      case 'key': console.log('key', m.key); break;
      case 'ping': sock.send('{"type":"pong"}'); break;
    }
  });
  sock.on('close', () => { authed.delete(sock); clearTimeout(timer); });
});

console.log(`Mock phone on ws://127.0.0.1:${PORT}  (pairing code ${TOKEN})`);
console.log(`Browser editor: http://127.0.0.1:${PORT}/`);
