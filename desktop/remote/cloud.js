// The PC's standing connection to the rendezvous service (cloud/worker.js): outbound only, so nothing
// on the PC is opened to the internet. Reconnects with backoff, and checks every offer itself: the
// service is trusted to deliver messages, not to decide who may control this PC.
const WebSocket = require('ws');
const id = require('./identity');

const PING_MS = 30 * 1000;
const FRESH_MS = 5 * 60 * 1000; // allowed clock difference between phone and PC
const MAX_BACKOFF = 60 * 1000;

/**
 * identity: {publicKey, privateKey}; devices(): [{key, name}]; answer(sdp, iceServers) -> sdp;
 * onState('connecting' | 'online' | 'refused' | 'offline').
 */
function createCloud({ url, enroll, identity, devices, answer, onState = () => {}, backoff = 1000 }) {
  const pcId = id.idOf(identity.publicKey);
  const endpoint = `${url.replace(/^http/, 'ws').replace(/\/+$/, '')}/v1/pc/${pcId}`;
  const seen = new Map(); // challenge -> when, so a replayed offer is refused
  let ws = null;
  let timer = null;
  let pinger = null;
  let wait = backoff;
  let stopped = false;
  let heard = 0;
  let state = 'offline';

  const set = (s) => { if (s !== state) { state = s; onState(s); } };
  const deviceIds = () => devices().map((d) => id.idOf(d.key));
  const send = (m) => { if (ws && ws.readyState === WebSocket.OPEN) ws.send(JSON.stringify(m)); };

  async function offer(m) {
    const reply = (body) => send({ id: m.id, ...body });
    try {
      const device = devices().find((d) => id.idOf(d.key) === m.device);
      if (!device) throw new Error('That phone is not authorised.');
      if (typeof m.sdp !== 'string' || !id.verify(device.key, m.sig, ['offer', pcId, m.challenge, m.time, id.sha256(m.sdp)])) {
        throw new Error('Bad signature.');
      }
      const now = Date.now();
      for (const [c, at] of seen) if (now - at > 2 * FRESH_MS) seen.delete(c);
      if (Math.abs(now - m.time) > FRESH_MS) throw new Error("The phone's clock and the PC's clock disagree.");
      if (seen.has(m.challenge)) throw new Error('Repeated request.');
      seen.set(m.challenge, now);
      const sdp = await answer(m.sdp, m.iceServers, device);
      reply({ t: 'answer', sdp, sig: id.sign(identity.privateKey, ['answer', pcId, m.device, m.challenge, id.sha256(sdp)]) });
    } catch (e) {
      console.error('anywhere:', e.message);
      reply({ t: 'refused', message: e.message });
    }
  }

  function connect() {
    clearTimeout(timer);
    if (stopped) return;
    set('connecting');
    const socket = new WebSocket(endpoint, { handshakeTimeout: 10000, maxPayload: 128 * 1024 });
    ws = socket;
    socket.on('message', (data) => {
      if (socket !== ws) return;
      heard = Date.now();
      const s = data.toString();
      if (s === 'pong') return;
      let m;
      try { m = JSON.parse(s); } catch { return; }
      if (m.t === 'hello') {
        send({ t: 'auth', key: identity.publicKey, enroll, devices: deviceIds(), sig: id.sign(identity.privateKey, ['pc', pcId, m.challenge]) });
      } else if (m.t === 'ready') {
        wait = backoff;
        set('online');
        send({ t: 'devices', devices: deviceIds() }); // may have changed while signing in
      } else if (m.t === 'offer') {
        offer(m);
      }
    });
    socket.on('error', (e) => console.error('anywhere:', e.message));
    socket.on('close', (code) => {
      if (socket !== ws) return;
      ws = null;
      clearInterval(pinger);
      if (stopped) return;
      set(code === 4003 ? 'refused' : 'offline');
      timer = setTimeout(connect, code === 4003 ? MAX_BACKOFF : wait * (0.5 + Math.random() / 2));
      wait = Math.min(MAX_BACKOFF, wait * 2);
    });
    socket.on('open', () => {
      heard = Date.now();
      pinger = setInterval(() => {
        // A sleeping or roaming PC can hold a dead socket for a long time: two missed pongs ends it.
        if (Date.now() - heard > 2.5 * PING_MS) return socket.terminate();
        socket.send('ping');
      }, PING_MS);
    });
  }

  return {
    pcId,
    state: () => state,
    start() { stopped = false; connect(); },
    /** After sleep: don't wait out the backoff, and don't trust the old socket. */
    reconnect() {
      if (stopped) return;
      wait = backoff;
      if (ws) ws.terminate(); else connect();
    },
    devicesChanged() { send({ t: 'devices', devices: deviceIds() }); },
    stop() {
      stopped = true;
      clearTimeout(timer);
      clearInterval(pinger);
      if (ws) ws.terminate();
      ws = null;
      set('offline');
    },
  };
}

module.exports = { createCloud };
