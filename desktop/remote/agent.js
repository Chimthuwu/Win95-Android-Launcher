// The PC side of "control my PC from the phone": settings, the pairing server, the hidden
// screen-sharing window, and the banner that shows while a phone is controlling the PC. The settings
// are shown in the app's one window (web/), which also edits the phone once it has linked.
// Off until the user ticks the box there. "From anywhere" is a second box: it keeps a connection to
// the rendezvous service (cloud.js) for phones that have paired here on Wi-Fi.
const { app, BrowserWindow, desktopCapturer, ipcMain, powerMonitor, powerSaveBlocker, safeStorage, screen, shell } = require('electron');
const crypto = require('crypto');
const fs = require('fs');
const os = require('os');
const { execFile } = require('child_process');
const path = require('path');
const p = require('./protocol');
const identity = require('./identity');
const { createCloud } = require('./cloud');
const { createServer } = require('./server');
const { createInput } = require('./input');
const { createMedia } = require('./media');
const { readMacs } = require('./wake');
const { lanAddress } = require('../install-server');

const MAX_DEVICES = 10;

function createAgent({ input = createInput(), media = createMedia(), open = (url) => shell.openExternal(url), port = p.PORT, onChange = () => {}, onPhoneLink = () => {} } = {}) {
  const file = path.join(app.getPath('userData'), 'remote.json');

  // Secrets are stored encrypted for this Windows user (DPAPI). The fallback is
  // plaintext only where DPAPI is unavailable (dev/test); on Windows it encrypts.
  const hide = (s) => {
    try { return safeStorage.encryptString(String(s)).toString('base64'); } catch { return String(s); }
  };
  const reveal = (s) => { try { return s ? safeStorage.decryptString(Buffer.from(s, 'base64')) : ''; } catch { return ''; } };

  const validEcKey = (key) => {
    try {
      const k = crypto.createPublicKey({ key, format: 'pem' });
      return k.asymmetricKeyType === 'ec' && k.asymmetricKeyDetails && k.asymmetricKeyDetails.namedCurve === 'prime256v1';
    } catch { return false; }
  };

  let settings = { enabled: false, code: p.newCode() };
  try {
    const saved = JSON.parse(fs.readFileSync(file, 'utf8'));
    // The pairing code is encrypted at rest now; older files hold it in plaintext.
    const decrypted = reveal(saved.code);
    const storedCode = p.normalizeCode(decrypted).length === 16 ? decrypted : saved.code;
    if (p.normalizeCode(storedCode).length === 16) settings = { ...saved, enabled: !!saved.enabled, code: p.normalizeCode(storedCode) };
  } catch { /* first run */ }
  settings.devices = (Array.isArray(settings.devices) ? settings.devices : [])
    .filter((d) => d && typeof d.key === 'string' && d.key.length <= 200 && validEcKey(d.key));
  // Atomic write, with the pairing code encrypted at rest like every other secret.
  const save = () => {
    const tmp = file + '.tmp';
    fs.writeFileSync(tmp, JSON.stringify({ ...settings, code: hide(settings.code) }));
    fs.renameSync(tmp, file);
  };

  /** This PC's permanent key pair, made the first time it's needed. */
  function keys() {
    let privateKey = reveal(settings.privateKey);
    if (!privateKey) {
      const made = identity.newKeys();
      settings.publicKey = made.publicKey;
      settings.privateKey = hide(made.privateKey);
      privateKey = made.privateKey;
      save();
    }
    return { publicKey: settings.publicKey, privateKey };
  }

  // anywhere.json ({url, secret}) is how a deployed service is handed to the app: read once, stored
  // encrypted, deleted.
  const setup = path.join(app.getPath('userData'), 'anywhere.json');
  try {
    const given = JSON.parse(fs.readFileSync(setup, 'utf8').replace(/^\uFEFF/, ''));
    if (/^https:\/\//.test(given.url || '') && typeof given.secret === 'string' && given.secret) {
      try {
        settings.cloudUrl = given.url;
        settings.enroll = hide(given.secret);
        save();
      } finally {
        // Once read, the plaintext secret must not linger on disk for later launches.
        try { fs.unlinkSync(setup); } catch { /* already gone */ }
      }
    }
  } catch { /* nothing to import */ }
  const cloudReady = () => !!(settings.cloudUrl && reveal(settings.enroll));

  let server = null;
  let host = null;
  let page = null; // the app window's webContents
  let phone = null; // {address, token} of the phone that linked, kept only while running
  let phoneDeviceKey = null; // that phone's device key, to tell whose unpairing it is
  let banner = null;
  let connected = false;
  let awake = null; // keeps the display on while a phone is using it
  let macs = Promise.resolve([]); // for the phone to wake this PC with (wake.js)
  let error = '';
  let publicNetwork = ''; // its name, when Windows has it as Public: the firewall then blocks the phone
  let checking = false;
  let cloud = null;
  let cloudState = 'offline';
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
    qr: server && p.isLanAddress(lanAddress()) ? p.pairLink({ host: lanAddress(), port, code: settings.code, name: os.hostname() }) : '',
    publicNetwork,
    error,
    anywhereAvailable: cloudReady(), // no service deployed, no checkbox
    anywhere: !!settings.anywhere,
    cloudState,
    devices: settings.devices.map((d) => ({ id: identity.idOf(d.key), name: d.name })),
  });

  const send = (channel, value) => { if (page && !page.isDestroyed()) page.send(channel, value); };

  /**
   * Whoever needs the phone's bridge address the moment it links (My Briefcase sync).
   * The reason separates a session ending ('session-ended': remote control stopped,
   * app shutting down — the saved pairing must survive) from actually unpairing
   * ('unpaired': device removed or code changed — the saved pairing must go).
   */
  function notifyPhoneLink(reason) {
    try { onPhoneLink(phone, reason); } catch { /* a listener must not break pairing */ }
  }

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

  // After a wake-up from the phone nobody has touched the PC, so Windows would soon turn the screen off
  // and go back to sleep in the middle of being used.
  function stayAwake(on) {
    if (on && awake === null) awake = powerSaveBlocker.start('prevent-display-sleep');
    else if (!on && awake !== null) {
      powerSaveBlocker.stop(awake);
      awake = null;
    }
  }

  function showBanner(on) {
    stayAwake(on);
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

  // ---- which monitor the phone sees and points at

  let shown = null; // its display id; the main one until the phone picks another

  /** Left to right, so "next" on the phone goes the way the desk does. */
  const displays = () => screen.getAllDisplays().sort((a, b) => a.bounds.x - b.bounds.x || a.bounds.y - b.bounds.y);
  const current = () => displays().find((d) => d.id === shown) || screen.getPrimaryDisplay();
  const pixels = (d) => (process.platform === 'win32' ? screen.dipToScreenRect(null, d.bounds) : d.bounds);
  const where = () => p.area(pixels(current()), displays().map(pixels));

  /** What the host window needs to show the current monitor and label the phone's button. */
  async function view() {
    const all = displays();
    const display = current();
    const sources = await desktopCapturer.getSources({ types: ['screen'], thumbnailSize: { width: 0, height: 0 } });
    const source = sources.find((s) => s.display_id === String(display.id)) || sources[0];
    if (!source) throw new Error('no screen to capture');
    return { sourceId: source.id, n: all.findIndex((d) => d.id === display.id) + 1, of: all.length };
  }

  async function nextScreen() {
    const all = displays();
    shown = all[(all.findIndex((d) => d.id === current().id) + 1) % all.length].id;
    input.releaseAll();
    try {
      const v = await view();
      if (host) host.window.webContents.send('screen', v);
    } catch (e) {
      console.error('remote screen:', e.message);
    }
  }

  async function answer(sdp, iceServers = []) {
    if (!host) throw new Error('screen sharing is not running');
    await host.ready;
    const v = await view();
    const id = nextId++;
    return new Promise((resolve, reject) => {
      pending.set(id, { resolve, reject });
      setTimeout(() => { if (pending.delete(id)) reject(new Error('screen sharing timed out')); }, 10000);
      host.window.webContents.send('offer', id, sdp, v, iceServers);
    });
  }

  /** A phone that knows the pairing code and is on this network: remember its key, give it ours. */
  async function pair(device) {
    if (!device || typeof device.key !== 'string' || device.key.length > 200 || !validEcKey(device.key) || !safeStorage.isEncryptionAvailable()) return null;
    const name = String(device.name || 'Phone').slice(0, 60);
    settings.devices = [...settings.devices.filter((d) => d.key !== device.key), { key: device.key, name }].slice(-MAX_DEVICES);
    const { publicKey } = keys();
    save();
    if (cloud) cloud.devicesChanged();
    changed();
    return { pcKey: publicKey, cloud: cloudReady() ? settings.cloudUrl : '', macs: await macs };
  }

  function stopCloud() {
    if (cloud) cloud.stop();
    cloud = null;
    cloudState = 'offline';
  }

  /** Connected to the service only while both boxes are ticked. */
  function syncCloud() {
    const wanted = !!(server && settings.anywhere && cloudReady());
    if (!wanted) return stopCloud();
    if (cloud) return;
    cloud = createCloud({
      url: settings.cloudUrl,
      enroll: reveal(settings.enroll),
      identity: keys(),
      devices: () => settings.devices,
      answer,
      onState: (s) => { cloudState = s; changed(); },
    });
    cloud.start();
  }

  function setAnywhere(on) {
    settings.anywhere = on;
    save();
    if (!on) disconnect();
    syncCloud();
    changed();
  }

  /** The removed phone also knows the pairing code, so the code changes too, or it could still get
   *  in over Wi-Fi and pair itself again. Other phones stay allowed from away. */
  function removeDevice(deviceId) {
    const idOf = (key) => { try { return identity.idOf(key); } catch { return null; } };
    settings.devices = settings.devices.filter((d) => idOf(d.key) !== deviceId);
    settings.code = p.newCode();
    // Only the *currently linked* phone's removal unpairs briefcase sync;
    // removing some other old phone must not drop sync to the current one.
    const removedIsCurrent = phoneDeviceKey && idOf(phoneDeviceKey) === deviceId;
    if (removedIsCurrent) {
      phone = null;
      phoneDeviceKey = null;
      notifyPhoneLink('unpaired');
    } else {
      notifyPhoneLink('session-ended');
    }
    save();
    if (cloud) cloud.devicesChanged();
    if (removedIsCurrent) disconnect();
    changed();
  }

  async function start() {
    error = '';
    if (server) return;
    const window = new BrowserWindow({ show: false, webPreferences: { ...secure('host-preload.js'), backgroundThrottling: false } });
    lockDown(window);
    host = { window, ready: window.loadFile(path.join(__dirname, 'host.html')) };
    const link = (address, token, device) => {
      phone = { address, token };
      phoneDeviceKey = device && typeof device.key === 'string' ? device.key : null;
      send('remote-phone', phone);
      notifyPhoneLink('linked');
      return pair(device);
    };
    server = createServer({ code: () => settings.code, answer: (sdp) => answer(sdp), link, port });
    macs = readMacs();
    try {
      await server.start();
      checkNetwork();
      syncCloud();
    } catch (e) {
      error = e.code === 'EADDRINUSE' ? `Port ${port} is already in use.` : e.message;
      stop();
    }
  }

  function stop() {
    publicNetwork = '';
    stopCloud();
    if (server) server.stop();
    server = null;
    if (host) host.window.destroy();
    host = null;
    connected = false;
    phone = null;
    phoneDeviceKey = null;
    notifyPhoneLink('session-ended');
    input.releaseAll();
    media.stop();
    showBanner(false);
  }

  // After a click, tell the phone whether it landed in a text field, so it can bring up its keyboard.
  let looking = null;
  function lookForText() {
    clearTimeout(looking);
    looking = setTimeout(async () => {
      const on = await input.probe();
      if (on !== null && host) host.window.webContents.send('field', on);
    }, 180); // the app under the pointer needs a moment to change it
  }

  // A link alone opens in the window as it was, maybe small and behind: once the page is up, bring
  // the browser forward and full screen.
  let showing = null;
  function fullScreenYouTube(tries = 15) {
    clearTimeout(showing);
    showing = setTimeout(async () => {
      // On the monitor the phone is looking at.
      const r = pixels(current());
      if (await input.showYouTube({ x: r.x + r.width / 2, y: r.y + r.height / 2 }) === false && tries > 1 && server) fullScreenYouTube(tries - 1);
    }, 800);
  }

  // ---- the phone's remote pad: what's playing, each program's volume, the audio devices

  const tell = (msg) => { if (host) host.window.webContents.send('tell', msg); };
  media.onInfo((info) => tell({ t: 'np', ...info }));

  /** True if the message was for the remote pad. */
  function remotePad(msg) {
    if (!msg || !['media', 'appvol', 'audio'].includes(msg.t)) return false;
    if (msg.a === 'watch') media.watch();
    else if (msg.a === 'unwatch') media.stop();
    else p.mediaCommands(msg).forEach((line) => media.send(line));
    return true;
  }

  const fromHost = (e) => host && e.sender === host.window.webContents;

  ipcMain.on('remote-answer', (e, id, sdp, failure) => {
    if (!fromHost(e)) return;
    const w = pending.get(id);
    if (!w) return;
    pending.delete(id);
    if (sdp) w.resolve(sdp); else w.reject(new Error(failure || 'no answer'));
  });
  ipcMain.on('remote-input', (e, msg) => {
    if (!fromHost(e)) return;
    if (msg && msg.t === 'screen') return nextScreen();
    if (remotePad(msg)) return;
    if (msg && msg.t === 'youtube') {
      const url = p.youtubeUrl(msg);
      if (url) Promise.resolve(open(url)).then(() => fullScreenYouTube(), (err) => console.error('youtube:', err.message));
      return;
    }
    input.handle(msg, where());
    if (msg && msg.t === 'up' && msg.b === 'left') lookForText();
  });
  ipcMain.on('remote-state', (e, on) => {
    if (!fromHost(e)) return;
    connected = !!on;
    if (!connected) {
      input.releaseAll();
      media.stop();
    }
    showBanner(connected);
    changed();
  });

  const disconnect = () => {
    if (host) host.window.webContents.send('drop');
    input.releaseAll();
    media.stop();
  };

  async function enable(on) {
    settings.enabled = on;
    save();
    if (on) await start(); else stop();
    changed();
  }

  function newCode() {
    settings.code = p.newCode();
    settings.devices = []; // every phone has to pair again
    phone = null;
    phoneDeviceKey = null;
    notifyPhoneLink('unpaired');
    save();
    if (cloud) cloud.devicesChanged();
    disconnect();
    changed();
  }

  app.on('browser-window-focus', () => checkNetwork());
  powerMonitor.on('resume', () => cloud && cloud.reconnect());

  ipcMain.handle('remote-status', () => status());
  ipcMain.handle('remote-phone', () => phone);
  ipcMain.handle('remote-enable', (_e, on) => enable(!!on));
  ipcMain.handle('remote-new-code', () => newCode());
  ipcMain.handle('remote-disconnect', () => disconnect());
  ipcMain.handle('remote-anywhere', (_e, on) => setAnywhere(!!on));
  ipcMain.handle('remote-remove-device', (_e, id) => removeDevice(String(id)));

  return {
    status,
    /** The phone that linked ({address, token}), or null. */
    phone: () => phone,
    enable,
    newCode,
    setAnywhere,
    removeDevice,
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
