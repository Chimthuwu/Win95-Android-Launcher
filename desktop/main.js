const { app, BrowserWindow, Menu, Tray, ipcMain, shell } = require('electron');
const path = require('path');
const installServer = require('./install-server');
const webUpdater = require('./web-updater');
const { findPhones } = require('./discover');
const { createAgent } = require('./remote/agent');

const SITE = 'https://windows-95.pages.dev';
// The editor's web files: in a checkout, ../web. Installed: the newest copy downloaded from the
// site (web-updater), falling back to the one bundled as resources/web.
function webDir() {
  if (!app.isPackaged) return path.join(__dirname, '..', 'web');
  return webUpdater.webDir(app.getPath('userData'), path.join(process.resourcesPath, 'web'));
}

// Its own taskbar button and icon on Windows, instead of grouping under Electron.
if (process.platform === 'win32') app.setAppUserModelId('dev.win95.launcher.bridge');

const ICON = path.join(__dirname, process.platform === 'win32' ? 'icon.ico' : 'icon.png');
// `--remote` starts just the phone remote control, without the desktop editor.
const REMOTE_ONLY = process.argv.includes('--remote');
// WebRTC normally hides this PC's LAN address behind an mDNS name, which phones often can't resolve.
app.commandLine.appendSwitch('disable-features', 'WebRtcHideLocalIpsWithMdns');

let agent = null;
let tray = null;
let editor = null;

async function openEditor() {
  if (editor) { editor.show(); editor.focus(); return; }
  if (app.isPackaged) {
    // Get the newest editor before showing it, but never wait long for a slow or missing network.
    await Promise.race([
      webUpdater.refresh(SITE, app.getPath('userData')),
      new Promise((r) => setTimeout(r, 4000)),
    ]);
  }
  createWindow();
}

// Remote control keeps running after the windows are closed, so the tray is the way back in.
function createTray() {
  tray = new Tray(ICON);
  tray.setContextMenu(Menu.buildFromTemplate([
    { label: 'Phone remote control...', click: () => agent.openPanel() },
    { label: 'Desktop editor...', click: openEditor },
    { type: 'separator' },
    { label: 'Exit', click: () => app.quit() },
  ]));
  tray.on('double-click', () => agent.openPanel());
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
  win.on('closed', () => { editor = null; });
}

if (!app.requestSingleInstanceLock()) {
  app.quit();
} else {
  app.on('second-instance', (_e, argv) => {
    if (!agent) return;
    if (argv.includes('--remote')) agent.openPanel(); else openEditor();
  });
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
    icon: ICON,
    onChange: (s) => tray && tray.setToolTip(
      s.connected ? 'Your phone is controlling this PC' : s.enabled ? 'Phone remote control is on' : 'Win95 Launcher Bridge',
    ),
  });
  createTray();
  await agent.resume();
  if (REMOTE_ONLY) agent.openPanel(); else await openEditor();
  app.on('activate', () => {
    if (BrowserWindow.getAllWindows().length === 0) openEditor();
  });
});

app.on('will-quit', () => agent && agent.stop());

app.on('window-all-closed', () => {
  if (process.platform !== 'darwin') app.quit();
});
