// The PC side of "control my PC from the phone": settings, the pairing server, the hidden
// screen-sharing window, and the banner that shows while a phone is controlling the PC. The settings
// are shown in the app's one window (web/), which also edits the phone once it has linked.
// Off until the user ticks the box there.
const { app, BrowserWindow, desktopCapturer, ipcMain, screen } = require('electron');
const fs = require('fs');
const os = require('os');
const { execFile } = require('child_process');
const path = require('path');
const p = require('./protocol');
const { createServer } = require('./server');
const { createInput } = require('./input');
const { lanAddress } = require('../install-server');

function createAgent({ input = createInput(), port = p.PORT, onChange = () => {} } = {}) {
  const file = path.join(app.getPath('userData'), 'remote.json');
  let settings = { enabled: false, code: p.newCode() };
  try {
    const saved = JSON.parse(fs.readFileSync(file, 'utf8'));
    if (p.normalizeCode(saved.code).length === 16) settings = { enabled: !!saved.enabled, code: p.normalizeCode(saved.code) };
  } catch { /* first run */ }
  const save = () => fs.writeFileSync(file, JSON.stringify(settings));

  let server = null;
  let host = null;
  let page = null; // the app window's webContents
  let phone = null; // {address, token} of the phone that linked, kept only while running
  let banner = null;
  let connected = false;
  let error = '';
  let publicNetwork = ''; // its name, when Windows has it as Public: the firewall then blocks the phone
  let checking = false;
  let nextId = 1;
  const pending = new Map(); // id -> {resolve, reject}

  const secure = (preload) => ({ contextIsolation: true, nodeIntegration: false, sandbox: true, preload: path.join(__dirname, preload) });
  const lockDown = (win) => {
    win.webContents.setWindowOpenHandler(() => ({ action: 'deny' }));
    win.webContents.on('will-navigate', (e) => e.preventDefault());
  };

  const status = () => ({
    enabled: settings.enabled,
    connected,
    code: p.formatCode(settings.code),
    name: os.hostname(),
    address: lanAddress(),
    publicNetwork,
    error,
  });

  const send = (channel, value) => { if (page && !page.isDestroyed()) page.send(channel, value); };

  function changed() {
    send('remote-status', status());
    onChange(status());
  }

  // Each check starts PowerShell and takes seconds, so: once at start, then only when the user comes
  // back to the window (as they do after changing the setting). Never on a timer.
  function checkNetwork() {
    if (checking || !server) return;
    const address = lanAddress();
    if (process.platform !== 'win32' || !/^[\d.]+$/.test(address || '')) return;
    const query = `$n = Get-NetConnectionProfile -InterfaceIndex (Get-NetIPAddress -IPAddress ${address}).InterfaceIndex; ` +
      "if ($n.NetworkCategory -eq 'Public') { $n.Name }";
    checking = true;
    execFile('powershell.exe', ['-NoProfile', '-NonInteractive', '-Command', query], { windowsHide: true }, (failed, out) => {
      checking = false;
      const name = failed || !server ? '' : out.trim();
      if (name === publicNetwork) return;
      publicNetwork = name;
      changed();
    });
  }

  function showBanner(on) {
    if (on && !banner) {
      const area = screen.getPrimaryDisplay().workArea;
      banner = new BrowserWindow({
        width: 380, height: 46, x: area.x + Math.round((area.width - 380) / 2), y: area.y,
        frame: false, resizable: false, minimizable: false, maximizable: false, skipTaskbar: true, alwaysOnTop: true,
        focusable: false, show: false, webPreferences: secure('panel-preload.js'),
      });
      lockDown(banner);
      banner.loadFile(path.join(__dirname, 'banner.html'));
      banner.once('ready-to-show', () => banner && banner.showInactive());
      banner.on('closed', () => { banner = null; });
    } else if (!on && banner) {
      banner.destroy();
      banner = null;
    }
  }

  async function answer(sdp) {
    if (!host) throw new Error('screen sharing is not running');
    await host.ready;
    const sources = await desktopCapturer.getSources({ types: ['screen'], thumbnailSize: { width: 0, height: 0 } });
    // The mouse is mapped onto the main screen, so that is the one to share.
    const primary = String(screen.getPrimaryDisplay().id);
    const source = sources.find((s) => s.display_id === primary) || sources[0];
    if (!source) throw new Error('no screen to capture');
    const id = nextId++;
    return new Promise((resolve, reject) => {
      pending.set(id, { resolve, reject });
      setTimeout(() => { if (pending.delete(id)) reject(new Error('screen sharing timed out')); }, 10000);
      host.window.webContents.send('offer', id, sdp, source.id);
    });
  }

  async function start() {
    error = '';
    if (server) return;
    const window = new BrowserWindow({ show: false, webPreferences: { ...secure('host-preload.js'), backgroundThrottling: false } });
    lockDown(window);
    host = { window, ready: window.loadFile(path.join(__dirname, 'host.html')) };
    const link = (address, token) => {
      phone = { address, token };
      send('remote-phone', phone);
    };
    server = createServer({ code: () => settings.code, answer, link, port });
    try {
      await server.start();
      checkNetwork();
    } catch (e) {
      error = e.code === 'EADDRINUSE' ? `Port ${port} is already in use.` : e.message;
      stop();
    }
  }

  function stop() {
    publicNetwork = '';
    if (server) server.stop();
    server = null;
    if (host) host.window.destroy();
    host = null;
    connected = false;
    phone = null;
    input.releaseAll();
    showBanner(false);
  }

  const fromHost = (e) => host && e.sender === host.window.webContents;

  ipcMain.on('remote-answer', (e, id, sdp, failure) => {
    if (!fromHost(e)) return;
    const w = pending.get(id);
    if (!w) return;
    pending.delete(id);
    if (sdp) w.resolve(sdp); else w.reject(new Error(failure || 'no answer'));
  });
  ipcMain.on('remote-input', (e, msg) => { if (fromHost(e)) input.handle(msg); });
  ipcMain.on('remote-state', (e, on) => {
    if (!fromHost(e)) return;
    connected = !!on;
    if (!connected) input.releaseAll();
    showBanner(connected);
    changed();
  });

  const disconnect = () => {
    if (host) host.window.webContents.send('drop');
    input.releaseAll();
  };

  async function enable(on) {
    settings.enabled = on;
    save();
    if (on) await start(); else stop();
    changed();
  }

  function newCode() {
    settings.code = p.newCode();
    phone = null;
    save();
    disconnect();
    changed();
  }

  app.on('browser-window-focus', () => checkNetwork());

  ipcMain.handle('remote-status', () => status());
  ipcMain.handle('remote-phone', () => phone);
  ipcMain.handle('remote-enable', (_e, on) => enable(!!on));
  ipcMain.handle('remote-new-code', () => newCode());
  ipcMain.handle('remote-disconnect', () => disconnect());

  return {
    status,
    enable,
    newCode,
    /** The window that shows the settings and edits the phone. */
    attach(webContents) { page = webContents; },
    /** Call once the app is ready: picks up where the user left it. */
    async resume() {
      if (settings.enabled) await start();
      changed();
    },
    stop() {
      stop();
      input.stop();
    },
  };
}

module.exports = { createAgent };
