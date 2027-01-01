const test = require('node:test');
const assert = require('node:assert');
const dgram = require('dgram');
const net = require('net');
const crypto = require('crypto');
const p = require('../remote/protocol');
const { createServer } = require('../remote/server');
const { createInput } = require('../remote/input');

const CODE = 'ABCDEFGHJKMNPQRS';
const nonce = () => crypto.randomBytes(16).toString('hex');

function ask(port, message) {
  return new Promise((resolve, reject) => {
    const s = net.connect(port, '127.0.0.1', () => s.write(JSON.stringify(message) + '\n'));
    let out = '';
    s.on('data', (d) => { out += d; });
    s.on('end', () => resolve(JSON.parse(out)));
    s.on('error', reject);
  });
}

const offer = (code, sdp, n = nonce()) => ({ t: 'offer', nonce: n, sdp, mac: p.mac(code, 'offer', n, sdp) });

async function withServer(run) {
  const calls = [];
  const links = [];
  const server = createServer({ code: () => CODE, answer: async (sdp) => { calls.push(sdp); return 'ANSWER for ' + sdp; }, link: (...a) => links.push(a), port: 0 });
  const port = await server.start();
  try { await run(port, calls, links); } finally { server.stop(); }
}

test('codes are 16 unambiguous characters, and typing them loosely works', () => {
  const code = p.newCode();
  assert.match(code, /^[A-HJKMNP-Z2-9]{16}$/);
  assert.strictEqual(p.normalizeCode(p.formatCode(code).toLowerCase() + ' '), code);
});

// The same vector is checked by the phone's PcLinkTest, so the two sides can't drift apart.
test('MAC matches the phone', () => {
  assert.strictEqual(p.mac('abcd efgh jkmn pqrs', 'offer', '00112233445566778899aabbccddeeff', 'v=0\r\n').slice(0, 8), 'bd78dde8');
});

test('the right code gets a signed answer, once per offer', () => withServer(async (port, calls) => {
  const m = offer(CODE, 'SDP');
  const r = await ask(port, m);
  assert.strictEqual(r.t, 'answer');
  assert.strictEqual(r.mac, p.mac(CODE, 'answer', m.nonce, r.sdp));
  assert.strictEqual((await ask(port, m)).t, 'error', 'replay');
  assert.strictEqual(calls.length, 1);
}));

test('a changed offer or a wrong code is refused and five lock the address out', () => withServer(async (port, calls) => {
  const tampered = offer(CODE, 'SDP');
  tampered.sdp = 'EVIL';
  assert.strictEqual((await ask(port, tampered)).message, 'Wrong pairing code.');
  for (let i = 0; i < 4; i++) await ask(port, offer('ZZZZZZZZZZZZZZZZ', 'SDP'));
  assert.match((await ask(port, offer(CODE, 'SDP'))).message, /Too many/);
  assert.strictEqual(calls.length, 0);
}));

test('discovery answers', () => withServer(async (port) => {
  const s = dgram.createSocket('udp4');
  const reply = await new Promise((resolve, reject) => {
    s.on('message', (d) => resolve(JSON.parse(d)));
    s.send(p.DISCOVERY, port, '127.0.0.1');
    setTimeout(() => reject(new Error('no reply')), 2000);
  });
  s.close();
  assert.strictEqual(reply.app, 'win95-pc');
  assert.strictEqual(reply.port, port);
}));

test('only home network addresses are served', () => {
  for (const ip of ['192.168.1.5', '10.0.0.2', '172.20.1.1', '::ffff:192.168.0.9', '127.0.0.1']) assert.ok(p.isLanAddress(ip), ip);
  for (const ip of ['8.8.8.8', '100.101.102.103', '172.32.0.1', '::1', '2001:db8::1', '']) assert.ok(!p.isLanAddress(ip), ip);
});

test('a tap lands on the monitor being shown', () => {
  // As on a desk with a monitor either side of the main one.
  const all = [-1920, 0, 1920].map((x) => ({ x, y: 0, width: 1920, height: 1080 }));
  const pixel = (area, x) => {
    const [, mx] = p.commands({ t: 'move', x, y: 0 }, area)[0].split(' ').map(Number);
    return -1920 + Math.round((mx / 65535) * 5759);
  };
  assert.deepStrictEqual(all.map((r) => [pixel(p.area(r, all), 0), pixel(p.area(r, all), 1)]), [[-1920, -1], [0, 1919], [1920, 3839]]);
  assert.deepStrictEqual(p.area(all[1], [all[1]]), { x: 0, y: 0, w: 1, h: 1 });
});

test('input messages become commands; junk does nothing', () => {
  assert.deepStrictEqual(p.commands({ t: 'move', x: 0, y: 1 }), ['M 0 65535']);
  assert.deepStrictEqual(p.commands({ t: 'down', b: 'right', x: 0.5, y: 0.5 }), ['M 32768 32768', 'B right 1']);
  assert.deepStrictEqual(p.commands({ t: 'key', k: 'Tab', mods: ['alt', 'alt', 'nonsense', '__proto__'] }), ['K 18 1', 'K 9 1', 'K 9 0', 'K 18 0']);
  assert.deepStrictEqual(p.commands({ t: 'wheel', dy: 99999, dx: 0 }), ['W 0 1200']);
  assert.strictEqual(Buffer.from(p.commands({ t: 'text', s: 'hi é' })[0].slice(2), 'base64').toString('utf16le'), 'hi é');
  for (const bad of [null, {}, { t: 'move', x: 2, y: 0 }, { t: 'down', b: 'x\nK 1 1' }, { t: 'key', k: 'toString' }, { t: 'text', s: 5 }, { t: 'exec' }]) {
    assert.deepStrictEqual(p.commands(bad), [], JSON.stringify(bad));
  }
});

test('whatever is still held is released on disconnect', () => {
  const lines = [];
  const input = createInput((l) => lines.push(l));
  input.handle({ t: 'down', b: 'left' });
  input.handle({ t: 'key', k: 'A', mods: ['ctrl'] });
  lines.length = 0;
  input.releaseAll();
  assert.deepStrictEqual(lines, ['B left 0']);
});

test('a linking phone hands over its bridge, encrypted, and only its own address is used', () => withServer(async (port, _calls, links) => {
  const n = nonce();
  const box = p.seal(CODE, { port: 8095, token: 'WXYZ-2345', host: '10.9.9.9' });
  assert.ok(!Buffer.from(box, 'hex').toString('latin1').includes('WXYZ'));
  const r = await ask(port, { t: 'link', nonce: n, box, mac: p.mac(CODE, 'link', n, box) });
  assert.strictEqual(r.mac, p.mac(CODE, 'linked', n, box));
  assert.deepStrictEqual(links, [['127.0.0.1:8095', 'WXYZ-2345', undefined]]);
  assert.strictEqual(r.box, undefined); // nothing to say back
  assert.throws(() => p.unseal('ZZZZZZZZZZZZZZZZ', box));
}));

test('the minimize button needs nothing from the phone', () => {
  assert.deepStrictEqual(p.commands({ t: 'minimize' }), ['N']);
});

test("pairing swaps device keys, encrypted and tied to this request", async () => {
  let got = null;
  const server = createServer({ code: () => CODE, answer: async () => '', link: (_a, _t, device) => { got = device; return { pcKey: 'PCKEY', cloud: 'https://x' }; }, port: 0 });
  const port = await server.start();
  try {
    const n = nonce();
    const box = p.seal(CODE, { port: 8095, token: 'WXYZ-2345', device: { key: 'PHONEKEY', name: 'A phone' } });
    const r = await ask(port, { t: 'link', nonce: n, box, mac: p.mac(CODE, 'link', n, box) });
    assert.deepStrictEqual(got, { key: 'PHONEKEY', name: 'A phone' });
    assert.deepStrictEqual(p.unseal(CODE, r.box), { pcKey: 'PCKEY', cloud: 'https://x', nonce: n });
    assert.ok(!Buffer.from(r.box, 'hex').toString('latin1').includes('PCKEY'));
  } finally {
    server.stop();
  }
});

test('device signatures: only the right key over the right words', () => {
  const id = require('../remote/identity');
  const a = id.newKeys();
  const sig = id.sign(a.privateKey, ['offer', 'x']);
  assert.ok(id.verify(a.publicKey, sig, ['offer', 'x']));
  assert.ok(!id.verify(a.publicKey, sig, ['offer', 'y']));
  assert.ok(!id.verify(id.newKeys().publicKey, sig, ['offer', 'x']));
  assert.ok(!id.verify('junk', sig, ['offer', 'x']));
});

test('asks the helper whether the pointer is over text', async () => {
  const lines = [];
  const input = createInput((l) => lines.push(l));
  const answer = input.probe();
  assert.deepStrictEqual(lines, ['C']);
  input.reply('READY'); // anything else the helper prints is ignored
  input.reply('C 1');
  assert.strictEqual(await answer, true);
  const shown = input.showYouTube({ x: -960.5, y: 540 });
  assert.strictEqual(lines[1], 'Y -960 540');
  input.reply('Y 0'); // no YouTube window yet
  assert.strictEqual(await shown, false);
});

// The same link is read by the phone's PcLinkTest.
test('the QR code holds what the phone needs', () => {
  const link = p.pairLink({ host: '192.168.1.20', port: 8195, code: 'ABCD-EFGH-JKMN-PQRS', name: 'My PC & co' });
  assert.strictEqual(link, 'win95pc://pair?host=192.168.1.20&port=8195&code=ABCDEFGHJKMNPQRS&name=My%20PC%20%26%20co');
});

test('finds hardware addresses however they are written', () => {
  const { macsIn } = require('../remote/wake');
  assert.deepStrictEqual(
    macsIn('AA-BB-CC-DD-EE-0F\r\n00:00:00:00:00:00 aa:bb:cc:dd:ee:0f 12:34:56:78:9a:bc junk'),
    ['AA:BB:CC:DD:EE:0F', '12:34:56:78:9A:BC'],
  );
});
