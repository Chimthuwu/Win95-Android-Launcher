const { app, BrowserWindow, Menu, Tray, ipcMain, safeStorage, shell } = require('electron');
const path = require('path');
const installServer = require('./install-server');
const { findPhones } = require('./discover');
const { createAgent } = require('./remote/agent');
const { startUpdates, updateText } = require('./update');
const { createPhoneControl } = require('./phone');
const { BriefcaseSync } = require('./briefcase/sync');
const { WsBriefcaseTransport } = require('./briefcase/transport');
const { BriefcaseTargetStore } = require('./briefcase/pairing');
const { createSuitcaseManager } = require('./briefcase/suitcase');

const SITE = 'https://windows-95.pages.dev';
// The editor's web files: in a checkout, ../web; installed, the copy built into the app. Never
// downloaded: this window can switch remote control on and read the pairing code.
const webDir = () => (app.isPackaged ? path.join(process.resourcesPath, 'web') : path.join(__dirname, '..', 'web'));

// Its own taskbar button and icon on Windows, instead of grouping under Electron.
if (process.platform === 'win32') app.setAppUserModelId('dev.win95.launcher.bridge');

const ICON = path.join(__dirname, process.platform === 'win32' ? 'icon.ico' : 'icon.png');
// WebRTC normally hides this PC's LAN address behind an mDNS name, which phones often can't resolve.
app.commandLine.appendSwitch('disable-features', 'WebRtcHideLocalIpsWithMdns');

let agent = null;
let phone = null;
let tray = null;
let editor = null;
let briefcase = null;
let suitcase = null;
let briefcaseTransport = null;
// Launched by Windows sign-in (suitcase.js login item): tray + sync, no editor window.
const backgroundLaunch = process.argv.includes('--background');
let briefcaseStatus = null;
let remoteStatusText = 'Win95 Launcher Bridge';
let quitting = false; // true only for an explicit Exit: closing the window just hides it
let hideNotified = false;
let update = { state: 'none', version: '' }; // see update.js
let restart = null; // restarts into it

/** Tray tooltip: remote-control state plus My Briefcase state, on one line each. */
function refreshTrayTip() {
  if (!tray) return;
  const parts = [remoteStatusText];
  if (updateText(update)) parts.push(updateText(update));
  if (briefcaseStatus) parts.push(`My Briefcase: ${briefcaseStatus.text}`);
  tray.setToolTip(parts.join('\n'));
}

function openEditor() {
  if (editor) { editor.show(); editor.focus(); return; }
  createWindow();
}

// Remote control keeps running after the window is closed, so the tray is the way back in.
function createTray() {
  tray = new Tray(ICON);
  trayMenu();
  tray.on('double-click', openEditor);
}

function trayMenu() {
  if (!tray) return;
  tray.setContextMenu(Menu.buildFromTemplate([
    { label: 'Open Win95 Launcher Bridge', click: openEditor },
    ...(updateText(update) ? [{ label: updateText(update), enabled: false }] : []),
    ...(update.state === 'ready' ? [{ label: `Restart to update to ${update.version}`, click: () => { quitting = true; restart(); } }] : []),
    { type: 'separator' },
    { label: briefcaseStatus ? `My Briefcase: ${briefcaseStatus.text}` : 'My Briefcase: starting…', enabled: false },
    briefcaseStatus && briefcaseStatus.state === 'syncing'
      ? { label: 'Stop this sync', click: () => { if (briefcase) briefcase.cancel(); } }
      : { label: 'Sync now', enabled: !!(briefcaseStatus && briefcaseStatus.connected), click: () => { if (briefcase) briefcase.syncNow(); } },
    { label: 'Open My Briefcase folder', click: () => { if (briefcase) shell.openPath(briefcase.root); } },
    { label: 'My Suitcase settings…', click: openEditor },
    { type: 'separator' },
    { label: 'Exit', click: () => { quitting = true; app.quit(); } },
  ]));
}

function briefcaseChanged(status) {
  briefcaseStatus = status;
  trayMenu();
  refreshTrayTip();
  if (editor && !editor.isDestroyed()) editor.webContents.send('briefcase-status', status);
}

function updateChanged(next) {
  const before = update;
  update = next;
  // The menu closes when it is replaced, so not for every few bytes.
  if (updateText(before) !== updateText(next) || before.state !== next.state) { trayMenu(); refreshTrayTip(); }
  const open = editor && !editor.isDestroyed();
  if (open) editor.webContents.send('update-state', next);
  showUpdateOnTaskbar();
  if ((open && editor.isVisible()) || !tray || before.state === next.state) return;
  if (next.state === 'downloading') tray.displayBalloon({ title: 'Windows Update', content: `Downloading version ${next.version}. Point at this icon to see how far it is.` });
  if (next.state === 'ready') tray.displayBalloon({ title: 'Windows Update', content: `Version ${next.version} is ready. Open the app to restart and update.` });
}

/** The green bar in the taskbar button; 2 is "busy, no idea how far". */
function showUpdateOnTaskbar() {
  if (!editor || editor.isDestroyed()) return;
  editor.setProgressBar(update.state !== 'downloading' ? -1 : update.total ? update.bytes / update.total : 2);
}

function createWindow() {
  const win = new BrowserWindow({
    width: 1180,
    height: 820,
    minWidth: 900,
    minHeight: 620,
    title: 'Win95 Launcher Bridge',
    icon: ICON,
    backgroundColor: '#008080',
    autoHideMenuBar: true,
    webPreferences: {
      contextIsolation: true,
      nodeIntegration: false,
      sandbox: true,
      preload: path.join(__dirname, 'preload.js'),
    },
  });
  win.setMenuBarVisibility(false);

  // The UI is a single local page; never let it navigate or open other windows.
  // Web links (About box) open in the user's browser instead.
  win.webContents.setWindowOpenHandler(({ url }) => {
    if (/^https:\/\//.test(url)) shell.openExternal(url);
    return { action: 'deny' };
  });
  win.webContents.on('will-navigate', (e) => e.preventDefault());

  win.loadFile(path.join(webDir(), 'index.html'));
  editor = win;
  showUpdateOnTaskbar();
  agent.attach(win.webContents);
  // Closing the window is not exiting: hide to the tray and let background sync
  // (My Briefcase, phone remote control) carry on. Only Exit — tray, or app.quit()
  // after quitting is set — really ends the app.
  win.on('close', (e) => {
    if (quitting) return;
    e.preventDefault();
    win.hide();
    if (!hideNotified && tray) {
      hideNotified = true;
      tray.displayBalloon({
        title: 'Win95 Launcher Bridge',
        content: 'Still running in the tray, so My Briefcase keeps syncing. Right-click the tray icon and choose Exit to stop it.',
      });
    }
  });
  win.on('closed', () => { editor = null; });
}

if (!app.requestSingleInstanceLock()) {
  app.quit();
} else {
  app.on('second-instance', () => { if (agent) openEditor(); });
}

app.whenReady().then(async () => {
  if (!app.hasSingleInstanceLock()) return;
  if (app.isPackaged) {
    // Keep a copy of the newest phone APK next to the app's settings, for the QR install.
    installServer.start(path.join(app.getPath('userData'), 'win95-launcher.apk'));
    installServer.refresh(SITE);
  } else {
    installServer.start();
  }
  ipcMain.handle('install-info', () => installServer.info());
  ipcMain.handle('find-phones', () => findPhones(installServer.lanAddress()));
  // ---- My Briefcase: automatic two-way sync, owned here so it outlives the window.
  // The saved pairing lives in its own store (briefcase/pairing.js): a phone linking
  // saves it, removing a device / changing the code / Forget clears it, and a remote
  // session ending — including this app shutting down — leaves it untouched.
  const briefcaseRootDir = process.env.WIN95_BRIEFCASE_DIR || path.join(app.getPath('documents'), 'My Briefcase');
  const targetStore = new BriefcaseTargetStore({
    file: path.join(app.getPath('userData'), 'briefcase-target.json'),
    encrypt: (s) => {
      try { return safeStorage.isEncryptionAvailable() ? safeStorage.encryptString(s).toString('base64') : null; }
      catch { return null; }
    },
    decrypt: (s) => {
      try { return s ? safeStorage.decryptString(Buffer.from(s, 'base64')).toString('utf8') : ''; }
      catch { return ''; }
    },
  });
  briefcaseTransport = new WsBriefcaseTransport();
  briefcase = new BriefcaseSync({
    root: briefcaseRootDir,
    remote: briefcaseTransport,
    stateFile: path.join(app.getPath('userData'), 'briefcase-state.json'),
    onStatus: briefcaseChanged,
  });
  ipcMain.handle('briefcase-status', () => briefcase.status());
  ipcMain.handle('briefcase-set-target', (_e, address, token) => {
    const target = { address: String(address || ''), token: String(token || '') };
    targetStore.save(target);
    briefcase.setTarget(target.address, target.token);
  });
  ipcMain.handle('briefcase-clear-target', () => {
    targetStore.clear();
    briefcase.clearTarget();
  });
  ipcMain.handle('briefcase-open', () => shell.openPath(briefcaseRootDir));
  // Background subsystems must never abort startup: a briefcase/suitcase failure
  // leaves the editor, tray and remote control fully usable.
  try { await briefcase.start(); } catch (e) { console.error('My Briefcase sync:', e.message); }
  const savedTarget = targetStore.load();
  if (savedTarget) briefcase.setTarget(savedTarget.address, savedTarget.token);

  // ---- My Suitcase desktop shortcut (briefcase/suitcase.js) and sign-in startup.
  // The .ico is an external resource (resources/), never inside app.asar, so the
  // shortcut's icon path stays valid across updates. Login items only register
  // for the packaged app; in dev the setting is stored but not enforced.
  suitcase = createSuitcaseManager({
    settingsFile: path.join(app.getPath('userData'), 'briefcase-settings.json'),
    desktopDir: app.getPath('desktop'),
    folderDir: briefcaseRootDir,
    iconPath: app.isPackaged
      ? path.join(process.resourcesPath, 'suitcase.ico')
      : path.join(__dirname, 'suitcase.ico'),
    writeLink: (p, operation, options) => shell.writeShortcutLink(p, operation, options),
    readLink: (p) => shell.readShortcutLink(p),
    startupSupported: app.isPackaged,
    setLoginItem: (enabled) => {
      if (app.isPackaged) {
        app.setLoginItemSettings({
          openAtLogin: enabled,
          path: process.execPath,
          args: ['--background'],
          name: 'Win95 Launcher Bridge',
        });
      }
    },
  });
  try { suitcase.applyLoginItem(); } catch (e) { console.error('Sign-in start:', e.message); }
  try { suitcase.ensureOnLaunch(); } catch (e) { console.error('My Briefcase shortcut:', e.message); }
  ipcMain.handle('suitcase-status', () => suitcase.status());
  ipcMain.handle('suitcase-set-shortcut', (_e, on) => { suitcase.setShortcutEnabled(!!on); return suitcase.status(); });
  ipcMain.handle('suitcase-create', () => { suitcase.create(); return suitcase.status(); });
  ipcMain.handle('suitcase-create-alt', () => { suitcase.createAlternate(); return suitcase.status(); });
  ipcMain.handle('suitcase-remove', () => { suitcase.remove(); return suitcase.status(); });
  ipcMain.handle('suitcase-set-startup', (_e, on) => suitcase.setStartupEnabled(!!on));

  agent = createAgent({
    onChange: (s) => {
      remoteStatusText = s.connected ? 'Your phone is controlling this PC' : s.enabled ? 'Phone remote control is on' : 'Win95 Launcher Bridge';
      refreshTrayTip();
    },
    onPhoneLink: (linked, reason) => {
      if (!briefcase) return;
      const action = targetStore.handleLink(linked, reason);
      if (action === 'saved' && linked) briefcase.setTarget(linked.address, linked.token);
      else if (action === 'cleared') briefcase.clearTarget();
      // 'kept' (session ended): sync pairing and transport are left exactly as they were.
    },
  });
  ipcMain.handle('update-status', () => update);
  ipcMain.handle('update-restart', () => { quitting = true; if (restart) restart(); });
  phone = createPhoneControl(path.join(app.getPath('userData'), 'scrcpy'), (text) => editor && editor.webContents.send('phone-progress', text));
  ipcMain.handle('phone-start', (_e, address) => phone.start(address));
  ipcMain.handle('phone-qr', () => phone.qrCode());
  ipcMain.handle('phone-qr-scanned', () => phone.qrScanned());
  ipcMain.handle('phone-qr-gone', () => phone.qrGone());
  ipcMain.handle('phone-pair', (_e, address, code) => phone.pair(address, code));
  createTray();
  if (app.isPackaged) restart = startUpdates(updateChanged);
  try { await agent.resume(); } catch (e) { console.error('Phone remote control:', e.message); }
  // A sign-in launch goes straight to the tray (sync already running above);
  // a manual launch opens the editor as always.
  if (!backgroundLaunch) openEditor();
  app.on('activate', () => {
    if (BrowserWindow.getAllWindows().length === 0) openEditor();
  });
});

app.on('will-quit', () => {
  quitting = true;
  if (briefcase) briefcase.stop();
  if (agent) agent.stop();
  if (phone) phone.stop();
});

app.on('window-all-closed', () => {
  // The editor window hides to the tray instead of closing (see createWindow), so
  // reaching here means there is no tray to come back from — only then does
  // closing every window end the app. On macOS the tray still exists either way.
  if (!tray && process.platform !== 'darwin') app.quit();
});
