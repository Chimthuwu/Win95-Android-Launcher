const { app, BrowserWindow, ipcMain, shell } = require('electron');
const path = require('path');
const installServer = require('./install-server');
const webUpdater = require('./web-updater');
const { findPhones } = require('./discover');

const SITE = 'https://windows-95.pages.dev';
// The editor's web files: in a checkout, ../web. Installed: the newest copy downloaded from the
// site (web-updater), falling back to the one bundled as resources/web.
function webDir() {
  if (!app.isPackaged) return path.join(__dirname, '..', 'web');
  return webUpdater.webDir(app.getPath('userData'), path.join(process.resourcesPath, 'web'));
}

// Its own taskbar button and icon on Windows, instead of grouping under Electron.
if (process.platform === 'win32') app.setAppUserModelId('dev.win95.launcher.bridge');

function createWindow() {
  const win = new BrowserWindow({
    width: 1180,
    height: 820,
    minWidth: 900,
    minHeight: 620,
    title: 'Win95 Launcher Bridge',
    icon: path.join(__dirname, process.platform === 'win32' ? 'icon.ico' : 'icon.png'),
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
}

app.whenReady().then(async () => {
  if (app.isPackaged) {
    // Keep a copy of the newest phone APK next to the app's settings, for the QR install.
    installServer.start(path.join(app.getPath('userData'), 'win95-launcher.apk'));
    installServer.refresh(SITE);
  } else {
    installServer.start();
  }
  ipcMain.handle('install-info', () => installServer.info());
  ipcMain.handle('find-phones', () => findPhones(installServer.lanAddress()));
  if (app.isPackaged) {
    // Get the newest editor before showing it, but never wait long for a slow or missing network.
    await Promise.race([
      webUpdater.refresh(SITE, app.getPath('userData')),
      new Promise((r) => setTimeout(r, 4000)),
    ]);
  }
  createWindow();
  app.on('activate', () => {
    if (BrowserWindow.getAllWindows().length === 0) createWindow();
  });
});

app.on('window-all-closed', () => {
  if (process.platform !== 'darwin') app.quit();
});
