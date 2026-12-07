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
  openSocket(addr, code);
}

function openSocket(addr, code) {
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
  if (!wantConnected) { show('connect'); return; }
  if (everConnected) {
    show('connect');
    setConnectStatus('Connection lost. Reconnecting…', true);
    reconnectTimer = setTimeout(() => openSocket(addr, code), 2000);
  } else {
    wantConnected = false;
    show('connect');
    setConnectStatus(lastError || 'Could not reach the phone. Is the bridge switched on, and are you on the same Wi-Fi?');
  }
}

function disconnect() {
  wantConnected = false;
  clearTimeout(reconnectTimer);
  if (ws) ws.close();
  show('connect');
  setConnectStatus('');
}

function send(obj) {
  if (ws && ws.readyState === WebSocket.OPEN) ws.send(JSON.stringify(obj));
}

function onMessage(msg) {
  switch (msg.type) {
    case 'welcome':
      S.welcome = msg;
      everConnected = true;
      $('#deviceName').textContent = (msg.device && msg.device.name) || 'Phone';
      setLive(true);
      clearInterval(pingTimer);
      pingTimer = setInterval(() => send({ type: 'ping' }), 15000);
      show('editor');
      break;
    case 'layout':
      S.layout = msg;
      renderAll();
      break;
    case 'items':
      S.items = new Map(msg.items.map((i) => [i.id, i]));
      renderAll();
      break;
    case 'config':
      applyIncoming(msg.config);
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

function applyIncoming(cfg) {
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
  edit((cfg) => {
    let me = cfg.desktop.find((s) => s.id === id);
    if (!me) { me = { id, col: -1, row: -1 }; cfg.desktop.push(me); }
    const occupant = cfg.desktop.find((s) => s.id !== id && s.col === col && s.row === row);
    if (occupant && occupant.id === 'sys:bin' && id.startsWith('app:')) {
      cfg.desktop = cfg.desktop.filter((s) => s.id !== id);
      return;
    }
    const taken = new Set(cfg.desktop.filter((s) => s.id !== id && s.col >= 0).map((s) => s.col + ',' + s.row));
    const [c, r] = taken.has(col + ',' + row) ? nearestFree(col, row, taken) : [col, row];
    me.col = c;
    me.row = r;
  });
}

function removeFromDesktop(id) {
  edit((cfg) => { cfg.desktop = cfg.desktop.filter((s) => s.id !== id); });
}

function addToDesktop(id) {
  const taken = new Set(S.config.desktop.filter((s) => s.col >= 0).map((s) => s.col + ',' + s.row));
  const [c, r] = nearestFree(0, 0, taken);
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
  if (!S.config) return;
  const L = layout();
  const phone = $('#phone');
  const t = S.config.theme;
  const totalH = L.desktopH + L.taskbar + L.nav;

  phone.style.width = L.desktopW + 'px';
  phone.style.height = totalH + 'px';
  phone.replaceChildren();

  const desk = h('div', { class: 'p-desk', style: `height:${L.desktopH}px;background:${t.wallpaper}` });
  desk.addEventListener('pointerdown', (e) => {
    if (e.target === desk) { S.selected = null; renderPhone(); renderSelected(); renderLists(); }
  });

  const hint = h('div', { class: 'p-cell-hint', style: `width:${L.cellW}px;height:${L.cellH}px` });
  desk.append(hint);

  for (const slot of S.config.desktop) {
    if (slot.col < 0 || slot.row < 0 || slot.col >= L.cols || slot.row >= L.rows) continue;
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

  phone.append(desk, taskbar);

  // drop target for rows dragged in from the Apps tab
  phone.ondragover = (e) => { e.preventDefault(); };
  phone.ondrop = (e) => {
    e.preventDefault();
    const id = e.dataTransfer.getData('text/plain');
    if (!id || !S.items.has(id)) return;
    const rect = phone.getBoundingClientRect();
    const [col, row] = cellAt((e.clientX - rect.left) / S.scale, (e.clientY - rect.top) / S.scale);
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

function startIconDrag(e, id, node, hint) {
  e.preventDefault();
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
  const availW = stage.clientWidth - 48;
  const availH = stage.clientHeight - 48;
  if (availW <= 0 || availH <= 0) return;
  S.scale = Math.min(availW / L.desktopW, availH / totalH, 1.6);
  phone.style.transform = `scale(${S.scale})`;
  box.style.width = L.desktopW * S.scale + 'px';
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
    box.append(h('p', { class: 'hint', text: 'Click an icon on the phone to rename it, change its icon, or remove it.' }));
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
      h('div', {}, h('b', { text: it.label }), h('div', { class: 'hint', text: it.kind === 'sys' ? 'Built-in' : 'App' })),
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

// Where the APK can be downloaded from, if anywhere:
//  * Electron: the desktop app serves it on the Wi-Fi network and tells us the URL (preload.js).
//  * Hosted on https (windows-95.pages.dev): the APK is published next to this page.
//  * Served by the phone itself: the launcher is already installed, so no panel.
async function setupInstall() {
  let url = null;
  let where = '';
  const desk = window.win95Desktop;
  if (desk && typeof desk.installInfo === 'function') {
    const info = await desk.installInfo().catch(() => null);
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
  const qr = qrcode(0, 'M');
  qr.addData(url);
  qr.make();
  $('#installQr').src = qr.createDataURL(5, 0);
  $('#installLink').href = url;
  $('#installLink').textContent = url.length > 40 ? 'Direct link' : url;
  $('#installWhere').textContent = where;
  $('#install').classList.remove('hidden');
}

function init() {
  buildThemeTab();
  setupInstall();

  // Opened from the phone itself (http://<phone-ip>:8095)? Then the address is already known.
  const hosted = location.protocol === 'http:' && !!location.host;
  $('#addr').value = hosted ? location.host : normalizeAddr(localStorage.getItem('addr') || '');
  $('#addrRow').classList.toggle('hidden', hosted);
  $('#code').value = localStorage.getItem('code') || '';
  $('#connectBtn').addEventListener('click', connectFromForm);
  $('#code').addEventListener('keydown', (e) => { if (e.key === 'Enter') connectFromForm(); });
  $('#addr').addEventListener('keydown', (e) => { if (e.key === 'Enter') connectFromForm(); });
  $('#disconnectBtn').addEventListener('click', disconnect);

  $('#tabs').addEventListener('click', (e) => {
    const tab = e.target.closest('[data-tab]');
    if (!tab) return;
    S.tab = tab.dataset.tab;
    document.querySelectorAll('.tab').forEach((b) => b.classList.toggle('active', b === tab));
    document.querySelectorAll('.tabpage').forEach((p) => p.classList.toggle('hidden', p.id !== 'tab-' + S.tab));
  });

  $('#appSearch').addEventListener('input', (e) => { S.appFilter = e.target.value; renderLists(); });

  window.addEventListener('resize', fit);
  window.addEventListener('keydown', (e) => {
    const typing = /^(INPUT|TEXTAREA)$/.test((document.activeElement || {}).tagName || '');
    if (!typing && (e.key === 'Delete' || e.key === 'Backspace') && S.selected && S.config && onDesktop(S.selected)) {
      removeFromDesktop(S.selected);
    }
  });

  // keep the preview clock honest
  setInterval(() => { if (!S.dragging) renderPhone(); }, 30000);

  // reconnect automatically to the last phone
  if (location.protocol !== 'https:' && $('#addr').value && $('#code').value) connectFromForm();
}

init();
