// Serves the launcher APK on the local network so a phone can install it by scanning a QR code.
// Only GET /win95-launcher.apk is answered; everything else is 404.
const fs = require('fs');
const http = require('http');
const os = require('os');
const path = require('path');

// From a source checkout: desktop/apk (filled by `npm run fetch-apk`). The installed app passes its
// own folder to start() and keeps the APK there up to date from the website (see refresh()).
let APK = path.join(__dirname, 'apk', 'win95-launcher.apk');
const PORT = 8096;

// The address a phone on the same Wi-Fi can reach. PCs often also have VirtualBox, Hyper-V, WSL,
// Docker or VPN adapters, whose addresses the phone can't reach, so rank the candidates.
function score(name, ip) {
  if (/virtualbox|vmware|vethernet|hyper-v|wsl|docker|loopback|tailscale|zerotier|vpn/i.test(name)) return 0;
  if (/^192\.168\.56\./.test(ip)) return 0;                    // VirtualBox host-only default
  if (/^100\.(6[4-9]|[7-9]\d|1[01]\d|12[0-7])\./.test(ip)) return 0; // CGNAT range: Tailscale etc.
  if (!/^(192\.168|10\.|172\.(1[6-9]|2\d|3[01]))\./.test(ip)) return 1;
  if (/wi-?fi|wlan|wireless/i.test(name)) return 4;
  if (/ethernet|^en|^eth/i.test(name)) return 3;
  return 2;
}

function lanAddress() {
  let best = null;
  for (const [name, addrs] of Object.entries(os.networkInterfaces())) {
    for (const a of addrs || []) {
      if (a.family !== 'IPv4' || a.internal) continue;
      const s = score(name, a.address);
      if (!best || s > best.s) best = { s, ip: a.address };
    }
  }
  return best ? best.ip : null;
}

let server = null;

function start(apkPath) {
  if (apkPath) APK = apkPath;
  if (server) return;
  server = http.createServer((req, res) => {
    if (req.method !== 'GET' && req.method !== 'HEAD') { res.writeHead(405); res.end(); return; }
    if (req.url !== '/win95-launcher.apk' || !fs.existsSync(APK)) { res.writeHead(404); res.end(); return; }
    const size = fs.statSync(APK).size;
    res.writeHead(200, {
      'Content-Type': 'application/vnd.android.package-archive',
      'Content-Length': size,
      'Content-Disposition': 'attachment; filename="win95-launcher.apk"',
    });
    if (req.method === 'HEAD') { res.end(); return; }
    fs.createReadStream(APK).pipe(res);
  });
  server.on('error', (e) => { console.error('APK server:', e.message); server = null; });
  server.listen(PORT, '0.0.0.0');
}

/** URL the phone should open, or null when there's no APK yet or no network. */
function info() {
  const ip = lanAddress();
  if (!server || !ip || !fs.existsSync(APK)) return { url: null };
  return { url: `http://${ip}:${PORT}/win95-launcher.apk` };
}

/**
 * Downloads the newest APK from the website when it's newer than the one we have, so the installed
 * desktop app can always hand out the current build. Quietly does nothing when offline.
 */
async function refresh(site) {
  const stamp = APK + '.version';
  try {
    const v = await (await fetch(site + '/version.json', { cache: 'no-store' })).json();
    const have = fs.existsSync(stamp) && fs.existsSync(APK) ? Number(fs.readFileSync(stamp, 'utf8')) : 0;
    if (!v.versionCode || v.versionCode <= have) return;
    const res = await fetch(site + '/win95-launcher.apk', { cache: 'no-store' });
    if (!res.ok) return;
    const tmp = APK + '.download';
    fs.mkdirSync(path.dirname(APK), { recursive: true });
    fs.writeFileSync(tmp, Buffer.from(await res.arrayBuffer()));
    fs.renameSync(tmp, APK);
    fs.writeFileSync(stamp, String(v.versionCode));
  } catch (e) {
    console.error('APK refresh:', e.message);
  }
}

module.exports = { start, info, refresh, lanAddress };
