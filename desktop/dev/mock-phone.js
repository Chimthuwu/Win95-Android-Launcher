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
const os = require('os');
const path = require('path');
const crypto = require('crypto');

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
  const col = { computer: [0, 128, 128], folder: [255, 255, 0], bin: [192, 192, 192], briefcase: [128, 64, 0] }[kind];
  return png(16, 16, (x, y) => (x < 1 || y < 2 || x > 14 || y > 13 ? [0, 0, 0, 0] : x === 1 || y === 2 || x === 14 || y === 13 ? [0, 0, 0, 255] : [...col, 255]));
}

// ---------- fake device state ----------
const APP_NAMES = ['Calculator', 'Calendar', 'Camera', 'Chrome', 'Clock', 'Contacts', 'Files', 'Gallery', 'Gmail', 'Maps',
  'Messages', 'Music', 'Notes', 'Phone', 'Photos', 'Play Store', 'Settings', 'Spotify', 'Weather', 'YouTube'];
const items = [
  { id: 'sys:computer', label: 'My Computer', kind: 'sys', icon: sysIcon('computer').toString('base64') },
  { id: 'sys:docs', label: 'My Documents', kind: 'sys', icon: sysIcon('folder').toString('base64') },
  { id: 'sys:briefcase', label: 'My Briefcase', kind: 'sys', icon: sysIcon('briefcase').toString('base64') },
  { id: 'sys:bin', label: 'Recycle Bin', kind: 'sys', icon: sysIcon('bin').toString('base64') },
  ...APP_NAMES.map((n, i) => ({ id: `app:com.example.${n.toLowerCase().replace(/\W/g, '')}/.Main`, label: n, kind: 'app', icon: appIcon(i).toString('base64') })),
];
const known = new Set(items.map((i) => i.id));

const layout = { type: 'layout', desktopW: 392, desktopH: 720, top: 36, nav: 16, padX: 28, cellW: 84, cellH: 100, taskbar: 50, cols: 4, rows: 6 };

let config = {
  v: 1,
  theme: { wallpaper: '#008080', titleStart: '#000080', titleEnd: '#1084D0', label: '#FFFFFF', highlight: '#000080' },
  desktop: [
    { id: 'sys:computer', col: 0, row: 0 }, { id: 'sys:docs', col: 0, row: 1 }, { id: 'sys:briefcase', col: 0, row: 2 }, { id: 'sys:bin', col: 0, row: 3 },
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

// Serve the editor from ../../web like the real phone does, so http://127.0.0.1:PORT/ works in a browser.
// The allowlist mirrors Bridge.kt's STATIC_FILES exactly (exact names only).
const WEB = path.join(__dirname, '..', '..', 'web');
const STATIC_FILES = {
  'index.html': 'text/html; charset=utf-8',
  'app.js': 'text/javascript; charset=utf-8',
  'style.css': 'text/css; charset=utf-8',
  'vendor/qrcode.js': 'text/javascript; charset=utf-8',
  'favicon.png': 'image/png',
  'icons/folder.png': 'image/png',
  'icons/drive.png': 'image/png',
  'icons/file_image.png': 'image/png',
  'icons/file_video.png': 'image/png',
  'icons/file_audio.png': 'image/png',
  'icons/file_text.png': 'image/png',
  'icons/file_zip.png': 'image/png',
  'icons/file_apk.png': 'image/png',
  'icons/file_blank.png': 'image/png',
};
const httpServer = http.createServer((req, res) => {
  const name = req.url.split('?')[0] === '/' ? 'index.html' : req.url.split('?')[0].slice(1);
  const type = STATIC_FILES[name];
  if (!type) { res.writeHead(404); return res.end('Not found'); }
  fs.readFile(path.join(WEB, name), (err, data) => {
    if (err) { res.writeHead(404); return res.end('Not found'); }
    res.writeHead(200, { 'Content-Type': type, 'Cache-Control': 'no-cache' });
    res.end(data);
  });
});

// ---------- fake phone storage (fs.* over a temp folder, phone semantics where it matters) ----------
const STORAGE = path.join(os.tmpdir(), 'win95-mock-storage');
fs.mkdirSync(path.join(STORAGE, 'Documents', 'My Briefcase'), { recursive: true });
const seedFile = path.join(STORAGE, 'Documents', 'My Briefcase', 'readme.txt');
if (!fs.existsSync(seedFile)) fs.writeFileSync(seedFile, 'This is the mock phone\'s briefcase.\n');
const BRIEFCASE_PREFIX = 'Documents/My Briefcase';
function fsResolve(rel, briefcase) {
  const rootAbs = path.resolve(STORAGE);
  const clean = String(rel || '').replace(/\\/g, '/').replace(/^\/+|\/+$/g, '');
  const abs = clean ? path.resolve(rootAbs, clean) : rootAbs;
  if (abs !== rootAbs && !abs.startsWith(rootAbs + path.sep)) throw new Error("That path is outside the phone's storage.");
  if (briefcase) {
    const bc = path.resolve(rootAbs, BRIEFCASE_PREFIX);
    if (abs !== bc && !abs.startsWith(bc + path.sep)) throw new Error('My Briefcase sync may only touch the My Briefcase folder.');
  }
  return abs;
}
const relOf = (abs) => path.relative(STORAGE, abs).split(path.sep).join('/');
const isStaging = (name) => name.endsWith('.briefcase-part') || name.endsWith('.briefcase-backup');
function freeName(target) {
  if (!fs.existsSync(target)) return target;
  const dot = target.lastIndexOf('.');
  const stem = dot > target.lastIndexOf(path.sep) + 1 ? target.slice(0, dot) : target;
  const ext = dot > target.lastIndexOf(path.sep) + 1 ? target.slice(dot) : '';
  for (let n = 2; ; n++) { const c = `${stem} (${n})${ext}`; if (!fs.existsSync(c)) return c; }
}
function handleFs(m, reply) {
  const briefcase = !!m.briefcase;
  const rel = String(m.path || '');
  switch (m.type) {
    case 'fs.list': {
      const dir = fsResolve(rel, briefcase);
      if (!fs.statSync(dir).isDirectory()) throw new Error('That folder no longer exists.');
      const entries = fs.readdirSync(dir)
        .filter((n) => !n.startsWith('.') && !isStaging(n))
        .sort()
        .map((n) => { const st = fs.statSync(path.join(dir, n)); return { name: n, dir: st.isDirectory(), size: st.isDirectory() ? 0 : st.size, mtime: Math.round(st.mtimeMs) }; });
      reply({ type: 'fs.list', path: relOf(dir), entries });
      break;
    }
    case 'fs.read': {
      const abs = fsResolve(rel, briefcase);
      const buf = fs.readFileSync(abs);
      const offset = Math.min(Math.max(0, m.offset || 0), buf.length);
      const chunk = buf.subarray(offset, offset + 256 * 1024);
      reply({ type: 'fs.data', offset, size: buf.length, mtime: Math.round(fs.statSync(abs).mtimeMs), data: chunk.toString('base64'), eof: offset + chunk.length >= buf.length });
      break;
    }
    case 'fs.write': {
      if (m.replace && !briefcase) throw new Error('replace is only for briefcase sync.');
      const target = fsResolve(rel, briefcase);
      const dir = path.dirname(target);
      if (!fs.statSync(dir).isDirectory()) throw new Error('The folder no longer exists.');
      const part = target + (briefcase ? '.briefcase-part' : '.part');
      const bytes = Buffer.from(m.data || '', 'base64');
      if ((m.offset || 0) === 0) fs.rmSync(part, { force: true });
      else if (fs.existsSync(part) && fs.statSync(part).size !== m.offset) throw new Error('The upload got out of step. Try again.');
      fs.appendFileSync(part, bytes);
      const out = { type: 'fs.ok', offset: (m.offset || 0) + bytes.length };
      if (m.last) {
        let final = target;
        if (m.replace) {
          if (fs.existsSync(target) && fs.statSync(target).isDirectory()) throw new Error(`${path.basename(target)} is a folder.`);
          fs.rmSync(target, { force: true });
        } else {
          final = freeName(target);
        }
        fs.renameSync(part, final);
        out.path = relOf(final);
        if (briefcase) {
          const data = fs.readFileSync(final);
          out.size = data.length;
          out.mtime = Math.round(fs.statSync(final).mtimeMs);
          out.hash = crypto.createHash('sha256').update(data).digest('hex');
        }
      }
      reply(out);
      break;
    }
    case 'fs.mkdir': {
      const abs = fsResolve(rel, briefcase);
      if (fs.existsSync(abs)) {
        if (briefcase && fs.statSync(abs).isDirectory()) { reply({ type: 'fs.ok', path: relOf(abs) }); break; }
        throw new Error(`${path.basename(abs)} already exists.`);
      }
      fs.mkdirSync(abs, { recursive: true });
      reply({ type: 'fs.ok', path: relOf(abs) });
      break;
    }
    case 'fs.delete': {
      const abs = fsResolve(rel, briefcase);
      if (abs === path.resolve(STORAGE)) throw new Error("You can't delete the whole drive.");
      if (briefcase && abs === path.resolve(STORAGE, BRIEFCASE_PREFIX)) throw new Error("You can't delete My Briefcase itself.");
      if (!fs.existsSync(abs)) throw new Error('That file no longer exists.');
      fs.rmSync(abs, { recursive: true, force: true });
      reply({ type: 'fs.ok' });
      break;
    }
    case 'fs.scan': {
      const dir = fsResolve(rel, briefcase);
      if (!fs.existsSync(dir)) {
        if (!briefcase) throw new Error('That folder no longer exists.');
        fs.mkdirSync(dir, { recursive: true });
      }
      const entries = [];
      (function walk(d, prefix) {
        for (const n of fs.readdirSync(d).sort()) {
          if (n.startsWith('.') || isStaging(n)) continue;
          const abs = path.join(d, n);
          const r = prefix ? `${prefix}/${n}` : n;
          const st = fs.statSync(abs);
          if (st.isDirectory()) { entries.push({ path: r, dir: true, size: 0, mtime: Math.round(st.mtimeMs), hash: '' }); walk(abs, r); }
          else entries.push({ path: r, dir: false, size: st.size, mtime: Math.round(st.mtimeMs), hash: crypto.createHash('sha256').update(fs.readFileSync(abs)).digest('hex') });
        }
      })(dir, '');
      reply({ type: 'fs.scan', path: relOf(dir), entries, complete: true, errors: [] });
      break;
    }
    case 'fs.rename': {
      const from = fsResolve(rel, briefcase);
      const to = fsResolve(String(m.to || ''), briefcase);
      if (briefcase && from === path.resolve(STORAGE, BRIEFCASE_PREFIX)) throw new Error("You can't rename My Briefcase itself.");
      if (!fs.existsSync(from)) throw new Error('That file no longer exists.');
      if (fs.existsSync(to)) throw new Error(`${path.basename(to)} already exists.`);
      fs.renameSync(from, to);
      reply({ type: 'fs.ok', path: relOf(to) });
      break;
    }
    default:
      reply({ type: 'fs.error', message: 'Unknown request.' });
  }
}
httpServer.listen(PORT);
const wss = new WebSocketServer({ server: httpServer });
const authed = new Set();
const sendCfg = (sock) => sock.send(JSON.stringify({ type: 'config', config }));

wss.on('connection', (sock, req) => {
  console.log('client connected from', req.socket.remoteAddress);
  const timer = setTimeout(() => sock.close(), 8000);
  sock.on('message', (data) => {
    let m;
    try { m = JSON.parse(data.toString()); } catch {
      if (authed.has(sock)) return; // the real bridge keeps authenticated clients on bad JSON
      return sock.close();
    }
    if (!authed.has(sock)) {
      if (m.type !== 'hello') return sock.close();
      if (String(m.token).replace(/\W/g, '').toUpperCase() !== TOKEN.replace(/\W/g, '')) {
        sock.send(JSON.stringify({ type: 'error', message: 'Wrong pairing code.' }));
        return sock.close();
      }
      clearTimeout(timer);
      authed.add(sock);
      sock.send(JSON.stringify({ type: 'welcome', protocol: 1, app: 'win95-launcher', version: 'mock', device: { name: 'Mock Phone', sdk: 34 } }));
      sock.send(JSON.stringify(layout));
      sock.send(JSON.stringify({ type: 'items', items }));
      sendCfg(sock);
      return;
    }
    if (String(m.type).startsWith('fs.')) {
      const reply = (o) => sock.send(JSON.stringify({ ...o, req: m.req }));
      try { handleFs(m, reply); } catch (e) { reply({ type: 'fs.error', message: e.message }); }
      return;
    }
    switch (m.type) {
      case 'setConfig':
        config = normalise(m.config || {});
        authed.forEach(sendCfg);
        break;
      case 'getConfig': sendCfg(sock); break;
      case 'getItems': sock.send(JSON.stringify({ type: 'items', items })); break;
      case 'launch': console.log('launch', m.id); break;
      case 'ping': sock.send('{"type":"pong"}'); break;
    }
  });
  sock.on('close', () => { authed.delete(sock); clearTimeout(timer); });
});

console.log(`Mock phone on ws://127.0.0.1:${PORT}  (pairing code ${TOKEN})`);
console.log(`Browser editor: http://127.0.0.1:${PORT}/`);
