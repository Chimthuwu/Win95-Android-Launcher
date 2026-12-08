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

/** Using the phone from the PC (see "Using the phone from the PC" below). */
const R = {
  features: new Set(), // what this phone's launcher supports, from welcome
  state: null,         // the phone's windows, Start menu and screen, from `state`
  startOpen: false,
  sub: null,           // open Start submenu: 'programs' | 'settings'
  menu: null,          // context menu in the preview: {x, y, entries}
  mode: 'edit',        // 'edit' (desktop preview) | 'live' (the phone's real screen)
  framePending: false,
  frameWatchdog: null,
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
  fsFailAll('The connection to the phone was lost.');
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
  setMode('edit');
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
      R.features = new Set(Array.isArray(msg.features) ? msg.features : []);
      R.state = null;
      R.startOpen = false;
      R.menu = null;
      $('#modeBar').classList.toggle('hidden', !R.features.has('screen'));
      $('#phoneKeys').classList.toggle('hidden', !R.features.has('actions'));
      R.framePending = false;
      if (R.mode === 'live') setMode(R.features.has('screen') ? 'live' : 'edit');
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
    case 'state':
      onState(msg);
      break;
    case 'frame':
      onFrame(msg);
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

  // A docked Programs bar sits beside the desktop on the phone: draw it so the preview lines up.
  const barW = L.barW || 0;
  const barLeft = L.barSide === 'left';
  phone.style.width = L.desktopW + barW + 'px';
  phone.style.height = totalH + 'px';
  phone.replaceChildren();

  const desk = h('div', { class: 'p-desk', style: `height:${L.desktopH}px;background:${t.wallpaper}` });
  desk.addEventListener('pointerdown', (e) => {
    if (e.target !== desk) return;
    if (closePreviewMenus()) return;
    S.selected = null; renderPhone(); renderSelected(); renderLists();
  });
  desk.addEventListener('contextmenu', (e) => {
    e.preventDefault();
    if (e.target !== desk || !R.features.has('actions')) return;
    openMenu(e, desktopMenu());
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
    icon.addEventListener('contextmenu', (e) => {
      e.preventDefault();
      S.selected = slot.id;
      renderSelected();
      renderLists();
      openMenu(e, iconMenu(slot.id));
    });
    desk.append(icon);
  }

  const taskbar = h(
    'div',
    { class: 'p-taskbar', style: `height:${L.taskbar + L.nav}px` },
    h('div', { class: 'raised p-start' + (R.startOpen ? ' on' : ''), title: 'Open the Start menu on your phone', onclick: toggleStart }, flagSvg(), 'Start'),
    taskButtons(),
    h('div', {
      class: 'p-tray',
      title: R.features.has('actions') ? 'Date/Time Properties' : '',
      text: new Date().toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' }),
      onclick: () => { if (R.features.has('actions')) act('dateTime'); },
    }),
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
  addPhoneOverlays(phone, desk);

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

let lastIconTap = { id: null, at: 0 };

function startIconDrag(e, id, node, hint) {
  if (e.button !== 0) return; // right-click: the context menu
  e.preventDefault();
  if (closePreviewMenus()) return;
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
      // Double-click opens it on the phone, like double-clicking an icon on a PC.
      const now = Date.now();
      if (lastIconTap.id === id && now - lastIconTap.at < 450) {
        lastIconTap = { id: null, at: 0 };
        send({ type: 'launch', id });
        note('Opening ' + labelOf(id) + ' on your phone…');
      } else {
        lastIconTap = { id, at: now };
      }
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
  const qr = qrcode(0, 'M');
  qr.addData(url);
  qr.make();
  $('#installQr').src = qr.createDataURL(5, 0);
  $('#installLink').href = url;
  $('#installLink').textContent = url.length > 40 ? 'Direct link' : url;
  $('#installWhere').textContent = where;
  $('#install').classList.remove('hidden');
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
  try {
    for (const file of files) {
      let offset = 0;
      do {
        const slice = new Uint8Array(await file.slice(offset, offset + FS_CHUNK).arrayBuffer());
        const last = offset + slice.length >= file.size;
        await fsRequest({ type: 'fs.write', path: fsJoin(dir, file.name), offset, data: bytesToB64(slice), last });
        offset += slice.length;
        sent += slice.length;
        fsProgress('Sending ' + file.name + ' to the phone…  ' + fsSize(offset) + ' of ' + fsSize(file.size), sent / total);
      } while (offset < file.size);
      done++;
    }
    fsStatus('Sent ' + done + ' file(s) to ' + fsDos(dir) + '.');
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
    const w = dlWin.querySelector('.window');
    w.style.left = w.style.top = '0px';
    dlWin.classList.remove('hidden');
    // Sit just left of the "Install on your phone" window, tops lined up; centred if there's no room.
    const inst = $('#install');
    if (inst.classList.contains('hidden')) return;
    const r = w.getBoundingClientRect();
    const i = inst.getBoundingClientRect();
    const left = i.left - 8 - r.width;
    if (left < 8) return;
    w.style.left = (left - r.left) + 'px';
    w.style.top = (Math.max(8, i.top) - r.top) + 'px';
  };
  const closeDl = () => dlWin.classList.add('hidden');
  dlWin.querySelectorAll('[data-close]').forEach((b) => b.addEventListener('click', closeDl));
  dlWin.addEventListener('click', (e) => { if (e.target === dlWin) closeDl(); });
  window.addEventListener('keydown', (e) => { if (e.key === 'Escape') closeDl(); });
  makeDraggable(dlWin.querySelector('.window'), dlWin.querySelector('.titlebar'));
  $('#dlBtn').addEventListener('click', openDl);
  $('#smDownloads').addEventListener('click', openDl);
  $('#dlBtn').classList.remove('hidden');
  $('#smDownloads').classList.remove('hidden');

  if (v && v.versionName) $('#dlApkInfo').textContent = 'version ' + v.versionName;
  const dl = await get('download.json');
  if (dl && /^https:\/\//.test(dl.url || '')) {
    $('#dlExe').href = dl.url;
    $('#dlExeInfo').textContent = 'version ' + dl.version + (dl.size ? ', ' + Math.round(dl.size / 1048576) + ' MB' : '');
  } else {
    $('#dlExe').classList.add('hidden');
  }
}

/** Lets a window be moved by dragging [handle] (mouse, pen or touch); kept on screen. */
function makeDraggable(win, handle) {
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

// ---------------------------------------------------------------------------------------------
// Using the phone from the PC: Start menu, taskbar, icon menus, and the live screen
// ---------------------------------------------------------------------------------------------

/** Ask the phone's launcher to do something (LauncherViewModel.remoteAction). */
function act(name, extra = {}) {
  send({ type: 'action', name, ...extra });
}

let noteTimer = null;
/** A short message under the phone preview. */
function note(text) {
  const el = $('#stageNote');
  el.textContent = text;
  el.classList.remove('hidden');
  clearTimeout(noteTimer);
  noteTimer = setTimeout(() => el.classList.add('hidden'), 3500);
}

function needsUpdate() {
  note('Update the launcher on your phone (Start > Settings > Windows Update) to use this from your PC.');
}

function onState(msg) {
  R.state = msg;
  R.startOpen = !!msg.startOpen;
  if (!R.startOpen) R.sub = null;
  if (!S.dragging) renderPhone();
}

function toggleStart(e) {
  if (e) e.stopPropagation();
  if (!R.features.has('actions')) { needsUpdate(); return; }
  R.menu = null;
  R.startOpen = !R.startOpen; // shown at once; the phone's state confirms it
  R.sub = null;
  act('start');
  renderPhone();
}

/** Closes the preview's Start menu or context menu. Returns true if one was open. */
function closePreviewMenus() {
  if (!R.startOpen && !R.menu) return false;
  if (R.startOpen) act('closeMenus');
  R.startOpen = false;
  R.sub = null;
  R.menu = null;
  renderPhone();
  return true;
}

/** Run a menu entry: close the menus here (the phone closes its own) and do it. */
function pick(fn) {
  R.startOpen = false;
  R.sub = null;
  R.menu = null;
  fn();
  renderPhone();
}

function appIds() {
  return [...S.items.values()]
    .filter((i) => i.kind === 'app')
    .sort((a, b) => a.label.localeCompare(b.label, undefined, { sensitivity: 'base' }))
    .map((i) => i.id);
}

function programMenu(id) {
  return [
    { label: 'Open', bold: true, run: () => act('open', { id }) },
    '-',
    { label: 'Create Shortcut', run: () => act('createShortcut', { id }) },
    { label: 'Uninstall...', run: () => act('uninstall', { id }) },
    '-',
    { label: 'Properties', run: () => act('appInfo', { id }) },
  ];
}

function desktopMenu() {
  return [
    { label: 'New Folder', icon: 'icons/folder.png', run: () => act('newFolder') },
    '-',
    { label: 'Line Up Icons', run: () => act('lineUp') },
    { label: 'Refresh', run: () => { act('refresh'); send({ type: 'getItems' }); } },
    '-',
    { label: 'Properties', bold: true, run: () => act('display') },
  ];
}

function iconMenu(id) {
  const open = { label: 'Open', bold: true, run: () => send({ type: 'launch', id }) };
  if (!R.features.has('actions')) return [open, '-', { label: 'Delete', run: () => removeFromDesktop(id) }];
  if (id.startsWith('app:')) {
    return [
      open,
      '-',
      { label: 'Delete', run: () => removeFromDesktop(id) },
      { label: 'Uninstall...', run: () => act('uninstall', { id }) },
      '-',
      { label: 'Properties', run: () => act('appInfo', { id }) },
    ];
  }
  return [open];
}

/** A context menu at the mouse, in phone coordinates. */
function openMenu(e, entries) {
  const rect = $('#phone').getBoundingClientRect();
  R.startOpen = false;
  R.menu = { x: (e.clientX - rect.left) / S.scale, y: (e.clientY - rect.top) / S.scale, entries };
  renderPhone();
}

function menuEntries(entries, onSub) {
  return entries.map((en) => {
    if (en === '-') return h('div', { class: 'p-msep' });
    const row = h('div', { class: 'p-mi' + (en.bold ? ' bold' : '') + (en.sub ? ' sub' : '') + (en.sub && R.sub === en.sub ? ' open' : '') },
      en.icon ? h('img', { src: en.icon, alt: '' }) : h('span', { class: 'p-noicon' }),
      h('span', { text: en.label }));
    if (en.sub) {
      row.addEventListener('click', (ev) => { ev.stopPropagation(); onSub(en.sub); });
      row.addEventListener('pointerenter', () => { if (R.sub !== en.sub) onSub(en.sub); });
    } else {
      row.addEventListener('click', (ev) => { ev.stopPropagation(); pick(en.run); });
      if (onSub) row.addEventListener('pointerenter', () => { if (R.sub && !en.keepSub) onSub(null); });
      if (en.menu) {
        row.addEventListener('contextmenu', (ev) => { ev.preventDefault(); ev.stopPropagation(); openMenu(ev, en.menu); });
      }
    }
    return row;
  });
}

const START_ENTRIES = [
  { label: 'Programs', icon: 'icons/folder.png', sub: 'programs' },
  { label: 'Settings', icon: 'icons/drive.png', sub: 'settings' },
  { label: 'Documents', icon: 'icons/file_text.png', run: () => act('documents') },
  { label: 'Find', run: () => act('find') },
  { label: 'Help', run: () => act('help') },
  { label: 'Run...', run: () => act('run') },
  '-',
  { label: 'Shut Down...', run: () => act('shutDownDialog') },
];

const SETTINGS_ENTRIES = [
  { label: 'Control Panel', run: () => act('controlPanel') },
  { label: 'Display...', run: () => act('display') },
  { label: 'Icons...', run: () => act('icons') },
  { label: 'Lock Screen...', run: () => act('lockScreen') },
  { label: 'Network...', run: () => act('network') },
  { label: 'Default Home App...', run: () => act('defaultHome') },
  { label: 'Windows Update...', run: () => act('windowsUpdate') },
  '-',
  { label: 'About Windows...', run: () => act('about') },
];

function programEntries() {
  const list = appIds().map((id) => ({
    label: labelOf(id),
    icon: iconSrc(id),
    keepSub: true,
    run: () => act('open', { id }),
    menu: programMenu(id),
  }));
  return [
    { label: 'My Computer', icon: baseIconSrc('sys:computer') || undefined, keepSub: true, run: () => act('myComputer') },
    { label: 'MS-DOS Prompt', keepSub: true, run: () => act('dos') },
    '-',
    ...list,
  ];
}

function startMenuEl() {
  const L = layout();
  const bottom = L.taskbar + L.nav - 4;
  const setSub = (sub) => { R.sub = sub; renderPhone(); };
  const menu = h('div', { class: 'p-menu p-startmenu window', style: `left:2px;bottom:${bottom}px` },
    h('div', { class: 'p-banner' }, h('span', {}, h('b', { text: 'Windows' }), '95')),
    h('div', { class: 'p-items' }, ...menuEntries(START_ENTRIES, setSub)));
  menu.addEventListener('pointerdown', (e) => e.stopPropagation());
  const out = [menu];
  if (R.sub) {
    const entries = R.sub === 'programs' ? programEntries() : SETTINGS_ENTRIES;
    const sub = h('div', {
      class: 'p-menu p-submenu window',
      style: `left:${R.sub === 'programs' ? 120 : 190}px;bottom:${bottom}px;max-height:${L.desktopH - 8}px;max-width:${L.desktopW - 124}px`,
    }, ...menuEntries(entries, null));
    sub.addEventListener('pointerdown', (e) => e.stopPropagation());
    out.push(sub);
  }
  return out;
}

function contextMenuEl() {
  const L = layout();
  const m = h('div', { class: 'p-menu window' }, ...menuEntries(R.menu.entries, null));
  m.addEventListener('pointerdown', (e) => e.stopPropagation());
  m.style.left = Math.max(2, Math.min(R.menu.x, L.desktopW - 190)) + 'px';
  m.style.top = Math.max(2, Math.min(R.menu.y, L.desktopH + L.taskbar - 40 - 34 * R.menu.entries.length)) + 'px';
  return m;
}

function taskButtons() {
  const wrap = h('div', { class: 'p-tasks' });
  const st = R.state;
  if (!st || st.screen !== 'Desktop') return wrap;
  for (const w of st.windows || []) {
    const b = h('div', { class: 'raised p-task' + (w.focused ? ' on' : ''), title: w.title }, h('span', { text: w.title }));
    b.addEventListener('click', () => { closePreviewMenus(); act('winToggle', { win: w.id }); });
    b.addEventListener('contextmenu', (e) => {
      e.preventDefault();
      openMenu(e, [
        { label: 'Restore', run: () => act('winFront', { win: w.id }) },
        { label: 'Minimize', run: () => act('winMinimize', { win: w.id }) },
        '-',
        { label: 'Close', bold: true, run: () => act('winClose', { win: w.id }) },
      ]);
    });
    wrap.append(b);
  }
  return wrap;
}

/** Start menu, context menu and what the phone is busy with, drawn over the preview. */
function addPhoneOverlays(phone, desk) {
  const st = R.state;
  if (st && st.screen && st.screen !== 'Desktop') {
    const cover = h('div', { class: 'p-cover' + (st.screen === 'Dos' ? ' dos' : '') });
    if (st.screen === 'SafeToTurnOff') {
      cover.append(h('div', { text: "It's now safe to turn off your computer." }),
        h('button', { text: 'Start Windows again', onclick: () => act('restart') }));
    } else if (st.screen === 'Dos') {
      cover.append(h('div', { text: 'The phone is in MS-DOS mode.' }),
        h('div', { class: 'modebar' },
          R.features.has('screen') ? h('button', { text: 'Type in it (Live screen)', onclick: () => setMode('live') }) : null,
          h('button', { text: 'Back to Windows', onclick: () => act('wake') })));
    } else {
      cover.append(h('div', { text: 'Starting Windows 95...' }));
    }
    desk.append(cover);
    return;
  }
  if (st && st.visible === false) {
    desk.append(h('div', { class: 'p-note' },
      h('span', { text: 'Your phone is showing another app.' }),
      h('button', { text: 'Go Home', onclick: () => act('home') })));
  }
  const open = st ? (st.windows || []).filter((w) => !w.minimized) : [];
  if (open.length && st.visible !== false && !R.startOpen && !R.menu) {
    const top = open[open.length - 1];
    desk.append(h('div', { class: 'p-note', style: 'top:auto;bottom:0;border-top:1px solid #000;border-bottom:0' },
      h('span', { text: `"${top.title}" is open on the phone.` }),
      R.features.has('screen') ? h('button', { text: 'Use it', onclick: () => setMode('live') }) : null,
      h('button', { text: 'Close', onclick: () => act('winClose', { win: top.id }) })));
  }
  if (R.startOpen) phone.append(...startMenuEl());
  if (R.menu) phone.append(contextMenuEl());
}

// ---- live screen ----

function setMode(mode) {
  if (mode === 'live' && !R.features.has('screen')) mode = 'edit';
  R.mode = mode;
  $('#modeEdit').classList.toggle('pressed', mode === 'edit');
  $('#modeLive').classList.toggle('pressed', mode === 'live');
  $('#phoneBox').classList.toggle('hidden', mode === 'live');
  $('#liveBox').classList.toggle('hidden', mode !== 'live');
  if (mode === 'live') {
    closePreviewMenus();
    requestFrame();
  } else {
    fit();
  }
}

function requestFrame() {
  if (R.mode !== 'live' || R.framePending || !ws) return;
  R.framePending = true;
  send({ type: 'frame' });
  clearTimeout(R.frameWatchdog);
  // A reply lost to a reconnect would stop the picture for good: ask again after a while.
  R.frameWatchdog = setTimeout(() => { R.framePending = false; requestFrame(); }, 4000);
}

function onFrame(msg) {
  R.framePending = false;
  clearTimeout(R.frameWatchdog);
  if (R.mode !== 'live') return;
  $('#liveOff').classList.toggle('hidden', !msg.off);
  if (!msg.off && (msg.jpg || msg.png)) {
    $('#liveImg').src = msg.jpg ? 'data:image/jpeg;base64,' + msg.jpg : 'data:image/png;base64,' + msg.png;
  }
  setTimeout(requestFrame, msg.off ? 1000 : 60);
}

function setupRemote() {
  $('#modeEdit').addEventListener('click', () => setMode('edit'));
  $('#modeLive').addEventListener('click', () => setMode('live'));
  $('#pBack').addEventListener('click', () => act('back'));
  $('#pHome').addEventListener('click', () => act('home'));
  $('#pNotif').addEventListener('click', () => act('notifications'));
  $('#liveHome').addEventListener('click', () => act('home'));

  const img = $('#liveImg');
  const at = (e) => {
    const r = img.getBoundingClientRect();
    return { x: (e.clientX - r.left) / r.width, y: (e.clientY - r.top) / r.height };
  };
  let down = false;
  let moveQueued = null;
  const flushMove = () => {
    if (moveQueued && down) send({ type: 'touch', action: 'move', ...moveQueued });
    moveQueued = null;
  };
  img.addEventListener('pointerdown', (e) => {
    if (e.button !== 0) return;
    e.preventDefault();
    img.setPointerCapture(e.pointerId);
    down = true;
    send({ type: 'touch', action: 'down', ...at(e) });
  });
  img.addEventListener('pointermove', (e) => {
    if (!down) return;
    if (!moveQueued) requestAnimationFrame(flushMove);
    moveQueued = at(e);
  });
  const up = (e) => {
    if (!down) return;
    flushMove();
    down = false;
    send({ type: 'touch', action: e.type === 'pointercancel' ? 'cancel' : 'up', ...at(e) });
  };
  img.addEventListener('pointerup', up);
  img.addEventListener('pointercancel', up);
  // Right-click = press and hold (the phone's context menus).
  img.addEventListener('contextmenu', (e) => {
    e.preventDefault();
    if (down) return;
    const p = at(e);
    send({ type: 'touch', action: 'down', ...p });
    setTimeout(() => send({ type: 'touch', action: 'up', ...p }), 700);
  });
  let wheel = 0;
  let wheelAt = null;
  let wheelTimer = null;
  img.addEventListener('wheel', (e) => {
    e.preventDefault();
    if (down) return;
    wheel += e.deltaY * (e.deltaMode === 1 ? 16 : e.deltaMode === 2 ? 400 : 1);
    wheelAt = at(e);
    if (wheelTimer) return;
    wheelTimer = setTimeout(() => {
      const r = img.getBoundingClientRect();
      if (r.height) send({ type: 'scroll', ...wheelAt, dy: Math.max(-0.6, Math.min(0.6, wheel / r.height)) });
      wheel = 0;
      wheelTimer = null;
    }, 120);
  }, { passive: false });

  const NAMED = new Set(['Enter', 'Backspace', 'Delete', 'Tab', 'Escape', 'ArrowLeft', 'ArrowRight', 'ArrowUp', 'ArrowDown', 'Home', 'End']);
  const typingHere = () => /^(INPUT|TEXTAREA|SELECT)$/.test((document.activeElement || {}).tagName || '');
  window.addEventListener('keydown', (e) => {
    if (R.mode !== 'live' || typingHere() || e.ctrlKey || e.metaKey || e.altKey) return;
    if (e.key.length === 1) {
      send({ type: 'type', text: e.key });
      e.preventDefault();
    } else if (NAMED.has(e.key)) {
      send({ type: 'key', key: e.key });
      e.preventDefault();
    }
  });
  window.addEventListener('paste', (e) => {
    if (R.mode !== 'live' || typingHere()) return;
    const text = (e.clipboardData && e.clipboardData.getData('text')) || '';
    if (text) send({ type: 'type', text: text.slice(0, 2000) });
    e.preventDefault();
  });
}

function init() {
  buildThemeTab();
  setupInstall();
  setupTaskbar();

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
    if (S.tab === 'files' && !FS.loaded) fsOpen(FS.path);
  });

  setupFiles();
  setupRemote();

  $('#appSearch').addEventListener('input', (e) => { S.appFilter = e.target.value; renderLists(); });

  window.addEventListener('resize', fit);
  window.addEventListener('keydown', (e) => {
    const typing = /^(INPUT|TEXTAREA)$/.test((document.activeElement || {}).tagName || '');
    if (R.mode === 'live') return; // keys go to the phone (setupRemote)
    if (!typing && e.key === 'Escape' && closePreviewMenus()) return;
    if (!typing && (e.key === 'Delete' || e.key === 'Backspace') && S.selected && S.config && onDesktop(S.selected)) {
      removeFromDesktop(S.selected);
    }
  });

  // keep the preview clock honest
  setInterval(() => { if (!S.dragging) renderPhone(); }, 30000);

  setupFind();

  // reconnect automatically to the last phone
  if (location.protocol !== 'https:' && $('#addr').value && $('#code').value) connectFromForm();
}

/**
 * Desktop app only: looks for the phone on the network, since its address changes whenever it
 * rejoins the Wi-Fi. Runs once on start, and from the "Find my phone" button.
 */
function setupFind() {
  const desk = window.win95Desktop;
  if (!desk || !desk.findPhones) return;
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
