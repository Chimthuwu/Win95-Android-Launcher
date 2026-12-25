// Win95 Anywhere: introduces a phone to its PC when they aren't on the same network. It passes one
// WebRTC offer and one answer between them and hands out STUN/TURN servers. It never sees the screen
// or the input (WebRTC encrypts those end to end).
//
// One Durable Object per PC. A PC's id is the SHA-256 of its public key, so only the holder of the
// private key can be that PC. A phone gets through only if the PC listed its key when they paired on
// Wi-Fi. Offer and answer are signed by the devices and checked by the other end, so this service
// can't swap in its own keys and sit in the middle.
//
// Nothing is stored: a PC is "online" exactly while its WebSocket is open.
//
//   GET  /v1/pc/<id>            (WebSocket upgrade) the PC
//   POST /v1/pc/<id>/challenge  {}                              -> {challenge}
//   POST /v1/pc/<id>/status     {key, challenge, sig}           -> {online, challenge, iceServers}
//   POST /v1/pc/<id>/connect    {key, challenge, time, sdp, sig} -> {sdp, sig}
//
// Secrets: ENROLL_SECRET (required: which PCs may use this service, so strangers can't run up your
// TURN bill), TURN_KEY_ID and TURN_KEY_API_TOKEN (optional: the relay for networks that block direct
// connections).

const PREFIX = 'w95a1';
const MAX_BODY = 64 * 1024;
const MAX_DEVICES = 10;
const CHALLENGE_MS = 60 * 1000;
const ANSWER_MS = 15 * 1000;
const PER_MINUTE = 40; // requests per caller address, per PC
const MINUTE_MS = 60 * 1000;
const MAX_CALLERS = 10000; // addresses counted at once, per PC
const STALE_MS = 80 * 1000; // the PC pings every 30 s
const TURN_TTL = 12 * 60 * 60;
const STUN = [{ urls: ['stun:stun.cloudflare.com:3478'] }];

const text = new TextEncoder();
const hex = (buf) => [...new Uint8Array(buf)].map((b) => b.toString(16).padStart(2, '0')).join('');
const sha256 = async (bytes) => hex(await crypto.subtle.digest('SHA-256', bytes));
const fromB64 = (s) => Uint8Array.from(atob(s), (c) => c.charCodeAt(0));
const json = (status, body) => new Response(JSON.stringify(body), { status, headers: { 'content-type': 'application/json', 'cache-control': 'no-store' } });
const refuse = (status, message) => json(status, { error: message });

/** ECDSA P-256 / SHA-256; key is SPKI, signature is the raw 64 bytes, both base64. */
async function verify(key, signature, parts) {
  try {
    const k = await crypto.subtle.importKey('spki', fromB64(key), { name: 'ECDSA', namedCurve: 'P-256' }, false, ['verify']);
    return await crypto.subtle.verify({ name: 'ECDSA', hash: 'SHA-256' }, k, fromB64(signature), text.encode([PREFIX, ...parts].join('\n')));
  } catch {
    return false;
  }
}

/** Compares two secrets without leaking where they differ. */
async function sameSecret(a, b) {
  const [x, y] = await Promise.all([a, b].map((s) => sha256(text.encode(String(s)))));
  let diff = 0;
  for (let i = 0; i < x.length; i++) diff |= x.charCodeAt(i) ^ y.charCodeAt(i);
  return diff === 0;
}

const random = () => hex(crypto.getRandomValues(new Uint8Array(16)));

export default {
  async fetch(request, env) {
    const m = /^\/v1\/pc\/([0-9a-f]{64})(\/(challenge|status|connect))?$/.exec(new URL(request.url).pathname);
    if (!m) return refuse(404, 'Not found.');
    const upgrade = (request.headers.get('upgrade') || '').toLowerCase() === 'websocket';
    if (m[3] ? request.method !== 'POST' : !upgrade) return refuse(405, 'Not allowed.');
    return env.RENDEZVOUS.get(env.RENDEZVOUS.idFromName(m[1])).fetch(request);
  },
};

export class Rendezvous {
  constructor(state, env) {
    this.state = state;
    this.env = env;
    this.challenges = new Map(); // challenge -> expiry
    this.rates = new Map(); // caller ip -> {from, count}, oldest first
    this.waiting = new Map(); // request id -> {device, done}
    state.setWebSocketAutoResponse(new WebSocketRequestResponsePair('ping', 'pong'));
  }

  issue() {
    const now = Date.now();
    for (const [c, until] of this.challenges) if (until < now || this.challenges.size > 50) this.challenges.delete(c);
    const c = random();
    this.challenges.set(c, now + CHALLENGE_MS);
    return c;
  }

  /** A challenge is good once. */
  spend(c) {
    const until = this.challenges.get(c);
    this.challenges.delete(c);
    return until > Date.now();
  }

  /**
   * Counted in memory: this object handles all of its PC's requests, and Cloudflare drops it, counts
   * and all, when nobody calls. Only minutes that are over are cleaned up, a few per request, which
   * is more than a request can add. With every place taken by an address that is still being counted,
   * a new one has to wait: forgetting one instead would let a crowd wipe an attacker's count.
   */
  limited(ip) {
    const now = Date.now();
    const over = (r) => now - r.from > MINUTE_MS;
    let look = 10;
    for (const [other, r] of this.rates) {
      if (!over(r) || look-- === 0) break; // the rest started later
      this.rates.delete(other);
    }
    let r = this.rates.get(ip);
    if (!r || over(r)) {
      this.rates.delete(ip); // so that it goes to the end
      if (this.rates.size >= MAX_CALLERS) return true;
      this.rates.set(ip, (r = { from: now, count: 0 }));
    }
    return ++r.count > PER_MINUTE;
  }

  /** The PC's authenticated socket, or null. Drops one that has stopped pinging (slept, lost Wi-Fi). */
  pc() {
    for (const ws of this.state.getWebSockets()) {
      const info = ws.deserializeAttachment();
      if (!info || !info.devices) continue;
      const last = this.state.getWebSocketAutoResponseTimestamp(ws);
      if (Date.now() - Math.max(info.since, last ? last.getTime() : 0) > STALE_MS) {
        ws.close(4000, 'stale');
        continue;
      }
      return { ws, info };
    }
    return null;
  }

  async iceServers() {
    const { TURN_KEY_ID: id, TURN_KEY_API_TOKEN: token } = this.env;
    if (!id || !token) return STUN;
    try {
      const r = await fetch(`https://rtc.live.cloudflare.com/v1/turn/keys/${id}/credentials/generate-ice-servers`, {
        method: 'POST',
        headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json' },
        body: JSON.stringify({ ttl: TURN_TTL }),
      });
      if (!r.ok) throw new Error(`TURN ${r.status}`);
      return (await r.json()).iceServers;
    } catch (e) {
      console.log(e.message); // direct connections still work without the relay
      return STUN;
    }
  }

  async fetch(request) {
    const url = new URL(request.url);
    const [, , , pcId, action] = url.pathname.split('/');
    const ip = request.headers.get('cf-connecting-ip') || 'local';
    if (this.limited(ip)) return refuse(429, 'Too many tries. Wait a minute.');

    if (!action) {
      // A socket that hasn't signed in can do nothing but sign in. Only a few are kept, the newest,
      // so strangers holding sockets open can't shut the real PC out.
      const unsigned = this.state.getWebSockets()
        .filter((w) => !w.deserializeAttachment()?.devices)
        .sort((a, b) => a.deserializeAttachment().since - b.deserializeAttachment().since);
      while (unsigned.length >= 3) unsigned.shift().close(1008, 'too many connections');
      const [client, server] = Object.values(new WebSocketPair());
      const challenge = random();
      this.state.acceptWebSocket(server);
      server.serializeAttachment({ pcId, challenge, since: Date.now() });
      server.send(JSON.stringify({ t: 'hello', challenge }));
      return new Response(null, { status: 101, webSocket: client });
    }

    const body = await request.text();
    if (body.length > MAX_BODY) return refuse(413, 'Too big.');
    let m;
    try { m = JSON.parse(body); } catch { return refuse(400, 'Bad request.'); }
    if (action === 'challenge') return json(200, { challenge: this.issue() });

    if (!m || typeof m.key !== 'string' || typeof m.sig !== 'string' || m.key.length > 200) return refuse(400, 'Bad request.');
    if (!this.spend(m.challenge)) return refuse(401, 'Expired. Try again.');
    const pc = this.pc();
    // Offline, there is no list of allowed phones to check against, and nothing to reach.
    if (!pc) return action === 'status' ? json(200, { online: false }) : refuse(503, 'The PC is offline.');

    let device;
    try { device = await sha256(fromB64(m.key)); } catch { return refuse(400, 'Bad request.'); }
    if (!pc.info.devices.includes(device)) return refuse(403, 'This phone is not allowed on that PC. Pair them again on Wi-Fi.');

    if (action === 'status') {
      if (!(await verify(m.key, m.sig, ['status', pcId, m.challenge]))) return refuse(403, 'Bad signature.');
      return json(200, { online: true, challenge: this.issue(), iceServers: await this.iceServers() });
    }

    if (typeof m.sdp !== 'string' || !Number.isInteger(m.time)) return refuse(400, 'Bad request.');
    const digest = await sha256(text.encode(m.sdp));
    if (!(await verify(m.key, m.sig, ['offer', pcId, m.challenge, m.time, digest]))) return refuse(403, 'Bad signature.');
    for (const w of this.waiting.values()) if (w.device === device) return refuse(409, 'Already connecting.');

    const id = random();
    const iceServers = await this.iceServers();
    const reply = new Promise((resolve) => {
      const timer = setTimeout(() => resolve(null), ANSWER_MS);
      this.waiting.set(id, { device, done: (a) => { clearTimeout(timer); resolve(a); } });
    });
    pc.ws.send(JSON.stringify({ t: 'offer', id, device, challenge: m.challenge, time: m.time, sdp: m.sdp, sig: m.sig, iceServers }));
    const answer = await reply;
    this.waiting.delete(id);
    if (!answer) return refuse(504, 'The PC did not answer.');
    if (answer.t !== 'answer') return refuse(502, String(answer.message || 'The PC refused.').slice(0, 200));
    return json(200, { sdp: answer.sdp, sig: answer.sig });
  }

  async webSocketMessage(ws, data) {
    const info = ws.deserializeAttachment();
    let m;
    try { m = JSON.parse(typeof data === 'string' && data.length <= MAX_BODY ? data : ''); } catch { return ws.close(1008, 'bad message'); }
    if (!m) return ws.close(1008, 'bad message');
    const list = (v) => (Array.isArray(v) ? v.filter((d) => /^[0-9a-f]{64}$/.test(d)).slice(0, MAX_DEVICES) : []);

    if (!info.devices) {
      let ok = m.t === 'auth' && !!this.env.ENROLL_SECRET && typeof m.key === 'string' && typeof m.sig === 'string';
      ok = ok && (await sameSecret(m.enroll, this.env.ENROLL_SECRET));
      ok = ok && (await sha256(fromB64(m.key))) === info.pcId && (await verify(m.key, m.sig, ['pc', info.pcId, info.challenge]));
      if (!ok) return ws.close(4003, 'not authorised');
      // The newest sign-in wins (the old socket is usually a dead one from before a sleep).
      for (const other of this.state.getWebSockets()) if (other !== ws && other.deserializeAttachment()?.devices) other.close(4001, 'replaced');
      ws.serializeAttachment({ pcId: info.pcId, since: Date.now(), devices: list(m.devices) });
      return ws.send(JSON.stringify({ t: 'ready' }));
    }

    if (m.t === 'devices') return ws.serializeAttachment({ ...info, devices: list(m.devices) });
    if (m.t === 'answer' || m.t === 'refused') this.waiting.get(m.id)?.done(m);
  }

  webSocketClose(ws) {
    try { ws.close(1000); } catch { /* already closed */ }
  }
}
