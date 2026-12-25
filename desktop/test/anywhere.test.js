// The rendezvous service (cloud/worker.js, run locally by `wrangler dev`) with the PC's real client
// and a stand-in phone. Needs wrangler installed: `npm run test:anywhere`. This is simulated
// networking on one machine; it says nothing about NAT traversal between real networks.
const test = require('node:test');
const assert = require('node:assert');
const { spawn, execSync } = require('child_process');
const path = require('path');
const id = require('../remote/identity');
const { createCloud } = require('../remote/cloud');

const PORT = 8797;
const URL_ = `http://127.0.0.1:${PORT}`;
const SECRET = 'test-enroll-secret';
let worker = null;

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
async function until(check, ms = 15000) {
  const end = Date.now() + ms;
  while (!(await check())) {
    if (Date.now() > end) throw new Error('timed out');
    await sleep(100);
  }
}

async function startWorker() {
  worker = spawn(`wrangler dev --config "${path.join(__dirname, '../../cloud/wrangler.toml')}" --port ${PORT} --ip 127.0.0.1 --var ENROLL_SECRET:${SECRET}`, { shell: true, stdio: 'ignore', detached: process.platform !== 'win32' });
  await until(() => fetch(URL_).then(() => true, () => false), 60000);
}
function stopWorker() {
  if (!worker) return;
  if (process.platform === 'win32') execSync(`taskkill /pid ${worker.pid} /T /F`, { stdio: 'ignore' });
  else process.kill(-worker.pid); // the whole group: the shell and wrangler under it
  worker = null;
}
test.before(startWorker);
test.after(stopWorker);

const post = async (pcId, action, body) => {
  const r = await fetch(`${URL_}/v1/pc/${pcId}/${action}`, { method: 'POST', body: JSON.stringify(body) });
  return { status: r.status, ...(await r.json()) };
};

async function status(pcId, phone, change = (b) => b) {
  const { challenge } = await post(pcId, 'challenge', {});
  return post(pcId, 'status', change({ key: phone.publicKey, challenge, sig: id.sign(phone.privateKey, ['status', pcId, challenge]) }));
}

function offerBody(pcId, phone, challenge, sdp = 'OFFER', time = Date.now()) {
  return { key: phone.publicKey, challenge, time, sdp, sig: id.sign(phone.privateKey, ['offer', pcId, challenge, time, id.sha256(sdp)]) };
}

async function connect(pcId, phone, change = (b) => b, sdp, time) {
  const s = await status(pcId, phone);
  const body = change(offerBody(pcId, phone, s.challenge, sdp, time));
  return { body, reply: await post(pcId, 'connect', body) };
}

/** A PC that has paired with `phones`, signed in to the service. */
async function withPc(run, { enroll = SECRET, phones = [id.newKeys()], expect = 'online', delay = 0 } = {}) {
  const identity = id.newKeys();
  const devices = phones.map((p, i) => ({ key: p.publicKey, name: 'Phone ' + i }));
  const offers = [];
  let state = '';
  const pc = createCloud({
    url: URL_, enroll, identity, devices: () => devices, backoff: 200,
    answer: async (sdp, ice) => { offers.push({ sdp, ice }); await sleep(delay); return 'ANSWER to ' + sdp; },
    onState: (s) => { state = s; },
  });
  pc.start();
  try {
    await until(() => state === expect);
    await run({ pc, pcId: pc.pcId, identity, devices, offers, phone: phones[0], state: () => state });
  } finally {
    pc.stop();
  }
}

test('an authorised phone gets an answer signed by the PC', () => withPc(async ({ pcId, identity, phone, offers }) => {
  const s = await status(pcId, phone);
  assert.strictEqual(s.online, true);
  assert.match(s.iceServers[0].urls[0], /^stun:/);
  const { body, reply } = await connect(pcId, phone);
  assert.strictEqual(reply.sdp, 'ANSWER to OFFER');
  assert.ok(id.verify(identity.publicKey, reply.sig, ['answer', pcId, id.idOf(phone.publicKey), body.challenge, id.sha256(reply.sdp)]));
  assert.strictEqual(offers.length, 1);
}));

test('a phone the PC never paired with gets nowhere, even knowing the PC id', () => withPc(async ({ pcId, offers }) => {
  const stranger = id.newKeys();
  assert.strictEqual((await status(pcId, stranger)).status, 403);
  const { challenge } = await post(pcId, 'challenge', {});
  assert.strictEqual((await post(pcId, 'connect', offerBody(pcId, stranger, challenge))).status, 403);
  assert.strictEqual(offers.length, 0);
}));

test('bad signatures, a swapped offer and replays are refused', () => withPc(async ({ pcId, phone, offers }) => {
  const other = id.newKeys();
  assert.strictEqual((await status(pcId, phone, (b) => ({ ...b, sig: id.sign(other.privateKey, ['status', pcId, b.challenge]) }))).status, 403);
  assert.strictEqual((await connect(pcId, phone, (b) => ({ ...b, sdp: 'SOMEONE ELSE' }))).reply.status, 403);
  const { body, reply } = await connect(pcId, phone);
  assert.strictEqual(reply.status, 200);
  assert.strictEqual((await post(pcId, 'connect', body)).status, 401);
  assert.strictEqual(offers.length, 1);
}));

test('the PC itself refuses a request dated outside its window', () => withPc(async ({ pcId, phone, offers }) => {
  const { reply } = await connect(pcId, phone, (b) => b, 'OFFER', Date.now() - 3600000);
  assert.strictEqual(reply.status, 502);
  assert.match(reply.error, /clock/);
  assert.strictEqual(offers.length, 0);
}));

test('removing a phone cuts it off at once', () => withPc(async ({ pc, pcId, phone, devices }) => {
  assert.strictEqual((await connect(pcId, phone)).reply.status, 200);
  devices.length = 0;
  pc.devicesChanged();
  await sleep(300);
  assert.strictEqual((await status(pcId, phone)).status, 403);
}));

test('two requests at once from one phone: one is turned away', () => withPc(async ({ pcId, phone }) => {
  const [a, b] = [await status(pcId, phone), await status(pcId, phone)];
  const first = post(pcId, 'connect', offerBody(pcId, phone, a.challenge));
  await sleep(150);
  assert.strictEqual((await post(pcId, 'connect', offerBody(pcId, phone, b.challenge))).status, 409);
  assert.strictEqual((await first).status, 200);
}, { delay: 800 }));

test('a PC without the setup secret is not let in', () => withPc(async ({ pcId, phone }) => {
  assert.deepStrictEqual(await status(pcId, phone), { status: 200, online: false });
}, { enroll: 'guess', expect: 'refused' }));

test('a PC that stops shows as offline, and as online again after a restart', () => withPc(async ({ pc, pcId, phone, state }) => {
  pc.stop();
  await until(async () => (await status(pcId, phone)).online === false);
  const s = await status(pcId, phone);
  assert.strictEqual(s.online, false);
  pc.start();
  await until(() => state() === 'online');
  assert.strictEqual((await status(pcId, phone)).online, true);
}));

test('the PC reconnects by itself after the service goes away', () => withPc(async ({ pcId, phone, state }) => {
  stopWorker();
  await until(() => state() !== 'online');
  await startWorker();
  await until(() => state() === 'online', 40000);
  assert.strictEqual((await connect(pcId, phone)).reply.status, 200);
}));

test('strangers holding sockets open cannot keep the PC out', () => withPc(async ({ pc, pcId, state }) => {
  const WebSocket = require('ws');
  pc.stop();
  const idle = Array.from({ length: 5 }, () => new WebSocket(`ws://127.0.0.1:${PORT}/v1/pc/${pcId}`));
  idle.forEach((w) => w.on('error', () => {}));
  await sleep(500);
  pc.start();
  await until(() => state() === 'online');
  idle.forEach((w) => w.terminate());
}));

test('too many requests in a minute are turned away, for that PC only', async () => {
  const [a, b] = [id.sha256('rate a'), id.sha256('rate b')];
  const answers = [];
  for (let i = 0; i < 42; i++) answers.push((await post(a, 'challenge', {})).status);
  assert.deepEqual(answers, [...Array(40).fill(200), 429, 429]);
  assert.equal((await post(b, 'challenge', {})).status, 200);
});

test('nobody else can sign in as this PC', () => withPc(async ({ pcId, phone }) => {
  const WebSocket = require('ws');
  const thief = id.newKeys();
  const ws = new WebSocket(`ws://127.0.0.1:${PORT}/v1/pc/${pcId}`);
  const code = await new Promise((resolve, reject) => {
    ws.on('message', (d) => {
      const m = JSON.parse(d);
      if (m.t === 'hello') ws.send(JSON.stringify({ t: 'auth', key: thief.publicKey, enroll: SECRET, devices: [], sig: id.sign(thief.privateKey, ['pc', pcId, m.challenge]) }));
    });
    ws.on('close', resolve);
    ws.on('error', reject);
  });
  assert.strictEqual(code, 4003);
  assert.strictEqual((await status(pcId, phone)).online, true);
}));
