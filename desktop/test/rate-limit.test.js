// The rendezvous service's request counting (cloud/worker.js), with a clock of our own: the part
// that wrangler can't show in seconds. The real service's answer is in anywhere.test.js.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('fs');
const path = require('path');

const PER_MINUTE = 40;
const MAX = 10000;

async function service(t) {
  t.mock.timers.enable({ apis: ['Date'], now: 1_000_000 });
  globalThis.WebSocketRequestResponsePair ??= class {};
  const source = fs.readFileSync(path.join(__dirname, '../../cloud/worker.js'), 'utf8');
  const { Rendezvous } = await import('data:text/javascript;base64,' + Buffer.from(source).toString('base64'));
  const s = new Rendezvous({ setWebSocketAutoResponse() {} }, {});
  const use = (ip, times) => { let refused = 0; for (let i = 0; i < times; i++) if (s.limited(ip)) refused++; return refused; };
  return { s, use, pass: (ms) => t.mock.timers.tick(ms) };
}

test('rate limit: 40 a minute per address, then again after the minute', async (t) => {
  const { use, pass } = await service(t);
  assert.equal(use('a', PER_MINUTE), 0);
  assert.equal(use('a', 5), 5);
  assert.equal(use('b', 1), 0);
  pass(60_000);
  assert.equal(use('a', 1), 1); // still the same minute
  pass(1);
  assert.equal(use('a', PER_MINUTE + 1), 1);
});

test('rate limit: a burst of other addresses does not reset a counter', async (t) => {
  const { use } = await service(t);
  use('attacker', PER_MINUTE);
  for (let i = 0; i < 2000; i++) use('ip' + i, 1); // used to wipe everything at 500
  assert.equal(use('attacker', 1), 1);
});

test('rate limit: old entries go, active ones stay, a few per request', async (t) => {
  const { s, use, pass } = await service(t);
  for (let i = 0; i < 1000; i++) use('old' + i, 1);
  pass(50_000);
  use('active', PER_MINUTE);
  pass(20_000);
  const before = s.rates.size;
  use('active', 1);
  const removed = before - s.rates.size;
  assert.ok(removed > 0 && removed <= 10, `removed ${removed}`);
  for (let i = 0; i < 200; i++) assert.equal(use('active', 1), 1); // cleaning over and over
  assert.deepEqual([...s.rates.keys()], ['active']);
});

test('rate limit: a renewed address is not cleaned up as an old one', async (t) => {
  const { s, use, pass } = await service(t);
  use('a', 1);
  use('b', 1);
  pass(60_001);
  use('a', PER_MINUTE);
  pass(30_000);
  use('c', 1);
  assert.equal(use('a', 1), 1);
  assert.deepEqual([...s.rates.keys()], ['a', 'c']);
});

test('rate limit: when full of active addresses, new ones wait and known ones keep their count', async (t) => {
  const { s, use, pass } = await service(t);
  use('attacker', PER_MINUTE);
  use('pc', 1);
  for (let i = 0; i < MAX + 500; i++) use('ip' + i, 1);
  assert.equal(s.rates.size, MAX);
  assert.equal(use('new', 1), 1);
  assert.equal(use('pc', 1), 0);
  assert.equal(use('attacker', 1), 1);
  pass(60_001);
  assert.equal(use('new', PER_MINUTE + 1), 1);
  assert.ok(s.rates.size < MAX);
});
