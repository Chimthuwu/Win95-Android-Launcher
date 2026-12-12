// What the phone talks to before the WebRTC connection exists:
//   UDP 8195: "is there a PC here?"  -> {app, name, port}
//   TCP 8195: one JSON line per connection, either
//     {t:"link", nonce, box, mac}  -> {t:"linked", mac, box}  (the PC may now edit this phone; the
//                                     two also swap device keys for Win95 Anywhere, see cloud.js)
//     {t:"offer", nonce, sdp, mac} -> {t:"answer", sdp, mac}  (the phone wants to see the PC)
//   or {t:"error", message}.
const dgram = require('dgram');
const net = require('net');
const os = require('os');
const p = require('./protocol');

const MAX_REQUEST = 64 * 1024;
const MAX_TRIES = 5;
const LOCK_MS = 60 * 1000;
const MAX_NONCES = 1000;

/** code(): the current pairing code. answer(offerSdp): resolves to the answer SDP. link(address, token, device) may return what to tell the phone. */
function createServer({ code, answer, link = () => {}, port = p.PORT, allow = p.isLanAddress }) {
  const failures = new Map(); // ip -> {count, until}
  const nonces = new Set();
  const sockets = new Set();

  const reply = (socket, message) => socket.end(JSON.stringify(message) + '\n');
  const fail = (socket, message) => reply(socket, { t: 'error', message });

  async function handle(socket, ip, line) {
    let m;
    try { m = JSON.parse(line); } catch { return fail(socket, 'Bad request.'); }
    const payload = m && (m.t === 'offer' ? m.sdp : m.t === 'link' ? m.box : null);
    if (typeof payload !== 'string' || !/^[0-9a-f]{32}$/.test(m.nonce || '')) {
      return fail(socket, 'Bad request.');
    }
    const f = failures.get(ip);
    if (f && f.until > Date.now()) return fail(socket, 'Too many wrong codes. Wait a minute.');
    if (!p.sameMac(m.mac, p.mac(code(), m.t, m.nonce, payload))) {
      const count = (f && f.count < MAX_TRIES ? f.count : 0) + 1;
      failures.set(ip, { count, until: count >= MAX_TRIES ? Date.now() + LOCK_MS : 0 });
      return fail(socket, 'Wrong pairing code.');
    }
    failures.delete(ip);
    if (nonces.has(m.nonce)) return fail(socket, 'Bad request.');
    nonces.add(m.nonce);
    if (nonces.size > MAX_NONCES) nonces.delete(nonces.values().next().value);
    if (m.t === 'link') {
      try {
        const phone = p.unseal(code(), m.box);
        if (!Number.isInteger(phone.port) || phone.port < 1 || phone.port > 65535 || typeof phone.token !== 'string') {
          throw new Error('bad link');
        }
        // Always the address the message came from, so it can't point the PC anywhere else.
        const info = await link(`${ip.replace(/^::ffff:/, '')}:${phone.port}`, phone.token, phone.device);
        // The nonce inside ties this reply to this request.
        const box = info && typeof info === 'object' ? p.seal(code(), { ...info, nonce: m.nonce }) : undefined;
        return reply(socket, { t: 'linked', mac: p.mac(code(), 'linked', m.nonce, m.box), box });
      } catch (e) {
        console.error('remote link:', e.message);
        return fail(socket, 'Bad request.');
      }
    }
    try {
      const sdp = await answer(m.sdp);
      reply(socket, { t: 'answer', sdp, mac: p.mac(code(), 'answer', m.nonce, sdp) });
    } catch (e) {
      console.error('remote answer:', e.message);
      fail(socket, 'The PC could not start screen sharing.');
    }
  }

  const tcp = net.createServer((socket) => {
    const ip = socket.remoteAddress || '';
    socket.on('error', () => {});
    if (!allow(ip) || sockets.size >= 8) return socket.destroy();
    sockets.add(socket);
    socket.on('close', () => sockets.delete(socket));
    socket.setTimeout(15000, () => socket.destroy());
    const chunks = [];
    let size = 0;
    let done = false;
    socket.on('data', (d) => {
      if (done) return;
      size += d.length;
      if (size > MAX_REQUEST) { done = true; return socket.destroy(); }
      chunks.push(d);
      if (d.includes(10)) {
        done = true;
        const text = Buffer.concat(chunks).toString('utf8');
        handle(socket, ip, text.slice(0, text.indexOf('\n')));
      }
    });
  });

  let udp = null;

  return {
    start() {
      return new Promise((resolve, reject) => {
        tcp.once('error', reject);
        tcp.listen(port, '0.0.0.0', () => {
          const actual = tcp.address().port;
          udp = dgram.createSocket({ type: 'udp4', reuseAddr: true });
          udp.on('error', (e) => console.error('remote discovery:', e.message));
          udp.on('message', (data, from) => {
            if (!allow(from.address) || data.toString('utf8') !== p.DISCOVERY) return;
            udp.send(JSON.stringify({ app: 'win95-pc', name: os.hostname(), port: actual }), from.port, from.address);
          });
          udp.bind(actual, () => resolve(actual));
        });
      });
    },
    stop() {
      sockets.forEach((s) => s.destroy());
      tcp.close();
      if (udp) udp.close();
      udp = null;
    },
  };
}

module.exports = { createServer };
