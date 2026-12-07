// Finds phones running the Win95 Launcher bridge on the local network, so you don't have to type
// the phone's address (which changes whenever it rejoins the Wi-Fi). Asks every address on the PC's
// own /24 network for the phone's editor page; only answers that look like the launcher count.
const http = require('http');

const PORT = 8095;

function probe(ip, timeoutMs) {
  return new Promise((resolve) => {
    const req = http.get({ host: ip, port: PORT, path: '/', timeout: timeoutMs }, (res) => {
      let body = '';
      res.setEncoding('utf8');
      res.on('data', (d) => { if (body.length < 4096) body += d; });
      res.on('end', () => resolve(res.statusCode === 200 && /Win95 Launcher/i.test(body)));
    });
    req.on('timeout', () => { req.destroy(); resolve(false); });
    req.on('error', () => resolve(false));
  });
}

/** Addresses ("ip:port") of phones found next to [pcIp], nearest first. */
async function findPhones(pcIp, timeoutMs = 1200) {
  if (!pcIp || !/^\d+\.\d+\.\d+\.\d+$/.test(pcIp)) return [];
  const prefix = pcIp.split('.').slice(0, 3).join('.');
  const ips = [];
  for (let i = 1; i < 255; i++) {
    const ip = `${prefix}.${i}`;
    if (ip !== pcIp) ips.push(ip);
  }
  const found = [];
  // 254 tiny requests at once is fine on a home network and keeps the whole scan to about a second.
  await Promise.all(ips.map(async (ip) => { if (await probe(ip, timeoutMs)) found.push(ip); }));
  return found.sort((a, b) => Number(a.split('.')[3]) - Number(b.split('.')[3])).map((ip) => `${ip}:${PORT}`);
}

module.exports = { findPhones };
