// Keeps the installed app current, as the phone app does: asks the website for a newer installer,
// downloads it in the background, and installs it when the user says, or when the app is closed.
// electron-builder writes the website's address into the app (package.json "publish"), and
// tools/release-desktop.mjs publishes latest.yml there, with the installer's SHA-512.
const EVERY = 4 * 60 * 60 * 1000; // the app sits in the tray for days

/**
 * onState(state) hears everything there is to show:
 *   { state: 'downloading', version, bytes, total }   total is 0 until it is known
 *   { state: 'ready', version }                       downloaded, checked and waiting
 *   { state: 'failed', version }                      it is tried again later
 * Returns what restarts the app into the update.
 */
function startUpdates(onState, updater = require('electron-updater').autoUpdater) {
  let now = { state: 'none', version: '' };
  const set = (next) => { now = next; onState(next); };
  updater.logger = console;
  updater.on('update-available', (info) => {
    // Found again by a later check, while it is waiting to be installed.
    if (now.state === 'ready' && now.version === info.version) return;
    set({ state: 'downloading', version: info.version, bytes: 0, total: 0 });
  });
  updater.on('download-progress', (p) => {
    if (now.state === 'downloading') set({ ...now, bytes: p.transferred, total: p.total });
  });
  updater.on('update-downloaded', (info) => set({ state: 'ready', version: info.version }));
  updater.on('error', (e) => {
    console.error('update:', e.message);
    if (now.state === 'downloading') set({ state: 'failed', version: now.version });
  });
  const check = () => updater.checkForUpdates().catch(() => {}); // offline: try again later
  check();
  setInterval(check, EVERY).unref?.();
  return () => updater.quitAndInstall(false, true); // with the installer's own progress, then open again
}

/** One line for the tray, or ''. */
function updateText({ state, version, bytes, total }) {
  if (state === 'downloading') return `Downloading version ${version}: ${total ? Math.floor((bytes / total) * 100) + '%' : 'starting…'}`;
  return state === 'failed' ? `Version ${version} could not be downloaded` : '';
}

module.exports = { startUpdates, updateText };
