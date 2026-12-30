'use strict';

/*
 * Win95 Launcher Bridge — desktop editor.
 *
 * Talks JSON over a WebSocket to the launcher on the phone (see ../README.md for the protocol).
 * The phone is the source of truth: we edit a local copy of its config, push it (debounced), and
 * accept whatever the phone sends back.
 */

const $ = (sel, root = document) => root.querySelector(sel);

/** Tiny DOM builder. Text always goes through textContent, so phone-supplied names can't inject HTML. */
function h(tag, props = {}, ...kids) {
  const node = document.createElement(tag);
  for (const [k, v] of Object.entries(props)) {
    if (k === 'class') node.className = v;
    else if (k === 'text') node.textContent = v;
    else if (k.startsWith('on')) node.addEventListener(k.slice(2), v);
    else if (v === true) node.setAttribute(k, '');
    else if (v !== false && v != null) node.setAttribute(k, v);
  }
  for (const kid of kids.flat()) if (kid != null) node.append(kid);
  return node;
}

const COLOR_FIELDS = [
  ['wallpaper', 'Desktop'],
  ['titleStart', 'Title bar (left)'],
  ['titleEnd', 'Title bar (right)'],
  ['label', 'Icon labels'],
  ['highlight', 'Selection / menus'],
];

const PRESETS = [
  { name: 'Windows Standard', wallpaper: '#008080', titleStart: '#000080', titleEnd: '#1084D0', label: '#FFFFFF', highlight: '#000080' },
  { name: 'Hot Dog Stand', wallpaper: '#FF0000', titleStart: '#000000', titleEnd: '#000000', label: '#FFFF00', highlight: '#000000' },
  { name: 'Spruce', wallpaper: '#004040', titleStart: '#004040', titleEnd: '#40A080', label: '#FFFFFF', highlight: '#004040' },
  { name: 'Desert', wallpaper: '#C8A060', titleStart: '#804000', titleEnd: '#E0A040', label: '#000000', highlight: '#804000' },
  { name: 'Rose', wallpaper: '#B04070', titleStart: '#600030', titleEnd: '#E080A0', label: '#FFFFFF', highlight: '#600030' },
  { name: 'Lavender Dusk', wallpaper: '#403070', titleStart: '#402080', titleEnd: '#C080FF', label: '#FFFFFF', highlight: '#402080' },
  { name: 'High Contrast', wallpaper: '#000000', titleStart: '#000080', titleEnd: '#000080', label: '#FFFFFF', highlight: '#0000FF' },
  { name: 'Phosphor', wallpaper: '#001800', titleStart: '#004000', titleEnd: '#00A000', label: '#40FF40', highlight: '#006000' },
];

const DEFAULT_LAYOUT = { desktopW: 392, desktopH: 700, top: 30, nav: 16, padX: 28, cellW: 84, cellH: 100, taskbar: 50, cols: 4, rows: 6 };

const S = {
  welcome: null,
  layout: null,
  items: new Map(),
  config: null,
  selected: null,
  tab: 'desktop',
  scale: 1,
  lastEdit: 0,
  dragging: false,
  appFilter: '',
};

let ws = null;
let currentAddr = '';
let currentCode = '';
let wantConnected = false;
let everConnected = false;
let lastError = '';
let reconnectTimer = null;
let pingTimer = null;
let sendTimer = null;
let refetchTimer = null;

// ---------------------------------------------------------------------------------------------
// Connection
// ---------------------------------------------------------------------------------------------

function normalizeAddr(raw) {
  // Accept what the phone shows (http://...) as well as ws:// or a bare host:port, any case.
  let a = raw.trim().replace(/^[a-z]+:\/\//i, '').replace(/\/.*$/, '').toLowerCase();
  if (!a) return '';
  if (!a.includes(':')) a += ':8095';
  // A bare name (the one set on the phone under Network...) means <name>.local
  const [host, port] = a.split(':');
  if (!host.includes('.') && host !== 'localhost') a = host + '.local:' + port;
  // host:port with a plain host name or IPv4 address, e.g. 192.168.1.23:8095
  return /^[a-z0-9]([a-z0-9.-]*[a-z0-9])?:\d{1,5}$/.test(a) ? a : '';
}

function setConnectStatus(text, ok = false) {
  const el = $('#connectStatus');
  el.textContent = text;
  el.classList.toggle('ok', ok);
}

function show(screen) {
  $('#connect').classList.toggle('hidden', screen !== 'connect');
  $('#editor').classList.toggle('hidden', screen !== 'editor');
  if (screen === 'editor') fit();
}

function setLive(on) {
  $('#live').classList.toggle('on', on);
}

function connectFromForm() {
  clearTimeout(reconnectTimer); // a manual attempt supersedes any pending auto-reconnect
  const addr = normalizeAddr($('#addr').value);
  const code = $('#code').value.trim();
  if ($('#addr').value.trim() && !addr) {
    setConnectStatus('That address does not look right. Use what the phone shows, e.g. 192.168.1.23:8095.');
    return;
  }
  if (!addr || !code) {
    setConnectStatus('Enter the address and pairing code shown on the phone.');
    return;
  }
  localStorage.setItem('addr', addr);
  localStorage.setItem('code', code);
  // A secure (https) page, like windows-95.pages.dev, is not allowed to open the phone's plain ws://
  // connection. The phone serves this same editor over http, so continue there instead.
  if (location.protocol === 'https:') {
    setConnectStatus('Opening the editor on your phone… enter the pairing code there.', true);
    location.href = 'http://' + addr + '/';
    return;
  }
  wantConnected = true;
  everConnected = false;
  lastError = '';
  clearTimeout(reconnectTimer);
  if (ws) ws.close();
  ws = null;
  openSocket(addr, code);
}

/** Fresh session state for a new socket: nothing from a previous phone may leak into this one. */
function resetSessionState() {
  clearTimeout(sendTimer);
  clearTimeout(refetchTimer);
  S.welcome = null;
  S.layout = null;
  S.items = new Map();
  S.config = null;
  S.selected = null;
  S.lastEdit = 0;
  S.dragging = false;
  FS.path = '';
  FS.entries = [];
  FS.sel = null;
  FS.loaded = false;
  FS.dirtyRefresh = false;
}

function openSocket(addr, code) {
  resetSessionState();
  currentAddr = addr;
  currentCode = code;
  setConnectStatus('Connecting…', true);
  let sock;
  try {
    sock = new WebSocket('ws://' + addr);
  } catch (e) {
    setConnectStatus('That address does not look right.');
    wantConnected = false;
    return;
  }
  ws = sock;
  sock.onopen = () => sock.send(JSON.stringify({ type: 'hello', token: code, client: 'win95-desktop/0.1' }));
  sock.onmessage = (ev) => {
    if (ws !== sock) return; // a stale socket must not drive this session
    let msg;
    try { msg = JSON.parse(ev.data); } catch { return; }
    onMessage(msg);
  };
  sock.onclose = () => onClosed(sock, addr, code);
  sock.onerror = () => {};
}

function onClosed(sock, addr, code) {
  if (ws !== sock) return;
  ws = null;
  clearInterval(pingTimer);
  setLive(false);
  fsFailAll('The connection to the phone was lost.');
  if (!wantConnected) { show('connect'); return; }
  if (everConnected) {
    show('connect');
    setConnectStatus('Connection lost. Reconnecting…', true);
    const cancel = $('#cancelReconnect');
    if (cancel) cancel.classList.remove('hidden');
    reconnectTimer = setTimeout(() => { if (cancel) cancel.classList.add('hidden'); openSocket(addr, code); }, 2000);
  } else {
    wantConnected = false;
    show('connect');
    setConnectStatus(lastError || 'Could not reach the phone. Is the bridge switched on, and are you on the same Wi-Fi?');
  }
}

function disconnect() {
  // Disconnecting the editor is not forgetting the phone: briefcase sync in the
  // main process keeps its saved pairing (only the explicit Forget button clears it).
  wantConnected = false;
  clearTimeout(reconnectTimer);
  const cancel = $('#cancelReconnect');
  if (cancel) cancel.classList.add('hidden');
  if (ws) ws.close();
  show('connect');
  setConnectStatus('');
}

function send(obj) {
  if (ws && ws.readyState === WebSocket.OPEN) ws.send(JSON.stringify(obj));
}

function onMessage(msg) {
  switch (msg.type) {
    case 'welcome': {
      S.welcome = msg;
      everConnected = true;
      $('#deviceName').textContent = (msg.device && msg.device.name) || 'Phone';
      setLive(true);
      clearInterval(pingTimer);
      pingTimer = setInterval(() => send({ type: 'ping' }), 15000);
      show('editor');
      // Desktop app: the briefcase sync in the main process follows this connection,
      // so it keeps syncing with the window closed to the tray.
      const bc = window.win95Desktop && window.win95Desktop.briefcase;
      if (bc && bc.setTarget) bc.setTarget(currentAddr, currentCode).catch(() => {});
      break;
    }
    case 'briefcase.changed':
      // The phone's My Briefcase changed underneath us: refresh if we're looking at
      // it — or remember to once the running transfer finishes.
      if (FS.path === 'Documents/My Briefcase' || FS.path.startsWith('Documents/My Briefcase/')) {
        if (FS.loaded && !FS.busy) fsOpen(FS.path);
        else FS.dirtyRefresh = true;
      }
      break;
    case 'layout': {
      const num = (v, d) => (Number.isFinite(+v) ? +v : d);
      const d = DEFAULT_LAYOUT;
      S.layout = {
        type: 'layout',
        desktopW: num(msg.desktopW, d.desktopW), desktopH: num(msg.desktopH, d.desktopH),
        top: num(msg.top, d.top), nav: num(msg.nav, d.nav), padX: num(msg.padX, d.padX),
        cellW: num(msg.cellW, d.cellW), cellH: num(msg.cellH, d.cellH), taskbar: num(msg.taskbar, d.taskbar),
        cols: Math.max(1, Math.round(num(msg.cols, d.cols))), rows: Math.max(1, Math.round(num(msg.rows, d.rows))),
        barW: num(msg.barW, 0), barSide: msg.barSide === 'left' ? 'left' : 'right',
      };
      renderAll();
      break;
    }
    case 'items':
      S.items = new Map(msg.items.map((i) => [i.id, i]));
      renderAll();
      break;
    case 'config':
      applyIncoming(msg.config);
      break;
    case 'fs.list': case 'fs.data': case 'fs.ok': case 'fs.error':
      fsReply(msg);
      break;
    case 'error':
      lastError = msg.message || 'The phone refused the connection.';
      wantConnected = false;
      setConnectStatus(lastError);
      break;
    default:
      break;
  }
}

// ---------------------------------------------------------------------------------------------
// Config
// ---------------------------------------------------------------------------------------------

function layout() {
  return S.layout || DEFAULT_LAYOUT;
}

const HEX_COLOR = /^#[0-9a-fA-F]{6}$/;

/** Phone-supplied theme/layout values are only ever used as data, but keep them that way: colours must be hex, layout numbers finite. */
function sanitizeIncoming(cfg) {
  if (!cfg || typeof cfg !== 'object') return cfg;
  const theme = { ...(S.config ? S.config.theme : {}), ...(cfg.theme || {}) };
  for (const f of COLOR_FIELDS) {
    if (!HEX_COLOR.test(theme[f[0]] || '')) theme[f[0]] = (S.config && HEX_COLOR.test(S.config.theme[f[0]] || '')) ? S.config.theme[f[0]] : '#000000';
  }
  return { ...cfg, theme };
}

function applyIncoming(rawCfg) {
  const cfg = sanitizeIncoming(rawCfg);
  if (S.config && JSON.stringify(cfg) === JSON.stringify(S.config)) return;
  // While the user is mid-edit, a stale echo from the phone would make the UI jump back.
  // Hold it off, then ask for the settled state.
  if (S.config && (S.dragging || Date.now() - S.lastEdit < 800)) {
    clearTimeout(refetchTimer);
    refetchTimer = setTimeout(() => send({ type: 'getConfig' }), 900);
    return;
  }
  S.config = cfg;
  if (S.selected && !S.items.has(S.selected)) S.selected = null;
  syncThemeInputs();
  renderAll();
}

function pushConfig() {
  clearTimeout(sendTimer);
  sendTimer = setTimeout(() => send({ type: 'setConfig', config: S.config }), 80);
}

/** Apply a local change, redraw, and send it to the phone. */
function edit(change, { panel = true } = {}) {
  if (!S.config) return;
  change(S.config);
  S.lastEdit = Date.now();
  pushConfig();
  renderPhone();
  renderLists();
  if (panel) renderSelected();
}

const slotOf = (id) => S.config.desktop.find((s) => s.id === id);
/** The desktop's pages; a slot without one is on the first. */
const pageOf = (slot) => slot.page || 0;
const pageCount = () => Math.max(1, ...S.config.desktop.map((s) => pageOf(s) + 1));
const shownPage = () => Math.min(S.page || 0, pageCount() - 1);
const onDesktop = (id) => !!slotOf(id) && slotOf(id).col >= 0;

function nearestFree(col, row, taken) {
  const L = layout();
  let best = null;
  let bestD = Infinity;
  for (let c = 0; c < L.cols; c++) {
    for (let r = 0; r < L.rows; r++) {
      if (taken.has(c + ',' + r)) continue;
      const d = (c - col) ** 2 + (r - row) ** 2;
      if (d < bestD) { bestD = d; best = [c, r]; }
    }
  }
  return best || [col, row];
}

/** Same rules as the phone: free cell -> move there; occupied -> nearest free; app onto bin -> delete. */
function dropOnCell(id, col, row) {
  const page = shownPage();
  edit((cfg) => {
    let me = cfg.desktop.find((s) => s.id === id);
    if (!me) { me = { id, col: -1, row: -1 }; cfg.desktop.push(me); }
    const occupant = cfg.desktop.find((s) => s.id !== id && pageOf(s) === page && s.col === col && s.row === row);
    if (occupant && occupant.id === 'sys:bin' && id.startsWith('app:')) {
      cfg.desktop = cfg.desktop.filter((s) => s.id !== id);
      return;
    }
    const taken = new Set(cfg.desktop.filter((s) => s.id !== id && pageOf(s) === page && s.col >= 0).map((s) => s.col + ',' + s.row));
    const [c, r] = taken.has(col + ',' + row) ? nearestFree(col, row, taken) : [col, row];
    me.col = c;
    me.row = r;
    me.page = page;
  });
}

function removeFromDesktop(id) {
  edit((cfg) => { cfg.desktop = cfg.desktop.filter((s) => s.id !== id); });
}

function addToDesktop(id) {
  const taken = new Set(S.config.desktop.filter((s) => pageOf(s) === shownPage() && s.col >= 0).map((s) => s.col + ',' + s.row));
  const L = layout();
  if (taken.size >= L.cols * L.rows) { alert('The desktop is full. Remove something first.'); return; }
  const [c, r] = nearestFree(0, 0, taken);
  if (taken.has(c + ',' + r)) { alert('The desktop is full. Remove something first.'); return; }
  dropOnCell(id, c, r);
}

// ---------------------------------------------------------------------------------------------
// Icons
// ---------------------------------------------------------------------------------------------

const pixCache = new Map();

/** Custom icons are shown the way the phone shows them: squashed to 24px, then scaled up with no smoothing. */
function pixelated(b64) {
  if (pixCache.has(b64)) return pixCache.get(b64);
  pixCache.set(b64, null);
  const img = new Image();
  img.onload = () => {
    const c = document.createElement('canvas');
    c.width = c.height = 24;
    const g = c.getContext('2d');
    g.imageSmoothingQuality = 'high';
    g.drawImage(img, 0, 0, 24, 24);
    pixCache.set(b64, c.toDataURL('image/png'));
    renderAll();
  };
  img.src = 'data:image/png;base64,' + b64;
  return null;
}

function baseIconSrc(id) {
  const it = S.items.get(id);
  return it ? 'data:image/png;base64,' + it.icon : '';
}

function iconSrc(id) {
  const custom = S.config && S.config.icons[id];
  if (custom) return pixelated(custom) || baseIconSrc(id);
  return baseIconSrc(id);
}

function labelOf(id) {
  const it = S.items.get(id);
  return (S.config.labels[id]) || (it ? it.label : id);
}

/** Read an image file, centre-crop to a square, and return a 64x64 PNG as base64. */
async function fileToIcon(file) {
  const bmp = await createImageBitmap(file);
  const side = Math.min(bmp.width, bmp.height);
  const c = document.createElement('canvas');
  c.width = c.height = 64;
  const g = c.getContext('2d');
  g.imageSmoothingQuality = 'high';
  g.drawImage(bmp, (bmp.width - side) / 2, (bmp.height - side) / 2, side, side, 0, 0, 64, 64);
  return c.toDataURL('image/png').split(',')[1];
}

// ---------------------------------------------------------------------------------------------
// Phone preview
// ---------------------------------------------------------------------------------------------

function renderAll() {
  if (!S.config) return;
  renderPhone();
  renderSelected();
  renderLists();
}

function renderPhone() {
  if (!S.config || S.dragging) return; // never rebuild the DOM under an active drag
  const L = layout();
  const phone = $('#phone');
  const t = S.config.theme;
  const totalH = L.desktopH + L.taskbar + L.nav;

  // A docked Programs bar sits beside the desktop on the phone: draw it so the preview lines up.
  const barW = L.barW || 0;
  const barLeft = L.barSide === 'left';
  phone.style.width = L.desktopW + barW + 'px';
  phone.style.height = totalH + 'px';
  phone.replaceChildren();

  const desk = h('div', { class: 'p-desk', style: `height:${L.desktopH}px;background:${t.wallpaper}` });
  desk.addEventListener('pointerdown', (e) => {
    if (e.target === desk) { S.selected = null; renderPhone(); renderSelected(); renderLists(); }
  });

  const hint = h('div', { class: 'p-cell-hint', style: `width:${L.cellW}px;height:${L.cellH}px` });
  desk.append(hint);

  if (pageCount() > 1) {
    const tabs = h('div', { style: 'position:absolute;bottom:2px;left:0;right:0;display:flex;justify-content:center;gap:4px;z-index:5' });
    for (let p = 0; p < pageCount(); p++) {
      tabs.append(h('button', {
        class: 'small', text: `Page ${p + 1}`, style: p === shownPage() ? 'font-weight:bold' : '',
        onclick: () => { S.page = p; renderPhone(); },
      }));
    }
    desk.append(tabs);
  }

  for (const slot of S.config.desktop) {
    if (pageOf(slot) !== shownPage() || slot.col < 0 || slot.row < 0 || slot.col >= L.cols || slot.row >= L.rows) continue;
    if (!S.items.has(slot.id)) continue;
    const selected = S.selected === slot.id;
    const left = L.padX + slot.col * L.cellW;
    const top = L.top + slot.row * L.cellH;
    const icon = h(
      'div',
      { class: 'p-icon', style: `left:${left}px;top:${top}px;width:${L.cellW}px;height:${L.cellH}px` },
      h('img', { src: iconSrc(slot.id), alt: '', style: selected ? 'filter:sepia(1) hue-rotate(185deg) saturate(3) brightness(.8)' : '' }),
      h('div', {
        class: 'p-label',
        text: labelOf(slot.id),
        style: `color:${t.label};background:${selected ? t.highlight : 'transparent'}`,
      }),
    );
    icon.addEventListener('pointerdown', (e) => startIconDrag(e, slot.id, icon, hint));
    desk.append(icon);
  }

  const taskbar = h(
    'div',
    { class: 'p-taskbar', style: `height:${L.taskbar + L.nav}px` },
    h('div', { class: 'raised p-start' }, flagSvg(), 'Start'),
    h('div', { class: 'p-tray', text: new Date().toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' }) }),
  );

  if (barW) {
    const bar = h('div', { class: 'p-bar raised', style: `width:${barW}px;height:${L.desktopH}px;padding-top:${L.top}px` });
    for (const [id, item] of S.items) {
      if (!id.startsWith('app:')) continue;
      bar.append(h('img', { src: iconSrc(id), alt: item.label || '', title: item.label || '' }));
    }
    phone.append(h('div', { class: 'p-screen' }, ...(barLeft ? [bar, desk] : [desk, bar])), taskbar);
  } else {
    phone.append(desk, taskbar);
  }

  // drop target for rows dragged in from the Apps tab
  phone.ondragover = (e) => { e.preventDefault(); };
  phone.ondrop = (e) => {
    e.preventDefault();
    const id = e.dataTransfer.getData('text/plain');
    if (!id || !S.items.has(id)) return;
    const rect = phone.getBoundingClientRect();
    const offset = barLeft ? barW : 0;
    const [col, row] = cellAt((e.clientX - rect.left) / S.scale - offset, (e.clientY - rect.top) / S.scale);
    S.selected = id;
    dropOnCell(id, col, row);
  };
  fit();
}

function flagSvg() {
  const ns = 'http://www.w3.org/2000/svg';
  const svg = document.createElementNS(ns, 'svg');
  svg.setAttribute('width', '24');
  svg.setAttribute('height', '24');
  svg.setAttribute('viewBox', '0 0 16 16');
  svg.style.imageRendering = 'pixelated';
  [['#000', 1, 1, 1, 14], ['#f00', 3, 2, 5, 5], ['#0f0', 9, 2, 5, 5], ['#00f', 3, 8, 5, 5], ['#ff0', 9, 8, 5, 5]].forEach(([c, x, y, w, hh]) => {
    const r = document.createElementNS(ns, 'rect');
    r.setAttribute('fill', c);
    r.setAttribute('x', x); r.setAttribute('y', y); r.setAttribute('width', w); r.setAttribute('height', hh);
    svg.append(r);
  });
  return svg;
}

/** Which grid cell contains this point (in phone dp, relative to the phone's top-left)? */
function cellAt(x, y) {
  const L = layout();
  const col = Math.max(0, Math.min(L.cols - 1, Math.floor((x - L.padX) / L.cellW)));
  const row = Math.max(0, Math.min(L.rows - 1, Math.floor((y - L.top) / L.cellH)));
  return [col, row];
}

let lastIconClick = { id: null, time: 0 };

function startIconDrag(e, id, node, hint) {
  e.preventDefault();
  // Double-click opens it on the phone — but only once this press proves to be a
  // click, not the start of a drag (the dblclick event is lost when selecting redraws).
  const now = Date.now();
  const pendingLaunch = lastIconClick.id === id && now - lastIconClick.time < 400;
  lastIconClick = { id, time: now };
  node.setPointerCapture(e.pointerId);
  const L = layout();
  const startX = e.clientX;
  const startY = e.clientY;
  const baseLeft = parseFloat(node.style.left);
  const baseTop = parseFloat(node.style.top);
  let moved = false;

  if (S.selected !== id) {
    S.selected = id;
    // refresh the side panel but leave the node we are dragging alone
    renderSelected();
    renderLists();
  }

  const onMove = (ev) => {
    const dx = (ev.clientX - startX) / S.scale;
    const dy = (ev.clientY - startY) / S.scale;
    if (!moved && Math.hypot(dx, dy) > 5) {
      // (a drag cancels any pending double-click launch)
      moved = true;
      S.dragging = true;
      node.classList.add('dragging');
    }
    if (!moved) return;
    node.style.left = baseLeft + dx + 'px';
    node.style.top = baseTop + dy + 'px';
    const [c, r] = cellAt(baseLeft + dx + L.cellW / 2, baseTop + dy + L.cellH / 2);
    hint.style.display = 'block';
    hint.style.left = L.padX + c * L.cellW + 'px';
    hint.style.top = L.top + r * L.cellH + 'px';
  };

  const onUp = (ev) => {
    node.removeEventListener('pointermove', onMove);
    node.removeEventListener('pointerup', onUp);
    node.removeEventListener('pointercancel', onUp);
    hint.style.display = 'none';
    S.dragging = false;
    if (!moved && pendingLaunch) send({ type: 'launch', id });
    if (moved) {
      const dx = (ev.clientX - startX) / S.scale;
      const dy = (ev.clientY - startY) / S.scale;
      const [c, r] = cellAt(baseLeft + dx + L.cellW / 2, baseTop + dy + L.cellH / 2);
      dropOnCell(id, c, r);
    } else {
      renderPhone();
    }
  };

  node.addEventListener('pointermove', onMove);
  node.addEventListener('pointerup', onUp);
  node.addEventListener('pointercancel', onUp);
}

/** Scale the phone to fit the stage. */
function fit() {
  const L = layout();
  const stage = $('#stage');
  const box = $('#phoneBox');
  const phone = $('#phone');
  if (!stage || !box) return;
  const totalH = L.desktopH + L.taskbar + L.nav;
  const totalW = L.desktopW + (L.barW || 0); // a docked Programs bar widens the phone
  const availW = stage.clientWidth - 48;
  const availH = stage.clientHeight - 48;
  if (availW <= 0 || availH <= 0) return;
  S.scale = Math.min(availW / totalW, availH / totalH, 1.6);
  phone.style.transform = `scale(${S.scale})`;
  box.style.width = totalW * S.scale + 'px';
  box.style.height = totalH * S.scale + 'px';
}

// ---------------------------------------------------------------------------------------------
// Side panel
// ---------------------------------------------------------------------------------------------

function renderSelected() {
  const box = $('#selected');
  if (!box) return;
  box.replaceChildren();
  const id = S.selected;
  const it = id && S.items.get(id);
  if (!it || !S.config) {
    box.append(h('p', { class: 'hint', text: 'Click an icon on the phone to rename it, change its icon, or remove it. Double-click it to open it on the phone.' }));
    return;
  }
  const custom = !!S.config.icons[id];
  const placed = onDesktop(id);

  const nameInput = h('input', { class: 'field', value: labelOf(id), maxlength: '60', spellcheck: 'false', autocomplete: 'off' });
  nameInput.addEventListener('input', () => {
    const v = nameInput.value.trim();
    edit((cfg) => {
      if (!v || v === it.label) delete cfg.labels[id];
      else cfg.labels[id] = v;
    }, { panel: false });
  });

  const fileInput = h('input', { type: 'file', accept: 'image/*', class: 'hidden' });
  fileInput.addEventListener('change', async () => {
    const f = fileInput.files && fileInput.files[0];
    if (!f) return;
    try {
      const b64 = await fileToIcon(f);
      edit((cfg) => { cfg.icons[id] = b64; });
    } catch (err) {
      alert('Could not read that image.');
    }
  });

  box.append(
    h('div', { class: 'item-head' },
      h('img', { src: iconSrc(id), alt: '' }),
      h('div', {}, h('b', { text: it.label }), h('div', { class: 'hint', text: it.kind === 'sys' ? 'Built-in' : it.kind === 'folder' ? 'Folder' : 'App' })),
    ),
    h('div', { class: 'form-row' }, h('span', { text: 'Name on desktop' }), nameInput),
    h('div', { class: 'btn-row' },
      h('button', { class: 'small', text: 'Change icon…', onclick: () => fileInput.click() }),
      h('button', { class: 'small', text: 'Reset icon', disabled: !custom, onclick: () => edit((cfg) => { delete cfg.icons[id]; }) }),
      fileInput,
    ),
    h('div', { class: 'btn-row' },
      placed
        ? h('button', { class: 'small', text: 'Remove from desktop', onclick: () => removeFromDesktop(id) })
        : h('button', { class: 'small', text: 'Add to desktop', onclick: () => addToDesktop(id) }),
      h('button', { class: 'small', text: 'Open on phone', onclick: () => send({ type: 'launch', id }) }),
    ),
  );
}

function row(id, extra) {
  const it = S.items.get(id);
  return h('div', {
    class: 'row' + (S.selected === id ? ' sel' : ''),
    onclick: () => { S.selected = id; renderPhone(); renderSelected(); renderLists(); },
  },
  h('img', { src: iconSrc(id), alt: '' }),
  h('span', { class: 'name', text: labelOf(id), title: it ? it.label : id }),
  extra);
}

function renderLists() {
  if (!S.config) return;

  const desk = $('#deskList');
  desk.replaceChildren();
  const placed = S.config.desktop.filter((s) => s.col >= 0 && S.items.has(s.id));
  if (!placed.length) desk.append(h('div', { class: 'row', text: '(empty)' }));
  placed.forEach((s) => desk.append(row(s.id)));

  const list = $('#appList');
  list.replaceChildren();
  const q = S.appFilter.toLowerCase();
  [...S.items.values()]
    .filter((it) => !q || it.label.toLowerCase().includes(q))
    .forEach((it) => {
      const added = onDesktop(it.id);
      const r = row(it.id, h('button', {
        class: 'small',
        text: added ? 'On desktop' : 'Add',
        disabled: added,
        onclick: (e) => { e.stopPropagation(); S.selected = it.id; addToDesktop(it.id); },
      }));
      r.draggable = true;
      r.addEventListener('dragstart', (e) => { e.dataTransfer.setData('text/plain', it.id); e.dataTransfer.effectAllowed = 'copyMove'; });
      list.append(r);
    });
}

// ---------------------------------------------------------------------------------------------
// Theme tab
// ---------------------------------------------------------------------------------------------

function buildThemeTab() {
  const colors = $('#colors');
  COLOR_FIELDS.forEach(([key, label]) => {
    const input = h('input', { type: 'color', 'data-key': key });
    input.addEventListener('input', () => {
      edit((cfg) => { cfg.theme[key] = input.value.toUpperCase(); }, { panel: false });
    });
    colors.append(h('div', { class: 'color-row' }, h('span', { text: label }), input));
  });

  const presets = $('#presets');
  const grid = h('div', { class: 'preset-grid' });
  PRESETS.forEach((p) => {
    grid.append(h('button', {
      class: 'small',
      onclick: () => {
        edit((cfg) => { for (const [k] of COLOR_FIELDS) cfg.theme[k] = p[k]; }, { panel: false });
        syncThemeInputs();
      },
    }, h('span', { class: 'swatch', style: `background:${p.wallpaper}` }), p.name));
  });
  presets.append(grid);
}

function syncThemeInputs() {
  if (!S.config) return;
  document.querySelectorAll('#colors input[type=color]').forEach((input) => {
    const v = S.config.theme[input.dataset.key];
    if (v && input.value.toLowerCase() !== v.toLowerCase()) input.value = v.toLowerCase();
  });
}

// ---------------------------------------------------------------------------------------------
// Boot
// ---------------------------------------------------------------------------------------------

// ---------------------------------------------------------------------------------------------
// Install on phone (QR code)
// ---------------------------------------------------------------------------------------------

function qrImage(text, cell) {
  const qr = qrcode(0, 'M');
  qr.addData(text);
  qr.make();
  return qr.createDataURL(cell, 0);
}

/** In the desktop app the download code belongs to "Set up another phone" once there is a phone. */
function showInstall() {
  const how = $('#pairHow');
  const wanted = !window.win95Desktop || how.open;
  $('#install').classList.toggle('hidden', !($('#install').dataset.ready && wanted));
}

// Where the APK can be downloaded from, if anywhere:
//  * Electron: the desktop app serves it on the Wi-Fi network and tells us the URL (preload.js).
//  * Hosted on https (windows-95.pages.dev): the APK is published next to this page.
//  * Served by the phone itself: the launcher is already installed, so no panel.
async function setupInstall() {
  let url = null;
  let where = '';
  const desk = window.win95Desktop;
  if (desk && typeof desk.installInfo === 'function') {
    let info = null;
    for (let i = 0; i < 20 && !(info && info.url); i++) {
      if (i) await new Promise((r) => setTimeout(r, 3000)); // first start: the APK is still downloading
      info = await desk.installInfo().catch(() => null);
    }
    if (info && info.url) {
      url = info.url;
      where = 'Phone and PC must be on the same Wi-Fi.';
    }
  } else if (location.protocol === 'https:') {
    const candidate = new URL('win95-launcher.apk', location.href).href;
    const ok = await fetch(candidate, { method: 'HEAD' }).then((r) => r.ok).catch(() => false);
    if (ok) url = candidate;
  }
  if (!url) return;
  $('#installQr').src = qrImage(url, 5);
  $('#installLink').href = url;
  $('#installLink').textContent = url.length > 40 ? 'Direct link' : url;
  $('#installWhere').textContent = where;
  $('#install').dataset.ready = '1';
  showInstall();
}

// ---------------------------------------------------------------------------------------------
// Files: browse the phone's storage, send files to it, save files from it
// ---------------------------------------------------------------------------------------------

const FS_CHUNK = 256 * 1024; // the phone sends and accepts at most this much per message
const FS = { path: '', entries: [], sel: null, loaded: false, busy: false, reqs: new Map(), nextReq: 1 };

/** One request to the phone; resolves with its reply (fs.list / fs.data / fs.ok), rejects on fs.error. */
function fsRequest(obj) {
  return new Promise((resolve, reject) => {
    if (!ws || ws.readyState !== WebSocket.OPEN) { reject(new Error('Not connected to the phone.')); return; }
    const req = FS.nextReq++;
    const timer = setTimeout(() => {
      FS.reqs.delete(req);
      reject(new Error('The phone did not answer.'));
    }, 60000);
    FS.reqs.set(req, { resolve, reject, timer });
    send({ ...obj, req });
  });
}

function fsReply(msg) {
  const p = FS.reqs.get(msg.req);
  if (!p) return;
  FS.reqs.delete(msg.req);
  clearTimeout(p.timer);
  if (msg.type === 'fs.error') p.reject(new Error(msg.message || 'The phone refused.'));
  else p.resolve(msg);
}

function fsFailAll(why) {
  for (const p of FS.reqs.values()) { clearTimeout(p.timer); p.reject(new Error(why)); }
  FS.reqs.clear();
  FS.loaded = false;
}

const fsJoin = (dir, name) => (dir ? dir + '/' : '') + name;
const fsDos = (path) => 'C:\\' + path.replace(/\//g, '\\');

function fsSize(n) {
  if (n < 1024) return n + ' bytes';
  if (n < 1048576) return Math.round(n / 1024) + 'KB';
  if (n < 1073741824) return (n / 1048576).toFixed(1) + 'MB';
  return (n / 1073741824).toFixed(2) + 'GB';
}

function fsIcon(e) {
  if (e.dir) return 'icons/folder.png';
  const ext = (e.name.split('.').pop() || '').toLowerCase();
  if (/^(jpe?g|png|gif|bmp|webp|heic|heif)$/.test(ext)) return 'icons/file_image.png';
  if (/^(mp4|mkv|mov|avi|webm|3gp)$/.test(ext)) return 'icons/file_video.png';
  if (/^(mp3|wav|ogg|flac|m4a|aac|opus|midi?)$/.test(ext)) return 'icons/file_audio.png';
  if (/^(txt|md|log|csv|json|xml|html?|pdf|docx?)$/.test(ext)) return 'icons/file_text.png';
  if (/^(zip|rar|7z|tar|gz)$/.test(ext)) return 'icons/file_zip.png';
  if (/^(apks?|xapk)$/.test(ext)) return 'icons/file_apk.png';
  return 'icons/file_blank.png';
}

function fsStatus(text, err = false) {
  const el = $('#fsStatus');
  el.textContent = text;
  el.classList.toggle('err', err);
}

function fsProgress(text, frac) {
  $('#fsProgress').classList.toggle('hidden', text == null);
  if (text == null) return;
  $('#fsProgressText').textContent = text;
  $('#fsProgressBar').style.width = Math.round(Math.max(0, Math.min(1, frac)) * 100) + '%';
}

async function fsOpen(path) {
  try {
    const m = await fsRequest({ type: 'fs.list', path });
    FS.path = m.path;
    FS.entries = m.entries;
    FS.sel = null;
    FS.loaded = true;
    fsStatus(m.entries.length + ' object(s)');
  } catch (e) {
    fsStatus(e.message, true);
  }
  fsRender();
}

function fsRender() {
  $('#fsPath').textContent = fsDos(FS.path);
  $('#fsUp').disabled = !FS.path || FS.busy;
  const sel = FS.entries.find((e) => e.name === FS.sel);
  $('#fsDownload').disabled = !sel || sel.dir || FS.busy;
  $('#fsDelete').disabled = !sel || FS.busy;
  $('#fsUpload').disabled = FS.busy;
  $('#fsNewFolder').disabled = FS.busy;
  const list = $('#fsList');
  list.replaceChildren(...FS.entries.map((e) => h('div', {
    class: 'row' + (e.name === FS.sel ? ' sel' : ''),
    title: e.dir ? e.name : e.name + ' (' + fsSize(e.size) + ')',
    onclick: () => { FS.sel = e.name; fsRender(); },
    ondblclick: () => { if (FS.busy) return; if (e.dir) fsOpen(fsJoin(FS.path, e.name)); else fsDownload(e); },
  }, h('img', { src: fsIcon(e), alt: '' }), h('span', { class: 'name', text: e.name }),
     e.dir ? null : h('span', { class: 'size', text: fsSize(e.size) }))));
}

function b64ToBytes(b64) {
  const bin = atob(b64);
  const out = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
  return out;
}

function bytesToB64(bytes) {
  let bin = '';
  for (let i = 0; i < bytes.length; i += 0x8000) bin += String.fromCharCode.apply(null, bytes.subarray(i, i + 0x8000));
  return btoa(bin);
}

/** Phone -> PC: pulls the file in chunks, then hands it to the browser as a download. */
async function fsDownload(e) {
  FS.busy = true;
  fsRender();
  const path = fsJoin(FS.path, e.name);
  const parts = [];
  let offset = 0;
  try {
    for (;;) {
      const m = await fsRequest({ type: 'fs.read', path, offset });
      const bytes = b64ToBytes(m.data);
      parts.push(bytes);
      offset += bytes.length;
      fsProgress('Copying ' + e.name + ' to your PC…  ' + fsSize(offset) + ' of ' + fsSize(m.size), m.size ? offset / m.size : 1);
      if (m.eof || bytes.length === 0) break;
    }
    const url = URL.createObjectURL(new Blob(parts));
    const a = h('a', { href: url, download: e.name });
    document.body.append(a);
    a.click();
    a.remove();
    setTimeout(() => URL.revokeObjectURL(url), 60000);
    fsStatus('Saved ' + e.name + ' to your PC.');
  } catch (err) {
    fsStatus('Could not copy ' + e.name + ': ' + err.message, true);
  }
  fsProgress(null);
  FS.busy = false;
  fsRender();
  if (FS.dirtyRefresh) { FS.dirtyRefresh = false; fsOpen(FS.path); }
}

/** PC -> phone: sends each file in chunks into the folder being shown. */
async function fsUpload(files) {
  files = [...files].filter((f) => f.size >= 0);
  if (!files.length || FS.busy) return;
  if (!FS.loaded) { fsStatus('Open a folder on the phone first.', true); return; }
  FS.busy = true;
  fsRender();
  const dir = FS.path;
  let sent = 0;
  const total = files.reduce((n, f) => n + f.size, 0) || 1;
  let done = 0;
  // Tells the phone what is coming, for its Copying... window.
  const batch = { id: Date.now().toString(36) + Math.random().toString(36).slice(2, 8), files: files.length, bytes: files.reduce((n, f) => n + f.size, 0) };
  try {
    const renamed = [];
    for (const file of files) {
      let offset = 0;
      const before = sent;
      do {
        const slice = new Uint8Array(await file.slice(offset, offset + FS_CHUNK).arrayBuffer());
        const last = offset + slice.length >= file.size;
        const rep = await fsRequest({ type: 'fs.write', path: fsJoin(dir, file.name), offset, data: bytesToB64(slice), last, size: file.size, batch: { ...batch, done: before } });
        if (last && rep.path && rep.path !== fsJoin(dir, file.name)) {
          renamed.push(`${file.name} → ${rep.path.split('/').pop()}`);
        }
        offset += slice.length;
        sent += slice.length;
        fsProgress('Sending ' + file.name + ' to the phone…  ' + fsSize(offset) + ' of ' + fsSize(file.size), sent / total);
      } while (offset < file.size);
      done++;
    }
    fsStatus('Sent ' + done + ' file(s) to ' + fsDos(dir) + '.' + (renamed.length ? ' Saved under a new name: ' + renamed.join(', ') : ''));
  } catch (err) {
    fsStatus('Sent ' + done + ' of ' + files.length + ' file(s). ' + err.message, true);
  }
  fsProgress(null);
  FS.busy = false;
  if (FS.path === dir) {
    const status = $('#fsStatus').textContent;
    const isErr = $('#fsStatus').classList.contains('err');
    await fsOpen(dir);
    fsStatus(status, isErr);
  } else fsRender();
}

async function fsNewFolder(name) {
  name = name.trim();
  if (!name) return;
  try {
    await fsRequest({ type: 'fs.mkdir', path: fsJoin(FS.path, name) });
    await fsOpen(FS.path);
    FS.sel = name;
    fsRender();
  } catch (e) {
    fsStatus(e.message, true);
  }
}

async function fsDelete() {
  const e = FS.entries.find((x) => x.name === FS.sel);
  if (!e) return;
  const what = e.dir ? 'the folder "' + e.name + '" and everything in it' : '"' + e.name + '"';
  if (!confirm('Send ' + what + " to the phone's Recycle Bin?")) return;
  try {
    await fsRequest({ type: 'fs.delete', path: fsJoin(FS.path, e.name) });
    await fsOpen(FS.path);
    fsStatus('Deleted ' + e.name + '.');
  } catch (err) {
    fsStatus(err.message, true);
  }
}

/** My Suitcase settings (desktop app only): desktop shortcut + sign-in start + pairing. */
function setupSuitcase() {
  const suitcase = window.win95Desktop && window.win95Desktop.suitcase;
  const bc = window.win95Desktop && window.win95Desktop.briefcase;
  if (!suitcase) return;
  $('#suitcaseSettings').classList.remove('hidden');
  const render = (s) => {
    if (!s) return;
    $('#suitcaseOn').checked = !!s.shortcutEnabled;
    const startup = $('#startupOn');
    startup.checked = !!s.startupEnabled;
    startup.disabled = !s.startupSupported;
    const stateText = {
      owned: `“${s.shortcutName}” is on your desktop, opening ${s.folderDir}.`,
      missing: 'No My Suitcase shortcut right now — Create shortcut puts it back.',
      conflict: `There is already a “${s.shortcutName}” on your desktop that isn’t ours, so we left it alone. Create it under another name instead:`,
      disabled: 'My Suitcase shortcut creation is off.',
    }[s.shortcutState] || '';
    $('#suitcaseStatus').textContent = stateText + (!s.startupSupported ? ' Sign-in start is available in the installed app.' : '');
    $('#suitcaseAlt').classList.toggle('hidden', s.shortcutState !== 'conflict');
    $('#suitcaseCreate').disabled = s.shortcutState === 'owned' || !s.shortcutEnabled;
    $('#suitcaseRemove').disabled = s.shortcutState !== 'owned';
  };
  const refresh = () => suitcase.status().then(render).catch(() => {});
  suitcase.status().then(render).catch(() => {});
  $('#suitcaseOn').addEventListener('change', (e) => suitcase.setShortcutEnabled(e.target.checked).then(render).catch(() => {}));
  $('#startupOn').addEventListener('change', (e) => suitcase.setStartup(e.target.checked).then(render).catch(() => {}));
  $('#suitcaseCreate').addEventListener('click', () => suitcase.create().then(render).catch(() => {}));
  $('#suitcaseAlt').addEventListener('click', () => suitcase.createAlternate().then(render).catch(() => {}));
  $('#suitcaseRemove').addEventListener('click', () => {
    if (confirm('Remove the My Suitcase shortcut from your desktop? Your files stay right where they are. Automatic creation will be turned off.')) {
      suitcase.remove().then(render).catch(() => {});
    }
  });
  if (bc) {
    $('#bcFolder').addEventListener('click', () => bc.openFolder && bc.openFolder().catch(() => {}));
    $('#bcForget').addEventListener('click', () => {
      if (confirm('Forget the saved phone? My Briefcase will stop syncing until you pair again.')) {
        bc.forget().catch(() => {});
        refresh();
      }
    });
  }
}

/** My Briefcase: one click to the shared folder; in the desktop app, its live sync status. */
function setupBriefcase() {
  const btn = $('#fsBriefcase');
  if (btn) btn.addEventListener('click', () => { if (!FS.busy) fsOpen('Documents/My Briefcase'); });
  const bc = window.win95Desktop && window.win95Desktop.briefcase;
  if (!bc) return;
  const openPc = $('#bcOpenPc');
  openPc.classList.remove('hidden');
  openPc.addEventListener('click', () => bc.openFolder && bc.openFolder().catch(() => {}));
  const show = (s) => {
    if (!s) return;
    const el = $('#bcStatus');
    if (el) el.textContent = s.text || '';
    const pair = $('#bcPairStatus');
    if (pair) pair.textContent = s.text ? 'My Briefcase: ' + s.text : '';
  };
  if (bc.onStatus) bc.onStatus(show);
  if (bc.status) bc.status().then(show).catch(() => {});
}

function setupFiles() {
  $('#fsUp').addEventListener('click', () => fsOpen(FS.path.split('/').slice(0, -1).join('/')));
  $('#fsRefresh').addEventListener('click', () => fsOpen(FS.path));
  $('#fsUpload').addEventListener('click', () => $('#fsPick').click());
  $('#fsPick').addEventListener('change', (e) => { fsUpload(e.target.files); e.target.value = ''; });
  $('#fsDownload').addEventListener('click', () => {
    const e = FS.entries.find((x) => x.name === FS.sel);
    if (e && !e.dir) fsDownload(e);
  });
  $('#fsDelete').addEventListener('click', fsDelete);

  const newRow = $('#fsNewRow');
  const closeNew = () => newRow.classList.add('hidden');
  $('#fsNewFolder').addEventListener('click', () => {
    newRow.classList.remove('hidden');
    $('#fsNewName').value = 'New Folder';
    $('#fsNewName').select();
  });
  $('#fsNewOk').addEventListener('click', () => { fsNewFolder($('#fsNewName').value); closeNew(); });
  $('#fsNewCancel').addEventListener('click', closeNew);
  $('#fsNewName').addEventListener('keydown', (e) => {
    if (e.key === 'Enter') { fsNewFolder($('#fsNewName').value); closeNew(); }
    if (e.key === 'Escape') closeNew();
  });

  // Drag files from the PC onto the list
  const list = $('#fsList');
  const hasFiles = (e) => [...(e.dataTransfer?.types || [])].includes('Files');
  list.addEventListener('dragover', (e) => { if (!hasFiles(e)) return; e.preventDefault(); list.classList.add('drop'); });
  list.addEventListener('dragleave', () => list.classList.remove('drop'));
  list.addEventListener('drop', (e) => {
    if (!hasFiles(e)) return;
    e.preventDefault();
    list.classList.remove('drop');
    fsUpload(e.dataTransfer.files);
  });
  // A file dropped anywhere else must not make the browser navigate away from the editor
  window.addEventListener('dragover', (e) => { if (hasFiles(e)) e.preventDefault(); });
  window.addEventListener('drop', (e) => { if (hasFiles(e)) e.preventDefault(); });
}

// ---------------------------------------------------------------------------------------------
// Start-screen taskbar: About, and the desktop app download (download.json, written by
// tools/release-desktop.mjs, says where the installer lives)
// ---------------------------------------------------------------------------------------------

async function setupTaskbar() {
  const about = $('#about');
  const aboutWin = about.querySelector('.window');
  const open = () => {
    aboutWin.style.left = aboutWin.style.top = '0px'; // back to the centre each time
    about.classList.remove('hidden');
  };
  const close = () => about.classList.add('hidden');
  $('#aboutOk').addEventListener('click', close);
  $('#aboutClose').addEventListener('click', close);
  about.addEventListener('click', (e) => { if (e.target === about) close(); });
  makeDraggable(aboutWin, aboutWin.querySelector('.titlebar'));

  // Start menu
  const menu = $('#startMenu');
  const start = $('#startBtn');
  const setMenu = (on) => {
    menu.classList.toggle('hidden', !on);
    start.classList.toggle('pressed', on);
    start.setAttribute('aria-expanded', String(on));
  };
  start.addEventListener('click', (e) => { e.stopPropagation(); setMenu(menu.classList.contains('hidden')); });
  document.addEventListener('click', (e) => { if (!menu.contains(e.target)) setMenu(false); });
  menu.addEventListener('click', () => setTimeout(() => setMenu(false)));
  $('#smAbout').addEventListener('click', open);
  window.addEventListener('keydown', (e) => { if (e.key === 'Escape') { close(); setMenu(false); } });

  const tick = () => { $('#tray').textContent = new Date().toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' }); };
  tick();
  setInterval(tick, 15000);

  const get = (name) => fetch(name, { cache: 'no-store' }).then((r) => (r.ok ? r.json() : null)).catch(() => null);
  const v = await get('version.json');
  if (v && v.versionName) $('#aboutVersion').textContent = 'Phone app version ' + v.versionName;

  // Downloads window: on the website only (not inside the desktop app, nor on the phone's own page)
  if (location.protocol !== 'https:' || window.win95Desktop) return;
  const dlWin = $('#downloads');
  const openDl = () => {
    dlWin.style.left = dlWin.style.top = '0px'; // back to its place
    dlWin.classList.remove('hidden');
  };
  const closeDl = () => dlWin.classList.add('hidden');
  dlWin.querySelectorAll('[data-close]').forEach((b) => b.addEventListener('click', closeDl));
  window.addEventListener('keydown', (e) => { if (e.key === 'Escape') closeDl(); });
  $('#dlBtn').addEventListener('click', openDl);
  $('#smDownloads').addEventListener('click', openDl);
  $('#dlBtn').classList.remove('hidden');
  $('#smDownloads').classList.remove('hidden');
  openDl();

  if (v && v.versionName) $('#dlApkInfo').textContent = 'version ' + v.versionName;
  const dl = await get('download.json');
  if (dl && /^https:\/\//.test(dl.url || '')) {
    $('#dlExe').href = dl.url;
    $('#dlExeInfo').textContent = 'version ' + dl.version + (dl.size ? ', ' + Math.round(dl.size / 1048576) + ' MB' : '');
  } else {
    $('#dlExe').classList.add('hidden');
  }
}

let topWindow = 1; // the last window touched goes in front

/** Desktop app only: shows the phone's screen on this PC (desktop/phone.js does the work). */
function setupControlPhone() {
  const phone = window.win95Desktop && window.win95Desktop.phone;
  if (!phone) return;
  const modal = $('#control');
  const win = modal.querySelector('.window');
  const setup = $('#controlSetup');
  const actions = [$('#controlStart'), $('#controlPair')];
  const say = (text, err = false) => {
    $('#controlStatus').textContent = text;
    $('#controlStatus').classList.toggle('ok', !err);
  };
  const noQr = () => { showing++; waiting = false; phone.qrGone(); };
  const close = () => { modal.classList.add('hidden'); noQr(); };
  // One QR code for as long as this is open: pressing Start must not replace a code that was just scanned.
  let showing = 0;
  let waiting = false;
  const showQr = async () => {
    if (waiting) return;
    waiting = true;
    const mine = ++showing;
    try {
      const text = await phone.qrCode();
      if (mine !== showing) return;
      $('#controlQr').src = qrImage(text, 5);
      const r = await phone.qrScanned();
      if (!r || mine !== showing) return;
      waiting = false; // used up: run() shows a new one if it didn't work
      await run(async () => r);
    } catch (e) { if (mine === showing) { waiting = false; say(e.message, true); } }
  };
  const run = async (work) => {
    actions.forEach((b) => { b.disabled = true; });
    const r = await work().catch((e) => ({ ok: false, message: e.message }));
    actions.forEach((b) => { b.disabled = false; });
    say(r.message, !r.ok);
    if (r.setup) { setup.classList.remove('hidden'); if (!modal.classList.contains('hidden')) showQr(); }
    else if (r.ok) { setup.classList.add('hidden'); noQr(); }
  };
  const start = () => run(() => phone.start($('#controlAddr').value));
  phone.onProgress(say);
  document.querySelectorAll('.controlPhone').forEach((b) => {
    b.classList.remove('hidden');
    b.addEventListener('click', () => {
      win.style.left = win.style.top = '0px';
      modal.classList.remove('hidden');
      start();
    });
  });
  $('#controlStart').addEventListener('click', start);
  $('#controlPair').addEventListener('click', () => run(() => phone.pair($('#pairToAddr').value, $('#pairToCode').value)));
  modal.querySelectorAll('[data-close]').forEach((b) => b.addEventListener('click', close));
  window.addEventListener('keydown', (e) => { if (e.key === 'Escape') close(); });
  makeDraggable(win, win.querySelector('.titlebar'));
}

/** Lets a window be moved by dragging [handle] (mouse, pen or touch); kept on screen. */
function makeDraggable(win, handle) {
  win.addEventListener('pointerdown', () => { win.style.zIndex = topWindow = Math.min(29, topWindow + 1); });
  let sx = 0, sy = 0, ox = 0, oy = 0;
  handle.addEventListener('pointerdown', (e) => {
    if (e.button !== 0 || e.target.closest('button')) return;
    sx = e.clientX; sy = e.clientY;
    ox = parseFloat(win.style.left) || 0; oy = parseFloat(win.style.top) || 0;
    handle.setPointerCapture(e.pointerId);
  });
  handle.addEventListener('pointermove', (e) => {
    if (!handle.hasPointerCapture(e.pointerId)) return;
    const r = win.getBoundingClientRect();
    let x = ox + e.clientX - sx, y = oy + e.clientY - sy;
    // keep the title bar reachable
    const curX = parseFloat(win.style.left) || 0, curY = parseFloat(win.style.top) || 0;
    const left = r.left - curX + x, top = r.top - curY + y;
    if (left < -r.width + 80) x += -r.width + 80 - left;
    if (left > innerWidth - 80) x -= left - (innerWidth - 80);
    if (top < 0) y -= top;
    if (top > innerHeight - 40) y -= top - (innerHeight - 40);
    win.style.left = x + 'px';
    win.style.top = y + 'px';
  });
}

/** Desktop app only: shows a new version being downloaded, and says when it is ready. */
function setupUpdate() {
  const update = window.win95Desktop && window.win95Desktop.update;
  if (!update) return;
  let hidden = ''; // the state and version the user pressed Hide for
  const bar = $('#updating .bar');
  const mb = (n) => (n / 1048576).toFixed(1);
  const show = ({ state, version, bytes, total }) => {
    const busy = state === 'downloading';
    $('#updating').classList.toggle('hidden', !(busy || state === 'failed') || hidden === state + version);
    $('#updatingHide').onclick = () => { hidden = state + version; $('#updating').classList.add('hidden'); };
    if (busy) {
      const percent = total ? Math.floor((bytes / total) * 100) : 0;
      $('#updatingText').textContent = `Downloading version ${version}...`;
      $('#updatingBytes').textContent = total ? `${mb(bytes)} of ${mb(total)} MB (${percent}%)` : 'Starting...';
      bar.setAttribute('aria-valuenow', percent);
      bar.firstElementChild.style.width = percent + '%';
    } else if (state === 'failed') {
      $('#updatingText').textContent = `Version ${version} could not be downloaded.`;
      $('#updatingBytes').textContent = 'It is tried again later, or when you reopen the app.';
    }
    bar.classList.toggle('hidden', !busy);
    if (state === 'ready') {
      $('#updateVersion').textContent = version;
      $('#update').classList.remove('hidden');
    }
  };
  $('#updateNow').addEventListener('click', () => {
    $('#updateReadyText').textContent = 'Installing... The app closes, a progress window appears, and the app opens again.';
    $('#updateNow').disabled = $('#updateLater').disabled = true;
    setTimeout(() => update.restart(), 1200); // long enough to read that
  });
  $('#updateLater').addEventListener('click', () => $('#update').classList.add('hidden'));
  update.onState(show);
  update.status().then(show);
}

function init() {
  buildThemeTab();
  setupInstall();
  setupTaskbar();
  setupUpdate();
  document.querySelectorAll('#connect .window > .titlebar.drag').forEach((bar) => makeDraggable(bar.parentElement, bar));

  // Opened from the phone itself (http://<phone-ip>:8095)? Then the address is already known.
  const hosted = location.protocol === 'http:' && !!location.host;
  $('#addr').value = hosted ? location.host : normalizeAddr(localStorage.getItem('addr') || '');
  $('#addrRow').classList.toggle('hidden', hosted);
  $('#code').value = localStorage.getItem('code') || '';
  $('#connectBtn').addEventListener('click', connectFromForm);
  $('#code').addEventListener('keydown', (e) => { if (e.key === 'Enter') connectFromForm(); });
  $('#addr').addEventListener('keydown', (e) => { if (e.key === 'Enter') connectFromForm(); });
  $('#disconnectBtn').addEventListener('click', disconnect);
  const cancelReconnect = $('#cancelReconnect');
  if (cancelReconnect) cancelReconnect.addEventListener('click', disconnect);

  $('#tabs').addEventListener('click', (e) => {
    const tab = e.target.closest('[data-tab]');
    if (!tab) return;
    S.tab = tab.dataset.tab;
    document.querySelectorAll('.tab').forEach((b) => b.classList.toggle('active', b === tab));
    document.querySelectorAll('.tabpage').forEach((p) => p.classList.toggle('hidden', p.id !== 'tab-' + S.tab));
    if (S.tab === 'files' && !FS.loaded) fsOpen(FS.path);
  });

  setupFiles();
  setupBriefcase();
  setupSuitcase();
  setupControlPhone();

  $('#appSearch').addEventListener('input', (e) => { S.appFilter = e.target.value; renderLists(); });

  window.addEventListener('resize', fit);
  window.addEventListener('keydown', (e) => {
    const typing = /^(INPUT|TEXTAREA)$/.test((document.activeElement || {}).tagName || '');
    if (!typing && e.key === 'Delete' && S.selected && S.config && onDesktop(S.selected)) {
      if (confirm(`Remove “${labelOf(S.selected)}” from the desktop?`)) removeFromDesktop(S.selected);
    }
  });

  // keep the preview clock honest
  setInterval(() => { if (!S.dragging) renderPhone(); }, 30000);

  setupFind();
  setupPair();

  // reconnect automatically to the last phone
  if (location.protocol !== 'https:' && $('#addr').value && $('#code').value) connectFromForm();
}

/**
 * Desktop app: the phone is paired by typing this PC's code on it. When it links it says where its
 * bridge is, and this window connects by itself.
 */
function setupPair() {
  const remote = window.win95Desktop && window.win95Desktop.remote;
  if (!remote) return;
  $('#pair').classList.remove('hidden');
  $('#phoneForm').classList.add('hidden');
  // The codes are for setting a phone up: out of the way as soon as there is one.
  const how = $('#pairHow');
  const known = { list: false, briefcase: false };
  let before = null;
  const showCodes = () => {
    const has = known.list || known.briefcase;
    if (has === before) return; // what the user opened or closed stays so
    before = has;
    how.classList.toggle('first', !has);
    how.open = !has;
    showInstall();
  };
  how.addEventListener('toggle', showInstall);
  const briefcase = window.win95Desktop.briefcase;
  const briefcaseSays = (s) => { known.briefcase = !!(s && s.paired); showCodes(); };
  briefcase.onStatus(briefcaseSays);
  briefcase.status().then(briefcaseSays);
  const showStatus = (s) => {
    known.list = s.devices.length > 0;
    showCodes();
    $('#pairOn').checked = s.enabled;
    $('#pairDetails').classList.toggle('hidden', !s.enabled);
    $('#pairNew').classList.toggle('hidden', !s.enabled);
    $('#pairName').textContent = s.name;
    $('#pairCode').textContent = s.code;
    if (s.qr) $('#pairQr').src = qrImage(s.qr, 4);
    $('#pairQr').parentElement.classList.toggle('hidden', !s.qr);
    $('#pairAddress').textContent = s.address || 'not on a network';
    $('#pairAnywhere').classList.toggle('hidden', !(s.enabled && s.anywhereAvailable));
    $('#anywhereOn').checked = s.anywhere;
    $('#anywhereState').textContent = !s.anywhere ? 'Phones paired here can only connect on this Wi-Fi.'
      : {
        online: s.devices.length
          ? 'This PC can be reached from anywhere by your phone.'
          : 'No phone can reach this PC from away yet. At home, on the same Wi-Fi, open Network Neighborhood on the phone and press Connect once.',
        connecting: 'Connecting to the service…',
        refused: 'The service refused this PC. Its setup secret is wrong.',
        offline: "Can't reach the service. Trying again…",
      }[s.cloudState];
    $('#anywhereState').classList.toggle('alert', s.anywhere && s.cloudState === 'online' && !s.devices.length);
    $('#pairHeadline').textContent = !s.enabled ? 'Phone connection is off'
      : s.devices.length ? `Ready for ${s.devices.map((d) => d.name).join(', ')}` : 'Set up your phone';
    $('#pairedList').classList.toggle('hidden', !s.devices.length);
    $('#pairedList').replaceChildren(...s.devices.map((d) => h('li', {},
      h('span', { text: d.name }),
      h('button', { type: 'button', class: 'small', text: 'Remove', title: 'Also changes the code: other phones need the new one', onclick: () => remote.removeDevice(d.id) }))));
    $('#pairWarning').classList.toggle('hidden', !s.publicNetwork);
    $('#pairWarning').textContent = s.publicNetwork
      ? `Your phone is blocked: Windows has "${s.publicNetwork}" set to Public. Open Windows Settings > ` +
        'Network & Internet > Wi-Fi, click the network and choose Private.'
      : '';
    $('#pairStatus').classList.toggle('ok', !s.error);
    $('#pairStatus').textContent = s.error || (s.enabled ? 'Waiting for your phone…' : 'Tick the box below to let your phone connect.');
  };
  const link = (phone) => {
    if (!phone) return;
    const same = $('#addr').value === phone.address && $('#code').value === phone.token;
    if (same && ws && ws.readyState === WebSocket.OPEN) return;
    $('#addr').value = phone.address;
    $('#code').value = phone.token;
    connectFromForm();
  };
  remote.onStatus(showStatus);
  remote.status().then(showStatus);
  remote.onPhone(link);
  remote.phone().then(link);
  $('#pairOn').addEventListener('change', (e) => remote.enable(e.target.checked));
  $('#pairNew').addEventListener('click', () => { how.open = true; remote.newCode(); });
  $('#anywhereOn').addEventListener('change', (e) => remote.anywhere(e.target.checked));
}

/**
 * Desktop app only: looks for the phone on the network, since its address changes whenever it
 * rejoins the Wi-Fi. Runs once on start, and from the "Find my phone" button.
 */
function setupFind() {
  const desk = window.win95Desktop;
  if (!desk || !desk.findPhones || desk.remote) return; // a linking phone says where it is
  $('#findRow').classList.remove('hidden');
  const result = $('#findResult');
  const use = (addr) => {
    $('#addr').value = addr;
    result.replaceChildren(document.createTextNode(`Using ${addr}.`));
    $('#code').focus();
  };
  async function find(auto) {
    $('#findBtn').disabled = true;
    result.textContent = 'Looking on this network…';
    let found = [];
    try { found = await desk.findPhones(); } catch { /* treat as none */ }
    $('#findBtn').disabled = false;
    const current = normalizeAddr($('#addr').value);
    if (!found.length) {
      result.textContent = auto ? '' : 'No phone found. Is "Allow my PC to connect" on, and the phone on this Wi-Fi?';
      return;
    }
    if (found.includes(current)) {
      result.textContent = auto ? '' : `Your phone is at ${current}.`;
      return;
    }
    if (!current && found.length === 1) { use(found[0]); return; }
    result.replaceChildren(document.createTextNode(found.length === 1 ? 'Found a phone: ' : 'Found phones: '));
    for (const addr of found) {
      result.append(h('button', { type: 'button', class: 'link', text: addr, onclick: () => use(addr) }), ' ');
    }
  }
  $('#findBtn').addEventListener('click', () => find(false));
  find(true);
}

init();
