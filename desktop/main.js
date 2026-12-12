const { app, BrowserWindow, Menu, Tray, ipcMain, shell } = require('electron');
const path = require('path');
const installServer = require('./install-server');
const { findPhones } = require('./discover');
const { createAgent } = require('./remote/agent');
const { startUpdates } = require('./update');
const { createPhoneControl } = require('./phone');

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
let update = ''; // the version that is downloaded and waiting
let restart = null; // restarts into it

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
  tray.setContextMenu(Menu.buildFromTemplate([
    { label: 'Open', click: openEditor },
    ...(update ? [{ label: `Restart to update to ${update}`, click: () => restart() }] : []),
    { type: 'separator' },
    { label: 'Exit', click: () => app.quit() },
  ]));
}

function updateReady(version) {
  update = version;
  trayMenu();
  if (editor) editor.webContents.send('update-ready', version);
  else tray.displayBalloon({ title: 'Windows Update', content: `Version ${version} is ready. Open the app to restart and update.` });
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
  agent.attach(win.webContents);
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
  agent = createAgent({
    onChange: (s) => tray && tray.setToolTip(
      s.connected ? 'Your phone is controlling this PC' : s.enabled ? 'Phone remote control is on' : 'Win95 Launcher Bridge',
    ),
  });
  ipcMain.handle('update-status', () => update);
  ipcMain.handle('update-restart', () => restart && restart());
  phone = createPhoneControl(path.join(app.getPath('userData'), 'scrcpy'), (text) => editor && editor.webContents.send('phone-progress', text));
  ipcMain.handle('phone-start', (_e, address) => phone.start(address));
  ipcMain.handle('phone-pair', (_e, address, code) => phone.pair(address, code));
  createTray();
  if (app.isPackaged) restart = startUpdates(updateReady);
  await agent.resume();
  openEditor();
  app.on('activate', () => {
    if (BrowserWindow.getAllWindows().length === 0) openEditor();
  });
});

app.on('will-quit', () => {
  if (agent) agent.stop();
  if (phone) phone.stop();
});

app.on('window-all-closed', () => {
  if (process.platform !== 'darwin') app.quit();
});
