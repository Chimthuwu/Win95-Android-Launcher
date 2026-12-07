// Keeps the installed app's copy of the editor up to date. The installer bundles the editor as it was
// when it was built; on start this fetches the newest editor files from the website (the list is in
// files.json) into the app's settings folder, and the window loads that copy when it's complete.
const fs = require('fs');
const path = require('path');

const SAFE = /^[A-Za-z0-9_.-]+(\/[A-Za-z0-9_.-]+)*$/;

function readVersion(dir) {
  try {
    return Number(fs.readFileSync(path.join(dir, '.version'), 'utf8')) || 0;
  } catch {
    return 0;
  }
}

/** The folder to load the editor from: the downloaded copy if there is one, else [bundled]. */
function webDir(userData, bundled) {
  const dir = path.join(userData, 'web');
  return readVersion(dir) && fs.existsSync(path.join(dir, 'index.html')) ? dir : bundled;
}

/** Downloads a newer editor when the site has one. Resolves to true if it changed. Never throws. */
async function refresh(site, userData) {
  const dir = path.join(userData, 'web');
  const tmp = path.join(userData, 'web-download');
  try {
    const list = await (await fetch(`${site}/files.json`, { cache: 'no-store' })).json();
    if (!list.versionCode || list.versionCode <= readVersion(dir)) return false;
    const files = (list.files || []).filter((f) => SAFE.test(f) && !f.split('/').includes('..'));
    if (!files.includes('index.html')) return false;
    fs.rmSync(tmp, { recursive: true, force: true });
    for (const f of files) {
      const res = await fetch(`${site}/${f}`, { cache: 'no-store' });
      if (!res.ok) throw new Error(`${f}: ${res.status}`);
      const out = path.join(tmp, ...f.split('/'));
      fs.mkdirSync(path.dirname(out), { recursive: true });
      fs.writeFileSync(out, Buffer.from(await res.arrayBuffer()));
    }
    fs.writeFileSync(path.join(tmp, '.version'), String(list.versionCode));
    // Swap in only a complete copy.
    fs.rmSync(dir, { recursive: true, force: true });
    fs.renameSync(tmp, dir);
    return true;
  } catch (e) {
    console.error('Editor update:', e.message);
    fs.rmSync(tmp, { recursive: true, force: true });
    return false;
  }
}

module.exports = { webDir, refresh };
