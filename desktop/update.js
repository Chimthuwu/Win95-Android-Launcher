// Keeps the installed app current, as the phone app does: asks the website for a newer installer,
// downloads it in the background, and installs it when the user says, or when the app is closed.
// electron-builder writes the website's address into the app (package.json "publish"), and
// tools/release-desktop.mjs publishes latest.yml there, with the installer's SHA-512.
const { autoUpdater } = require('electron-updater');

const EVERY = 4 * 60 * 60 * 1000; // the app sits in the tray for days

/** onReady(version): an update is downloaded. Returns what restarts the app into it. */
function startUpdates(onReady) {
  autoUpdater.logger = console;
  autoUpdater.on('update-downloaded', (info) => onReady(info.version));
  autoUpdater.on('error', (e) => console.error('update:', e.message));
  const check = () => autoUpdater.checkForUpdates().catch(() => {}); // offline: try again later
  check();
  setInterval(check, EVERY);
  return () => autoUpdater.quitAndInstall(true, true); // no installer screens, then open again
}

module.exports = { startUpdates };
