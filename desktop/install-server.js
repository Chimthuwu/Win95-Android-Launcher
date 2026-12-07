// Serves the launcher APK on the local network so a phone can install it by scanning a QR code.
// Only GET /win95-launcher.apk is answered; everything else is 404.
const fs = require('fs');
const http = require('http');
const os = require('os');
const path = require('path');

const APK = path.join(__dirname, 'apk', 'win95-launcher.apk');
const PORT = 8096;

function lanAddress() {
  const all = Object.values(os.networkInterfaces()).flat()
    .filter((a) => a && a.family === 'IPv4' && !a.internal);
  const home = all.find((a) => /^(192\.168|10\.|172\.(1[6-9]|2\d|3[01]))\./.test(a.address));
  return (home || all[0] || {}).address || null;
}

let server = null;

function start() {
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

module.exports = { start, info };
