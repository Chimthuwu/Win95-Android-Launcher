'use strict';
/*
 * My Briefcase sync: the pure plan (three-way cases), a folder-backed fake phone
 * for end-to-end convergence, and a real WebSocket fake phone for the wire protocol.
 * Run with: npm test
 */

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('fs');
const os = require('os');
const path = require('path');
const crypto = require('crypto');
const http = require('http');
const { WebSocketServer } = require('ws');

const { scanLocal, planSync, validateRelPath, fingerprintFromScan } = require('../briefcase/manifest');
const { BriefcaseSync } = require('../briefcase/sync');
const { WsBriefcaseTransport, PHONE_PREFIX } = require('../briefcase/transport');
const { BriefcaseTargetStore } = require('../briefcase/pairing');
const { SuitcaseManager, OWNER_MARKER, BACKGROUND_ARG } = require('../briefcase/suitcase');

const NOW = new Date(2026, 0, 2, 3, 4, 5);
const file = (hash, mtime = 1000, size = 10) => ({ dir: false, size, mtime, hash });
const dir = (mtime = 1000) => ({ dir: true, size: 0, mtime, hash: null });
const mapOf = (o) => new Map(Object.entries(o));
const kinds = (plan) => plan.ops.map((o) => `${o.kind}:${o.side}:${o.path || `${o.from}->${o.to}`}`);

function tmpdir(t) {
  const d = fs.mkdtempSync(path.join(os.tmpdir(), 'win95-bc-test-'));
  t.after(() => fs.rmSync(d, { recursive: true, force: true }));
  return d;
}
function write(root, rel, text) {
  const abs = path.join(root, ...rel.split('/'));
  fs.mkdirSync(path.dirname(abs), { recursive: true });
  fs.writeFileSync(abs, text);
  return abs;
}
const read = (root, rel) => fs.readFileSync(path.join(root, ...rel.split('/')), 'utf8');

/** A "phone" that is just another folder, speaking the engine's remote interface. */
class FolderRemote {
  constructor(root) {
    this.root = root;
    this.cache = new Map();
  }
  isConnected() { return true; }
  async scan({ verify = false } = {}) { return scanLocal(this.root, this.cache, { rehashAll: verify }); }
  _abs(rel) { return path.join(this.root, ...rel.split('/')); }
  async downloadTo(rel, tmp) { fs.copyFileSync(this._abs(rel), tmp); const st = fs.statSync(this._abs(rel)); return { size: st.size, mtime: Math.round(st.mtimeMs) }; }
  async uploadFrom(rel, src) { fs.mkdirSync(path.dirname(this._abs(rel)), { recursive: true }); fs.copyFileSync(src, this._abs(rel)); }
  async mkdir(rel) { fs.mkdirSync(this._abs(rel), { recursive: true }); }
  async delete(rel) { fs.rmSync(this._abs(rel), { recursive: true, force: true }); }
  async rename(from, to) {
    fs.mkdirSync(path.dirname(this._abs(to)), { recursive: true });
    if (!fs.existsSync(this._abs(from))) throw new Error('That file no longer exists.');
    fs.renameSync(this._abs(from), this._abs(to));
  }
  async copyWithin(from, to) { fs.mkdirSync(path.dirname(this._abs(to)), { recursive: true }); fs.copyFileSync(this._abs(from), this._abs(to)); }
}

// ---------------------------------------------------------------------------------------------
// The pure plan
// ---------------------------------------------------------------------------------------------

test('plan: new local file uploads, new remote file downloads, dirs are made', () => {
  const plan = planSync(mapOf({}), mapOf({ 'a.txt': file('a'), 'sub': dir() }), mapOf({ 'b.txt': file('b') }), { now: NOW });
  assert.ok(kinds(plan).includes('mkdir:remote:sub'));
  assert.ok(plan.ops.some((o) => o.kind === 'write' && o.side === 'remote' && o.path === 'a.txt' && o.srcSide === 'local'));
  assert.ok(plan.ops.some((o) => o.kind === 'write' && o.side === 'local' && o.path === 'b.txt' && o.srcSide === 'remote'));
  assert.equal(plan.nextBase.get('a.txt').hash, 'a');
  assert.equal(plan.nextBase.get('b.txt').hash, 'b');
});

test('plan: one-sided edit propagates; untouched files do nothing', () => {
  const base = mapOf({ 'a.txt': file('old') });
  const edited = planSync(base, mapOf({ 'a.txt': file('new') }), mapOf({ 'a.txt': file('old') }), { now: NOW });
  assert.deepEqual(kinds(edited), ['write:remote:a.txt']);
  const editedThere = planSync(base, mapOf({ 'a.txt': file('old') }), mapOf({ 'a.txt': file('new') }), { now: NOW });
  assert.deepEqual(kinds(editedThere), ['write:local:a.txt']);
  const calm = planSync(base, mapOf({ 'a.txt': file('old') }), mapOf({ 'a.txt': file('old') }), { now: NOW });
  assert.deepEqual(calm.ops, []);
});

test('plan: deletion propagates both ways, and a delete-vs-edit resurrects the edit', () => {
  const base = mapOf({ 'a.txt': file('x'), 'b.txt': file('y'), 'c.txt': file('z') });
  // a deleted on PC, unchanged on phone -> phone copy deleted.
  // b deleted on PC but edited on phone -> comes back on the PC.
  // c deleted on phone, unchanged on PC -> PC copy deleted.
  const plan = planSync(base,
    mapOf({ 'c.txt': file('z') }),
    mapOf({ 'a.txt': file('x'), 'b.txt': file('y2') }),
    { now: NOW });
  assert.ok(kinds(plan).includes('delete:remote:a.txt'));
  assert.ok(kinds(plan).includes('delete:local:c.txt'));
  assert.ok(plan.ops.some((o) => o.kind === 'write' && o.side === 'local' && o.path === 'b.txt'));
  assert.equal(plan.nextBase.has('a.txt'), false);
  assert.equal(plan.nextBase.get('b.txt').hash, 'y2');
});

test('plan: both sides edit the same file — PC keeps the name, phone version is preserved', () => {
  const base = mapOf({ 'notes.txt': file('base') });
  const plan = planSync(base, mapOf({ 'notes.txt': file('pc') }), mapOf({ 'notes.txt': file('phone') }), { now: NOW });
  const cp = 'notes (conflict phone 20260102-030405).txt';
  assert.equal(plan.nextBase.get('notes.txt').hash, 'pc');
  assert.equal(plan.nextBase.get(cp).hash, 'phone');
  assert.deepEqual(plan.conflicts, [{ path: 'notes.txt', conflictPath: cp, kind: 'both-modified' }]);
  // The conflict copy must be downloaded before the phone original is overwritten.
  const conflictIdx = plan.ops.findIndex((o) => o.path === cp);
  const overwriteIdx = plan.ops.findIndex((o) => o.side === 'remote' && o.path === 'notes.txt');
  assert.ok(conflictIdx >= 0 && overwriteIdx > conflictIdx);
});

test('plan: both create different files at one path, and identical ones merge quietly', () => {
  const clash = planSync(mapOf({}), mapOf({ 'x.txt': file('pc') }), mapOf({ 'x.txt': file('ph') }), { now: NOW });
  assert.equal(clash.conflicts.length, 1);
  assert.equal(clash.nextBase.get('x.txt').hash, 'pc');
  const same = planSync(mapOf({}), mapOf({ 'x.txt': file('same') }), mapOf({ 'x.txt': file('same') }), { now: NOW });
  assert.deepEqual(same.ops, []);
  assert.equal(same.nextBase.get('x.txt').hash, 'same');
  // Same edit on both sides converges without a conflict copy.
  const conv = planSync(mapOf({ 'x.txt': file('old') }), mapOf({ 'x.txt': file('new') }), mapOf({ 'x.txt': file('new') }), { now: NOW });
  assert.deepEqual(conv.ops, []);
});

test('plan: a file rename on the PC renames it on the phone (no re-copy)', () => {
  const base = mapOf({ 'old name.txt': file('h1'), 'keep.txt': file('k') });
  const plan = planSync(base,
    mapOf({ 'new name.txt': file('h1'), 'keep.txt': file('k') }),
    mapOf({ 'old name.txt': file('h1'), 'keep.txt': file('k') }),
    { now: NOW });
  assert.deepEqual(kinds(plan), ['rename:remote:old name.txt->new name.txt']);
  assert.ok(plan.nextBase.has('new name.txt'));
});

test('plan: only the capitals change, also with an edit, a twin or a folder', () => {
  const plan = (base, local, remote) => planSync(mapOf(base), mapOf(local), mapOf(remote), { now: NOW });
  const twins = { 'a.txt': file('h'), 'copy.txt': file('h') };
  assert.deepEqual(kinds(plan(twins, { 'A.txt': file('h'), 'copy.txt': file('h') }, twins)), ['rename:remote:a.txt->A.txt']);
  const edited = plan({ 'a.txt': file('h') }, { 'A.txt': file('new') }, { 'a.txt': file('h') });
  assert.deepEqual(kinds(edited), ['rename:remote:a.txt->A.txt', 'write:remote:A.txt']);
  assert.deepEqual([...edited.nextBase.keys()], ['A.txt']);
  const empty = { d: dir(), e: dir() };
  assert.deepEqual(kinds(plan(empty, empty, { D: dir(), e: dir() })), ['rename:local:d->D']);
  const tree = { d: dir(), 'd/x.txt': file('x') };
  assert.deepEqual(kinds(plan(tree, tree, { D: dir(), 'D/X.txt': file('x') })), ['rename:local:d->D', 'rename:local:D/x.txt->D/X.txt']);
});

test('e2e: capitals changed on either side arrive on the other, nothing is lost', async (t) => {
  const { engine, localRoot, remoteRoot } = await makeEngine(t);
  const names = (root, d = '.') => fs.readdirSync(path.join(root, d)).filter((n) => !n.startsWith('.')).sort();
  try {
    for (const n of ['one.txt', 'twin.txt', 'docs/in.txt']) write(localRoot, n, 'same');
    await engine.reconcile();
    fs.renameSync(path.join(localRoot, 'one.txt'), path.join(localRoot, 'One.txt'));
    write(localRoot, 'One.txt', 'same, edited');
    fs.renameSync(path.join(remoteRoot, 'docs'), path.join(remoteRoot, 'Docs'));
    fs.renameSync(path.join(remoteRoot, 'twin.txt'), path.join(remoteRoot, 'Twin.txt'));
    await engine.reconcile();
    await engine.reconcile();
    for (const root of [localRoot, remoteRoot]) {
      assert.deepEqual(names(root), ['Docs', 'One.txt', 'Twin.txt', 'seed.txt']);
      assert.equal(read(root, 'One.txt'), 'same, edited');
      assert.equal(read(root, 'Twin.txt'), 'same');
      assert.equal(read(root, 'Docs/in.txt'), 'same');
    }
  } finally {
    engine.stop();
  }
});

test('plan: a folder rename on the phone moves the whole tree on the PC', () => {
  const base = mapOf({ 'docs': dir(), 'docs/a.txt': file('a'), 'docs/sub': dir(), 'docs/sub/b.txt': file('b') });
  const phone = mapOf({ 'papers': dir(), 'papers/a.txt': file('a'), 'papers/sub': dir(), 'papers/sub/b.txt': file('b') });
  const plan = planSync(base, new Map(base), phone, { now: NOW });
  assert.deepEqual(kinds(plan), ['rename:local:docs->papers']);
  assert.ok(plan.nextBase.has('papers/sub/b.txt'));
});

test('plan: deleting a folder on one side deletes it (deepest first) on the other', () => {
  const base = mapOf({ 'd': dir(), 'd/x.txt': file('x'), 'd/sub': dir(), 'd/sub/y.txt': file('y') });
  const plan = planSync(base, mapOf({}), new Map(base), { now: NOW });
  const deletes = plan.ops.filter((o) => o.kind === 'delete').map((o) => o.path);
  assert.deepEqual(deletes, ['d/sub/y.txt', 'd/sub', 'd/x.txt', 'd']);
  assert.equal(plan.nextBase.size, 0);
});

test('plan: file-vs-folder clash keeps the PC entry and preserves the phone folder as a subtree', () => {
  const base = mapOf({});
  const local = mapOf({ 'thing': file('pcfile') });
  const remote = mapOf({ 'thing': dir(), 'thing/inside.txt': file('in') });
  const plan = planSync(base, local, remote, { now: NOW });
  const cp = 'thing (conflict phone 20260102-030405)';
  assert.equal(plan.nextBase.get('thing').hash, 'pcfile');
  assert.equal(plan.nextBase.get(`${cp}/inside.txt`).hash, 'in');
  assert.ok(plan.ops.some((o) => o.kind === 'write' && o.path === 'thing' && o.side === 'remote'));
  assert.ok(plan.ops.some((o) => o.kind === 'write' && o.path === `${cp}/inside.txt`));
});

test('plan: deleting a folder does not delete a file edited inside it on the other side', () => {
  const base = mapOf({ 'd': dir(), 'd/a.txt': file('old') });
  const plan = planSync(base, mapOf({}), mapOf({ 'd': dir(), 'd/a.txt': file('edited') }), { now: NOW });
  assert.equal(plan.nextBase.get('d/a.txt').hash, 'edited');
  assert.ok(plan.nextBase.has('d')); // the folder comes back with its file
  assert.ok(!plan.ops.some((o) => o.kind === 'delete'));
});

test('plan: edits are trusted by hash, not mtime (a touched file does not re-upload)', () => {
  const base = mapOf({ 'a.txt': file('h', 1000) });
  const touched = planSync(base, mapOf({ 'a.txt': file('h', 9999) }), mapOf({ 'a.txt': file('h', 1000) }), { now: NOW });
  assert.deepEqual(touched.ops, []);
});

// ---------------------------------------------------------------------------------------------
// Scans
// ---------------------------------------------------------------------------------------------

test('scanLocal hashes files, skips dotfiles/temps/symlinks, and reuses its cache', async (t) => {
  const root = tmpdir(t);
  write(root, 'a/b.txt', 'hello');
  write(root, '.hidden.txt', 'nope');
  write(root, 'a/.secret/x.txt', 'nope');
  write(root, 'up.briefcase-part', 'nope');
  const cache = new Map();
  const first = await scanLocal(root, cache);
  assert.ok(first.entries.has('a/b.txt'));
  assert.ok(!first.entries.has('.hidden.txt'));
  assert.ok(!first.entries.has('a/.secret'));
  assert.ok(!first.entries.has('up.briefcase-part'));
  const expect = crypto.createHash('sha256').update('hello').digest('hex');
  assert.equal(first.entries.get('a/b.txt').hash, expect);
  assert.ok(cache.has('a/b.txt'));
  // Corrupt the cache hash: a rescan with the same size+mtime must trust the cache…
  cache.set('a/b.txt', { size: 5, mtime: first.entries.get('a/b.txt').mtime, hash: 'cached' });
  const second = await scanLocal(root, cache);
  assert.equal(second.entries.get('a/b.txt').hash, 'cached');
  // …but a size change invalidates it.
  write(root, 'a/b.txt', 'hello!');
  const third = await scanLocal(root, cache);
  assert.notEqual(third.entries.get('a/b.txt').hash, 'cached');
});

// ---------------------------------------------------------------------------------------------
// Engine against a folder-backed fake phone
// ---------------------------------------------------------------------------------------------

async function makeEngine(t) {
  const localRoot = tmpdir(t);
  const remoteRoot = tmpdir(t);
  const stateFile = path.join(tmpdir(t), 'briefcase-state.json');
  write(remoteRoot, 'seed.txt', 'from the phone');
  const engine = new BriefcaseSync({ root: localRoot, remote: new FolderRemote(remoteRoot), stateFile, pollMs: 60000, debounceMs: 10 });
  await engine.start();
  await engine.reconcile();
  return { engine, localRoot, remoteRoot, stateFile };
}

test('engine: files flow both ways and converge, with the base persisted', async (t) => {
  const { engine, localRoot, remoteRoot, stateFile } = await makeEngine(t);
  try {
    assert.equal(read(localRoot, 'seed.txt'), 'from the phone');
    write(localRoot, 'from-pc.txt', 'hello phone');
    write(localRoot, 'nested/dir/deep.txt', 'deep');
    fs.writeFileSync(path.join(remoteRoot, 'seed.txt'), 'edited on the phone');
    await engine.reconcile();
    assert.equal(read(remoteRoot, 'from-pc.txt'), 'hello phone');
    assert.equal(read(remoteRoot, 'nested/dir/deep.txt'), 'deep');
    assert.equal(read(localRoot, 'seed.txt'), 'edited on the phone');
    assert.ok(fs.existsSync(stateFile));
    // A second pass is a no-op (no echo loop).
    await engine.reconcile();
    assert.equal(engine.status().state, 'synced');
  } finally {
    engine.stop();
  }
});

test('engine: offline edits on both sides reconcile on the next pass; conflicts keep both versions', async (t) => {
  const { engine, localRoot, remoteRoot } = await makeEngine(t);
  try {
    write(localRoot, 'shared.txt', 'pc v1');
    await engine.reconcile();
    // "Offline": edit everywhere, rename a folder on the PC, delete a file on the phone.
    write(localRoot, 'shared.txt', 'pc v2');
    write(remoteRoot, 'shared.txt', 'phone v2');
    write(localRoot, 'docs/inner.txt', 'inner');
    await engine.reconcile(); // sync the folder first, then rename it offline below
    fs.mkdirSync(path.join(remoteRoot, 'docs'), { recursive: true });
    fs.renameSync(path.join(localRoot, 'docs'), path.join(localRoot, 'papers'));
    fs.rmSync(path.join(remoteRoot, 'seed.txt'));
    await engine.reconcile();
    assert.equal(read(localRoot, 'shared.txt'), 'pc v2'); // PC version keeps the name
    const conflict = fs.readdirSync(localRoot).find((n) => n.includes('(conflict phone'));
    assert.ok(conflict, 'a conflict copy exists on the PC');
    assert.equal(read(localRoot, conflict), 'phone v2');
    assert.equal(read(remoteRoot, conflict), 'phone v2'); // …and on the phone
    assert.equal(read(remoteRoot, 'papers/inner.txt'), 'inner'); // folder rename propagated
    assert.ok(!fs.existsSync(path.join(localRoot, 'seed.txt'))); // phone deletion propagated
  } finally {
    engine.stop();
  }
});

test('engine: survives a restart by reconciling from the saved base', async (t) => {
  const localRoot = tmpdir(t);
  const remoteRoot = tmpdir(t);
  const stateFile = path.join(tmpdir(t), 'briefcase-state.json');
  const opts = { stateFile, pollMs: 60000, debounceMs: 10 };
  write(localRoot, 'a.txt', 'one');
  const first = new BriefcaseSync({ root: localRoot, remote: new FolderRemote(remoteRoot), ...opts });
  await first.start();
  await first.reconcile();
  first.stop();
  // While the PC app was closed: the phone edited, the PC edited something else.
  write(remoteRoot, 'a.txt', 'one (edited on phone)');
  write(localRoot, 'b.txt', 'two (added on pc)');
  const second = new BriefcaseSync({ root: localRoot, remote: new FolderRemote(remoteRoot), ...opts });
  await second.start();
  await second.reconcile();
  try {
    assert.equal(read(localRoot, 'a.txt'), 'one (edited on phone)');
    assert.equal(read(remoteRoot, 'b.txt'), 'two (added on pc)');
  } finally {
    second.stop();
  }
});

// ---------------------------------------------------------------------------------------------
// The wire protocol, against a fake phone implementing the Kotlin contract
// ---------------------------------------------------------------------------------------------

function startFakePhone(storageRoot) {
  const server = http.createServer((req, res) => { res.writeHead(404); res.end(); });
  const wss = new WebSocketServer({ server });
  const hashCache = new Map();
  const resolve = (rel) => {
    const abs = path.join(storageRoot, ...(rel || '').split('/').filter(Boolean));
    if (!abs.startsWith(path.resolve(storageRoot))) throw new Error('outside');
    return abs;
  };
  async function scanEntries(absRoot) {
    const out = [];
    async function walk(abs, rel) {
      for (const name of fs.readdirSync(abs).sort()) {
        if (name.startsWith('.') || name.endsWith('.briefcase-part')) continue;
        const childAbs = path.join(abs, name);
        const childRel = rel ? `${rel}/${name}` : name;
        const st = fs.statSync(childAbs);
        if (st.isDirectory()) {
          out.push({ path: childRel, dir: true, size: 0, mtime: Math.round(st.mtimeMs), hash: '' });
          await walk(childAbs, childRel);
        } else {
          const key = `${childAbs}:${st.size}:${Math.round(st.mtimeMs)}`;
          if (!hashCache.has(key)) hashCache.set(key, crypto.createHash('sha256').update(fs.readFileSync(childAbs)).digest('hex'));
          out.push({ path: childRel, dir: false, size: st.size, mtime: Math.round(st.mtimeMs), hash: hashCache.get(key) });
        }
      }
    }
    await walk(absRoot, '');
    return out;
  }
  wss.on('connection', (sock) => {
    let authed = false;
    sock.on('message', async (data) => {
      let m;
      try { m = JSON.parse(data.toString()); } catch { return sock.close(); }
      const reply = (obj) => sock.send(JSON.stringify({ ...obj, req: m.req }));
      if (!authed) {
        if (m.type !== 'hello' || m.token !== 'TEST-CODE') { sock.send(JSON.stringify({ type: 'error', message: 'Wrong pairing code.' })); return sock.close(); }
        authed = true;
        sock.send(JSON.stringify({ type: 'welcome', protocol: 1 }));
        return;
      }
      try {
        switch (m.type) {
          case 'fs.scan': {
            const abs = resolve(m.path);
            fs.mkdirSync(abs, { recursive: true });
            reply({ type: 'fs.scan', path: m.path, entries: await scanEntries(abs), complete: true, errors: [] });
            break;
          }
          case 'fs.read': {
            const abs = resolve(m.path);
            const buf = fs.readFileSync(abs);
            const chunk = buf.subarray(m.offset || 0, (m.offset || 0) + 256 * 1024);
            reply({ type: 'fs.data', offset: m.offset || 0, size: buf.length, mtime: Math.round(fs.statSync(abs).mtimeMs), data: chunk.toString('base64'), eof: (m.offset || 0) + chunk.length >= buf.length });
            break;
          }
          case 'fs.write': {
            const abs = resolve(m.path);
            const part = abs + '.briefcase-part';
            const bytes = Buffer.from(m.data || '', 'base64');
            if ((m.offset || 0) === 0) fs.rmSync(part, { force: true });
            fs.appendFileSync(part, bytes);
            if (m.last) {
              if (fs.existsSync(abs) && fs.statSync(abs).isDirectory()) throw new Error('is a directory');
              fs.rmSync(abs, { force: true });
              fs.renameSync(part, abs);
              const hash = crypto.createHash('sha256').update(fs.readFileSync(abs)).digest('hex');
              reply({ type: 'fs.ok', path: m.path, mtime: Math.round(fs.statSync(abs).mtimeMs), hash });
            } else reply({ type: 'fs.ok', offset: (m.offset || 0) + bytes.length });
            break;
          }
          case 'fs.mkdir': {
            const abs = resolve(m.path);
            if (fs.existsSync(abs)) throw new Error('already exists');
            fs.mkdirSync(abs, { recursive: true });
            reply({ type: 'fs.ok' });
            break;
          }
          case 'fs.delete': {
            const abs = resolve(m.path);
            if (!fs.existsSync(abs)) throw new Error('That file no longer exists.');
            fs.rmSync(abs, { recursive: true, force: true });
            reply({ type: 'fs.ok' });
            break;
          }
          case 'fs.rename': {
            const from = resolve(m.path);
            const to = resolve(m.to);
            if (!fs.existsSync(from)) throw new Error('That file no longer exists.');
            if (fs.existsSync(to)) throw new Error('already exists');
            fs.renameSync(from, to);
            reply({ type: 'fs.ok' });
            break;
          }
          case 'ping': sock.send('{"type":"pong"}'); break;
          default: reply({ type: 'fs.error', message: 'Unknown request.' });
        }
      } catch (e) {
        reply({ type: 'fs.error', message: e.message });
      }
    });
  });
  return new Promise((res) => server.listen(0, '127.0.0.1', () => res({ server, port: server.address().port })));
}

test('transport+engine over a real socket: phone folder and PC folder converge', async (t) => {
  const storage = tmpdir(t);
  const localRoot = tmpdir(t);
  const phoneBriefcase = path.join(storage, ...PHONE_PREFIX.split('/'));
  write(phoneBriefcase, 'from phone.txt', 'hello from the phone');
  write(phoneBriefcase, 'big.bin', Buffer.alloc(700 * 1024, 7));
  const { server, port } = await startFakePhone(storage);
  const transport = new WsBriefcaseTransport();
  const engine = new BriefcaseSync({ root: localRoot, remote: transport, stateFile: path.join(tmpdir(t), 's.json'), pollMs: 60000, debounceMs: 10 });
  const connected = new Promise((resolve, reject) => {
    const timer = setTimeout(() => reject(new Error('never connected')), 10000);
    transport.bind({ onConnect: () => { clearTimeout(timer); resolve(); } });
  });
  try {
    await engine.start();
    transport.setTarget(`127.0.0.1:${port}`, 'TEST-CODE');
    await connected;
    await engine.reconcile();
    assert.equal(read(localRoot, 'from phone.txt'), 'hello from the phone');
    assert.equal(fs.statSync(path.join(localRoot, 'big.bin')).size, 700 * 1024);
    // PC -> phone, including a file larger than one chunk and a nested folder.
    write(localRoot, 'to phone.txt', 'hello phone');
    write(localRoot, 'sub/big2.bin', Buffer.alloc(300 * 1024, 3));
    await engine.reconcile();
    assert.equal(read(phoneBriefcase, 'to phone.txt'), 'hello phone');
    assert.equal(fs.statSync(path.join(phoneBriefcase, 'sub/big2.bin')).size, 300 * 1024);
    // Phone-side delete propagates to the PC.
    fs.rmSync(path.join(phoneBriefcase, 'from phone.txt'));
    await engine.reconcile();
    assert.ok(!fs.existsSync(path.join(localRoot, 'from phone.txt')));
    // Rename on the PC propagates as a rename.
    fs.renameSync(path.join(localRoot, 'to phone.txt'), path.join(localRoot, 'renamed.txt'));
    await engine.reconcile();
    assert.equal(read(phoneBriefcase, 'renamed.txt'), 'hello phone');
  } finally {
    engine.stop();
    server.close();
  }
});

// ---------------------------------------------------------------------------------------------
// Data-safety regressions (handoff issues A–E)
// ---------------------------------------------------------------------------------------------

test('validateRelPath rejects traversal, absolute, drive, UNC and backslash paths', () => {
  for (const ok of ['a.txt', 'a/b/c.txt', 'with space.txt', 'a..b.txt', '.hidden/file.txt']) {
    assert.equal(validateRelPath(ok), true, ok);
  }
  for (const bad of [
    '../evil.txt', 'a/../../evil.txt', '/etc/passwd', '\\windows\\evil', 'a\\b.txt',
    'C:/evil.txt', 'C:\\evil.txt', '\\\\server\\share\\evil', 'a//b.txt', './a.txt',
    'a/./b.txt', 'a/\0b.txt', '', 'a/', '/a.txt',
  ]) {
    assert.equal(validateRelPath(bad), false, JSON.stringify(bad));
  }
});

test('scanLocal: a missing root is an incomplete scan, never an empty one', async (t) => {
  const missing = path.join(tmpdir(t), 'no-such-folder');
  const scan = await scanLocal(missing, new Map());
  assert.equal(scan.complete, false);
  assert.equal(scan.entries.size, 0);
  assert.ok(scan.errors.length >= 1);
});

test('scanLocal: rehashAll sees an edit that preserves size and mtime', async (t) => {
  const root = tmpdir(t);
  const abs = write(root, 'a.txt', 'hello');
  const cache = new Map();
  const first = await scanLocal(root, cache);
  const mtime = first.entries.get('a.txt').mtime;
  write(root, 'a.txt', 'HELLO'); // same size, same contents length
  fs.utimesSync(abs, new Date(mtime), new Date(mtime)); // and the same mtime back
  const cached = await scanLocal(root, cache);
  assert.equal(cached.entries.get('a.txt').hash, first.entries.get('a.txt').hash); // cache trusts metadata…
  const verified = await scanLocal(root, cache, { rehashAll: true });
  assert.notEqual(verified.entries.get('a.txt').hash, first.entries.get('a.txt').hash); // …verification does not
});

test('watch invalidation drops cache entries for the changed path and its subtree', async (t) => {
  const { engine } = await makeEngine(t);
  try {
    engine.cache.set('sub/a.txt', { size: 1, mtime: 1, hash: 'x' });
    engine.cache.set('sub/deep/b.txt', { size: 1, mtime: 1, hash: 'y' });
    engine.cache.set('other.txt', { size: 1, mtime: 1, hash: 'z' });
    engine._invalidateCacheFor('sub');
    assert.ok(!engine.cache.has('sub/a.txt'));
    assert.ok(!engine.cache.has('sub/deep/b.txt'));
    assert.ok(engine.cache.has('other.txt'));
    engine._invalidateCacheFor('other.txt');
    assert.ok(!engine.cache.has('other.txt'));
  } finally {
    engine.stop();
  }
});

test('engine: an incomplete remote scan propagates nothing and keeps the base', async (t) => {
  const localRoot = tmpdir(t);
  const remoteRoot = tmpdir(t);
  const stateFile = path.join(tmpdir(t), 's.json');
  write(localRoot, 'keep.txt', 'precious');
  const remote = new FolderRemote(remoteRoot);
  const engine = new BriefcaseSync({ root: localRoot, remote, stateFile, pollMs: 60000, debounceMs: 10 });
  await engine.start();
  await engine.reconcile();
  assert.equal(read(remoteRoot, 'keep.txt'), 'precious');
  const baseBefore = fs.readFileSync(stateFile, 'utf8');
  // The phone now reports a scan that could not read a folder — and omits keep.txt,
  // which a naive planner would read as "deleted on the phone".
  const realScan = remote.scan.bind(remote);
  remote.scan = async () => ({ entries: new Map(), complete: false, errors: ['docs: permission denied'] });
  try {
    await engine.reconcile();
    assert.equal(read(localRoot, 'keep.txt'), 'precious');
    assert.equal(engine.status().state, 'error');
    assert.match(engine.status().text, /nothing was changed/);
    assert.equal(JSON.parse(fs.readFileSync(stateFile, 'utf8')).base['keep.txt']?.hash, JSON.parse(baseBefore).base['keep.txt'].hash);
  } finally {
    remote.scan = realScan;
    engine.stop();
  }
});

test('engine: a remote manifest path that escapes the briefcase is refused', async (t) => {
  const localRoot = tmpdir(t);
  const remoteRoot = tmpdir(t);
  const engine = new BriefcaseSync({ root: localRoot, remote: new FolderRemote(remoteRoot), stateFile: path.join(tmpdir(t), 's.json'), pollMs: 60000, debounceMs: 10 });
  await engine.start();
  try {
    // A hostile/buggy phone offers a path outside the root.
    engine.remote.scan = async () => ({
      entries: new Map([['../evil.txt', { dir: false, size: 4, mtime: 1, hash: 'x' }]]),
      complete: true, errors: [],
    });
    await engine.reconcile();
    assert.equal(engine.status().state, 'error');
    assert.ok(!fs.existsSync(path.join(localRoot, '..', 'evil.txt')));
    assert.ok(!fs.existsSync(path.join(localRoot, 'evil.txt')));
  } finally {
    engine.stop();
  }
});

test('engine: a metadata-preserving phone edit is found by the periodic verify pass', async (t) => {
  const { engine, localRoot, remoteRoot } = await makeEngine(t);
  try {
    write(localRoot, 'a.txt', 'version-one');
    await engine.reconcile();
    const abs = path.join(remoteRoot, 'a.txt');
    const mtime = fs.statSync(abs).mtimeMs;
    write(remoteRoot, 'a.txt', 'version-two'); // same size
    fs.utimesSync(abs, new Date(mtime), new Date(mtime)); // same mtime: cache would miss this
    engine.lastVerifyAt = 0; // force the verify pass the 10-minute timer would run
    await engine.reconcile();
    assert.equal(read(localRoot, 'a.txt'), 'version-two');
  } finally {
    engine.stop();
  }
});

test('engine: a corrupt download is rejected and the old file stays put', async (t) => {
  const { engine, localRoot, remoteRoot } = await makeEngine(t);
  try {
    write(localRoot, 'doc.txt', 'good version');
    await engine.reconcile();
    write(remoteRoot, 'doc.txt', 'bad version!');
    const remote = engine.remote;
    const real = remote.downloadTo.bind(remote);
    remote.downloadTo = async (rel, tmp) => { fs.writeFileSync(tmp, 'short'); return { size: 5, mtime: Date.now() }; };
    try {
      await engine.reconcile();
      assert.equal(read(localRoot, 'doc.txt'), 'good version');
      assert.equal(engine.status().state, 'error');
    } finally {
      remote.downloadTo = real;
    }
    // And the next honest pass completes the update.
    await engine.reconcile();
    assert.equal(read(localRoot, 'doc.txt'), 'bad version!');
  } finally {
    engine.stop();
  }
});

test('engine: a failed conflict-preservation copy stops the overwrite', async (t) => {
  const { engine, localRoot, remoteRoot } = await makeEngine(t);
  try {
    write(localRoot, 'shared.txt', 'base');
    await engine.reconcile();
    write(localRoot, 'shared.txt', 'pc edit');
    write(remoteRoot, 'shared.txt', 'phone edit');
    const remote = engine.remote;
    const real = remote.downloadTo.bind(remote);
    let failing = true;
    remote.downloadTo = async (...args) => {
      if (failing) throw new Error('connection dropped mid-copy');
      return real(...args);
    };
    try {
      await engine.reconcile();
      // The phone original must not have been overwritten by the PC version.
      assert.equal(read(remoteRoot, 'shared.txt'), 'phone edit');
      assert.equal(read(localRoot, 'shared.txt'), 'pc edit');
    } finally {
      failing = false;
      remote.downloadTo = real;
    }
  } finally {
    engine.stop();
  }
});

// ---------------------------------------------------------------------------------------------
// Pairing persistence (issue A)
// ---------------------------------------------------------------------------------------------

test('pairing store: linked saves, session-ended keeps, unpaired clears, restart reloads', (t) => {
  const file = path.join(tmpdir(t), 'briefcase-target.json');
  const fake = { encrypt: (s) => 'enc:' + s, decrypt: (s) => s.replace(/^enc:/, '') };
  const store = new BriefcaseTargetStore({ file, ...fake });
  assert.equal(store.handleLink({ address: '192.168.1.2:8095', token: 'ABCD-EFGH' }, 'linked'), 'saved');
  // Remote control stopping / app shutdown must not erase it.
  assert.equal(store.handleLink(null, 'session-ended'), 'kept');
  assert.equal(store.handleLink(null, 'session-ended'), 'kept');
  const afterRestart = new BriefcaseTargetStore({ file, ...fake });
  assert.deepEqual(afterRestart.load(), { address: '192.168.1.2:8095', token: 'ABCD-EFGH' });
  // The token at rest is the encrypted form, never the plaintext field.
  const stored = fs.readFileSync(file, 'utf8');
  assert.ok(stored.includes('"token":"enc:ABCD-EFGH"'));
  assert.ok(!stored.includes('"token":"ABCD-EFGH"'));
  // Explicit unpair and Forget clear it for good.
  assert.equal(afterRestart.handleLink(null, 'unpaired'), 'cleared');
  assert.equal(new BriefcaseTargetStore({ file, ...fake }).load(), null);
  afterRestart.save({ address: '10.0.0.2:8095', token: 'ZZZZ-YYYY' });
  afterRestart.clear();
  assert.equal(new BriefcaseTargetStore({ file, ...fake }).load(), null);
});

test('pairing survives a simulated shutdown and the transport reconnects to the same phone', async (t) => {
  const storage = tmpdir(t);
  const phoneBriefcase = path.join(storage, ...PHONE_PREFIX.split('/'));
  write(phoneBriefcase, 'hello.txt', 'hi');
  const { server, port } = await startFakePhone(storage);
  const file = path.join(tmpdir(t), 'target.json');
  const fake = { encrypt: (s) => 'enc:' + s, decrypt: (s) => s.replace(/^enc:/, '') };
  try {
    // First session: pair, then shut down (agent stop -> 'session-ended', transport closed).
    const store1 = new BriefcaseTargetStore({ file, ...fake });
    const tr1 = new WsBriefcaseTransport();
    const p1 = connectOnceWith(tr1);
    tr1.setTarget(`127.0.0.1:${port}`, 'TEST-CODE');
    await p1;
    assert.equal(store1.handleLink({ address: `127.0.0.1:${port}`, token: 'TEST-CODE' }, 'linked'), 'saved');
    assert.equal(store1.handleLink(null, 'session-ended'), 'kept'); // what agent.stop() now sends
    tr1.close();
    // Second session: a fresh store + transport restore the saved target and reconnect.
    const store2 = new BriefcaseTargetStore({ file, ...fake });
    const saved = store2.load();
    assert.deepEqual(saved, { address: `127.0.0.1:${port}`, token: 'TEST-CODE' });
    const tr2 = new WsBriefcaseTransport();
    const p2 = connectOnceWith(tr2);
    tr2.setTarget(saved.address, saved.token);
    await p2;
    const scan = await tr2.scan();
    assert.ok(scan.entries.has('hello.txt'));
    tr2.close();
  } finally {
    server.close();
  }
  function connectOnceWith(tr) {
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => reject(new Error('never connected')), 10000);
      tr.bind({ onConnect: () => { clearTimeout(timer); resolve(); } });
    });
  }
});

// ---------------------------------------------------------------------------------------------
// My Briefcase desktop shortcut + startup settings
// ---------------------------------------------------------------------------------------------

/** Fake .lnk store: the file is JSON, readLink parses it back like the real COM reader. */
function fakeLinks() {
  const written = [];
  return {
    written,
    writeLink(p, operation, options) {
      written.push({ p, operation, options });
      fs.writeFileSync(p, JSON.stringify(options));
      return true;
    },
    readLink(p) {
      const o = JSON.parse(fs.readFileSync(p, 'utf8'));
      return { target: o.target, args: o.args, description: o.description, appUserModelId: o.appUserModelId, icon: o.icon };
    },
  };
}

function makeSuitcase(t, extra = {}) {
  const desktopDir = tmpdir(t);
  const folderDir = tmpdir(t);
  write(folderDir, 'precious.txt', 'do not delete');
  const links = fakeLinks();
  const loginCalls = [];
  const mgr = new SuitcaseManager({
    settingsFile: path.join(tmpdir(t), 'suitcase-settings.json'),
    desktopDir,
    folderDir,
    iconPath: path.join(folderDir, 'suitcase.ico'),
    explorerPath: 'C:\\Windows\\explorer.exe',
    writeLink: links.writeLink,
    readLink: links.readLink,
    setLoginItem: (on) => loginCalls.push(on),
    ...extra,
  });
  return { mgr, desktopDir, folderDir, links, loginCalls };
}

test('suitcase: first launch creates the shortcut; relaunch updates ours in place', (t) => {
  const { mgr, desktopDir, folderDir, links } = makeSuitcase(t);
  const st = mgr.ensureOnLaunch();
  assert.equal(st.shortcutState, 'owned');
  assert.equal(st.shortcutEnabled, true);
  const lnk = path.join(desktopDir, 'My Suitcase.lnk');
  assert.ok(fs.existsSync(lnk));
  const w = links.written.at(-1);
  assert.equal(w.options.target, 'C:\\Windows\\explorer.exe');
  assert.equal(w.options.args, `"${folderDir}"`);
  assert.match(w.options.description, new RegExp(OWNER_MARKER));
  // A second launch refreshes our own shortcut (icon/target), never duplicates.
  mgr.ensureOnLaunch();
  assert.equal(fs.readdirSync(desktopDir).filter((f) => f.endsWith('.lnk')).length, 1);
});

test('suitcase: a foreign My Suitcase.lnk is never overwritten or removed', (t) => {
  const { mgr, desktopDir } = makeSuitcase(t);
  const lnk = path.join(desktopDir, 'My Suitcase.lnk');
  fs.writeFileSync(lnk, 'someone elses shortcut');
  assert.equal(mgr.create().state, 'conflict');
  assert.equal(fs.readFileSync(lnk, 'utf8'), 'someone elses shortcut');
  assert.equal(mgr.remove().ok, false);
  assert.equal(fs.readFileSync(lnk, 'utf8'), 'someone elses shortcut');
  // The safe way out: the alternate name.
  const alt = mgr.createAlternate();
  assert.equal(alt.ok, true);
  assert.ok(fs.existsSync(path.join(desktopDir, 'My Suitcase (Win95).lnk')));
  assert.equal(mgr.status().shortcutName, 'My Suitcase (Win95)');
});

test('suitcase: removing the shortcut leaves every file in the folder alone', (t) => {
  const { mgr, desktopDir, folderDir } = makeSuitcase(t);
  mgr.create();
  const gone = mgr.remove();
  assert.equal(gone.state, 'removed');
  assert.ok(!fs.existsSync(path.join(desktopDir, 'My Suitcase.lnk')));
  assert.equal(read(folderDir, 'precious.txt'), 'do not delete');
  assert.equal(mgr.remove().state, 'missing'); // safe to call again
});

test('suitcase: removal persists across restarts; re-enable recreates', (t) => {
  const { mgr, desktopDir } = makeSuitcase(t);
  mgr.create();
  mgr.remove();
  assert.equal(mgr.settings.shortcutEnabled, false);
  const again = new SuitcaseManager({
    settingsFile: mgr.settingsFile, desktopDir, folderDir: mgr.folderDir, iconPath: mgr.iconPath,
    writeLink: mgr.writeLink, readLink: mgr.readLink, setLoginItem: mgr.setLoginItem,
  });
  assert.equal(again.settings.shortcutEnabled, false);
  again.ensureOnLaunch();
  assert.ok(!fs.existsSync(path.join(desktopDir, 'My Suitcase.lnk')), 'not recreated after restart');
  again.setShortcutEnabled(true);
  assert.ok(fs.existsSync(path.join(desktopDir, 'My Suitcase.lnk')), 're-enable recreates');
});

test('suitcase: a deleted shortcut is recreated on launch; disabling creation persists', (t) => {
  const { mgr, desktopDir } = makeSuitcase(t);
  mgr.create();
  fs.rmSync(path.join(desktopDir, 'My Suitcase.lnk'));
  mgr.ensureOnLaunch();
  assert.ok(fs.existsSync(path.join(desktopDir, 'My Suitcase.lnk')), 'recreated after external deletion');
  mgr.setShortcutEnabled(false);
  fs.rmSync(path.join(desktopDir, 'My Suitcase.lnk'));
  const st = mgr.ensureOnLaunch();
  assert.equal(st.shortcutState, 'disabled');
  assert.ok(!fs.existsSync(path.join(desktopDir, 'My Suitcase.lnk')));
  // Settings survive a restart of the manager (new instance, same file).
  const again = new SuitcaseManager({
    settingsFile: mgr.settingsFile, desktopDir, folderDir: mgr.folderDir, iconPath: mgr.iconPath,
    writeLink: mgr.writeLink, readLink: mgr.readLink, setLoginItem: mgr.setLoginItem,
  });
  assert.equal(again.settings.shortcutEnabled, false);
  assert.equal(again.settings.startupEnabled, true);
});

test('suitcase: a legacy owned My Briefcase shortcut migrates to My Suitcase', (t) => {
  const { mgr, desktopDir, folderDir } = makeSuitcase(t);
  // Simulate a 0.5.2/0.5.3 desktop: our owned "My Briefcase" shortcut + settings naming it.
  mgr.writeLink(path.join(desktopDir, 'My Briefcase.lnk'), 'create', {
    target: 'C:\\Windows\\explorer.exe', args: `"${folderDir}"`,
    description: `My Briefcase — opens ${folderDir} (${OWNER_MARKER})`, icon: 'x.ico', appUserModelId: 'dev.win95.launcher.bridge.suitcase',
  });
  fs.writeFileSync(mgr.settingsFile, JSON.stringify({ shortcutEnabled: true, shortcutName: 'My Briefcase', startupEnabled: true }));
  const migrated = new SuitcaseManager({
    settingsFile: mgr.settingsFile, desktopDir, folderDir, iconPath: mgr.iconPath,
    writeLink: mgr.writeLink, readLink: mgr.readLink, setLoginItem: mgr.setLoginItem,
  });
  assert.equal(migrated.settings.shortcutName, 'My Suitcase');
  const st = migrated.ensureOnLaunch();
  assert.equal(st.shortcutState, 'owned');
  assert.ok(fs.existsSync(path.join(desktopDir, 'My Suitcase.lnk')), 'new-name shortcut created');
  assert.ok(!fs.existsSync(path.join(desktopDir, 'My Briefcase.lnk')), 'legacy shortcut moved, not duplicated');
  assert.equal(read(folderDir, 'precious.txt'), 'do not delete');
});

test('suitcase: startup setting drives the login item (background arg for tray-only launch)', (t) => {
  const { mgr, loginCalls } = makeSuitcase(t);
  mgr.applyLoginItem();
  assert.deepEqual(loginCalls, [true]); // enabled by default
  mgr.setStartupEnabled(false);
  assert.deepEqual(loginCalls, [true, false]);
  mgr.setStartupEnabled(true);
  assert.deepEqual(loginCalls, [true, false, true]);
  assert.equal(BACKGROUND_ARG, '--background');
});

// ---------------------------------------------------------------------------------------------
// Audit regressions: editor welcome, identity-scoped base, type replacements, recovery
// ---------------------------------------------------------------------------------------------

test('web editor: welcome reaches the editor screen (regression: orphaned code after break)', () => {
  const src = fs.readFileSync(path.join(__dirname, '..', '..', 'web', 'app.js'), 'utf8');
  const welcomeAt = src.indexOf("case 'welcome'");
  const editorAt = src.indexOf("show('editor')", welcomeAt);
  const changedAt = src.indexOf("case 'briefcase.changed'", welcomeAt);
  assert.ok(welcomeAt >= 0 && editorAt > welcomeAt && changedAt > editorAt,
    'show(editor) must live inside the welcome case, before briefcase.changed');
  assert.ok(!src.includes('briefcaseTargetOff'), 'editor disconnect must not erase the saved briefcase pairing');
});

test('validateRelPath rejects Windows-reserved and trailing-dot/space segment names', () => {
  for (const bad of ['CON', 'con.txt', 'NUL', 'COM1.txt', 'a.txt ', 'dir./a.txt', 'a<b.txt', 'a|b.txt', 'x'.repeat(256)]) {
    assert.equal(validateRelPath(bad), false, bad);
  }
  assert.equal(validateRelPath('a..b.txt'), true);
  assert.equal(validateRelPath('my file.txt'), true);
});

test('engine: switching phone identity resets the base; same phone new address keeps it', async (t) => {
  const localRoot = tmpdir(t);
  const remoteRoot = tmpdir(t);
  const engine = new BriefcaseSync({ root: localRoot, remote: new FolderRemote(remoteRoot), stateFile: path.join(tmpdir(t), 's.json'), pollMs: 60000, debounceMs: 10 });
  engine.setTarget('192.168.1.2:8095', 'TOKEN-A');
  write(localRoot, 'a.txt', 'from A');
  await engine.start();
  await engine.reconcile();
  assert.equal(read(remoteRoot, 'a.txt'), 'from A');
  // Same token, new IP (DHCP): base kept.
  engine.setTarget('192.168.1.99:8095', 'TOKEN-A');
  assert.ok(engine.base.has('a.txt'));
  // Different phone: base must reset so A's files are not read as deleted on B.
  engine.setTarget('192.168.1.3:8095', 'TOKEN-B');
  assert.equal(engine.base.size, 0);
  engine.stop();
});

test('plan: an edit under a folder replaced by a file is preserved as a conflict copy', () => {
  const base = mapOf({ 'docs': dir(), 'docs/a.txt': file('old') });
  const local = mapOf({ 'docs': dir(), 'docs/a.txt': file('edited') });
  const remote = mapOf({ 'docs': file('phonefile') }); // phone replaced the folder with a file
  const plan = planSync(base, local, remote, { now: NOW });
  const cp = 'docs (conflict phone 20260102-030405)/a.txt';
  assert.equal(plan.nextBase.get('docs').hash, 'phonefile');
  assert.equal(plan.nextBase.get(cp).hash, 'edited');
  assert.ok(plan.conflicts.some((c) => c.conflictPath === cp));
});

/** A remote with the real phone's strict semantics (the folder fake is too forgiving),
 *  including expected-state validation: a stale destination is refused STALE. */
class StrictPhoneRemote extends FolderRemote {
  _mustDir(rel) {
    const abs = this._abs(rel);
    if (!fs.existsSync(abs) || !fs.statSync(abs).isDirectory()) throw new Error('The folder no longer exists.');
  }
  _validateExpect(rel, expect) {
    if (!expect) throw new Error('STALE: missing expected state');
    const abs = this._abs(rel);
    if (expect.kind === 'absent') {
      if (fs.existsSync(abs)) throw new Error(`STALE: ${rel} appeared`);
      return;
    }
    if (expect.kind === 'file') {
      if (!fs.existsSync(abs) || !fs.statSync(abs).isFile()) throw new Error(`STALE: ${rel} changed`);
      const hash = crypto.createHash('sha256').update(fs.readFileSync(abs)).digest('hex');
      if (hash !== expect.hash || fs.statSync(abs).size !== expect.size) throw new Error(`STALE: ${rel} changed`);
    }
    // dir expectations are exercised through the planner fingerprint tests instead
  }
  async mkdir(rel) {
    const abs = this._abs(rel);
    if (fs.existsSync(abs)) throw new Error(`${path.basename(abs)} already exists.`);
    fs.mkdirSync(abs, { recursive: true });
  }
  async uploadFrom(rel, src, _progress, _expectedHash, expectDest) {
    const abs = this._abs(rel);
    this._validateExpect(rel, expectDest);
    this._mustDir(path.posix.dirname(rel) === '.' ? '' : path.posix.dirname(rel));
    if (fs.existsSync(abs) && fs.statSync(abs).isDirectory()) {
      if (!expectDest || expectDest.kind !== 'dir') throw new Error(`${path.basename(abs)} is a folder.`);
      fs.rmSync(abs, { recursive: true }); // validated subtree replacement, like the real commit
    }
    fs.mkdirSync(path.dirname(abs), { recursive: true });
    fs.copyFileSync(src, abs);
  }
  async delete(rel, expect) {
    if (!fs.existsSync(this._abs(rel)) && expect && expect.kind !== 'absent') {
      if (!expect) throw new Error('STALE: missing expected state');
      return super.delete(rel); // already gone: deletion goal satisfied
    }
    this._validateExpect(rel, expect);
    return super.delete(rel);
  }
  async downloadTo(rel, tmp) {
    const abs = this._abs(rel);
    if (!fs.existsSync(abs) || fs.statSync(abs).isDirectory()) throw new Error('That file no longer exists.');
    return super.downloadTo(rel, tmp);
  }
}

async function makeStrictEngine(t) {
  const localRoot = tmpdir(t);
  const remoteRoot = tmpdir(t);
  const engine = new BriefcaseSync({ root: localRoot, remote: new StrictPhoneRemote(remoteRoot), stateFile: path.join(tmpdir(t), 's.json'), pollMs: 60000, debounceMs: 10 });
  await engine.start();
  await engine.reconcile();
  return { engine, localRoot, remoteRoot };
}

test('engine: folder→file and file→folder replacements converge on a strict phone', async (t) => {
  const { engine, localRoot, remoteRoot } = await makeStrictEngine(t);
  const opLog = [];
  const realExec = engine._exec.bind(engine);
  engine._exec = async (op) => {
    try { const r = await realExec(op); opLog.push(`${op.kind}:${op.side}:${op.path} ok`); return r; }
    catch (e) { opLog.push(`${op.kind}:${op.side}:${op.path} ERR ${e.message}`); throw e; }
  };
  try {
    write(localRoot, 'thing/inner.txt', 'inner');
    await engine.reconcile();
    assert.equal(read(remoteRoot, 'thing/inner.txt'), 'inner',
      `leg1 status=${engine.status().state}: ${engine.status().text}`);
    // PC replaces the folder with a file of the same name.
    fs.rmSync(path.join(localRoot, 'thing'), { recursive: true });
    write(localRoot, 'thing', 'now a file');
    await engine.reconcile();
    assert.equal(read(remoteRoot, 'thing'), 'now a file',
      `leg2 status=${engine.status().state}: ${engine.status().text} lastError=${engine.lastError} base=${JSON.stringify([...engine.base.entries()])}`);
    // And back: file becomes a folder with a child.
    fs.rmSync(path.join(localRoot, 'thing'));
    write(localRoot, 'thing/child.txt', 'child');
    await engine.reconcile();
    let got;
    try {
      got = read(remoteRoot, 'thing/child.txt');
    } catch (e) {
      assert.fail(`${e.message} | status=${engine.status().state}: ${engine.status().text} lastError=${engine.lastError} remote=${fs.readdirSync(remoteRoot).join(',')} ops=${opLog.join(' | ')}`);
    }
    assert.equal(got, 'child');
    assert.ok(fs.statSync(path.join(remoteRoot, 'thing')).isDirectory());
  } finally {
    engine.stop();
  }
});

// ---------------------------------------------------------------------------------------------
// Conditional operations (v0.5.4): destination changed after scan must win
// ---------------------------------------------------------------------------------------------

const sha256 = (s) => crypto.createHash('sha256').update(s).digest('hex');
const stateBaseHash = (stateFile, rel) => JSON.parse(fs.readFileSync(stateFile, 'utf8')).base[rel]?.hash;

test('plan: destructive ops carry expected destination state', () => {
  const base = mapOf({ 'a.txt': file('ha'), 'gone.txt': file('hg') });
  const local = mapOf({ 'a.txt': file('ha2'), 'gone.txt': file('hg') });
  const remote = mapOf({ 'a.txt': file('ha') });
  const plan = planSync(base, local, remote, { now: NOW });
  const write = plan.ops.find((o) => o.kind === 'write' && o.side === 'remote' && o.path === 'a.txt');
  assert.deepEqual({ kind: write.expectDest.kind, hash: write.expectDest.hash }, { kind: 'file', hash: 'ha' });
  const del = plan.ops.find((o) => o.kind === 'delete' && o.path === 'gone.txt');
  assert.equal(del.expect.kind, 'file');
  assert.equal(del.expect.hash, 'hg');
  const fresh = planSync(mapOf({}), mapOf({ 'n.txt': file('hn') }), mapOf({}), { now: NOW });
  assert.equal(fresh.ops.find((o) => o.kind === 'write').expectDest.kind, 'absent');
  const ren = planSync(mapOf({ 'old.txt': file('hr') }), mapOf({ 'new.txt': file('hr') }), mapOf({ 'old.txt': file('hr') }), { now: NOW });
  const rop = ren.ops.find((o) => o.kind === 'rename');
  assert.equal(rop.expectSrc.kind, 'file');
  assert.equal(rop.expectSrc.hash, 'hr');
});

/**
 * No passes but the ones the test runs. One that start() or the folder watcher had set going would be
 * queued behind the test's own, and have the race sorted out before the test can look at it.
 * Edits then need another length: one of the same size in the same clock tick is only found by the
 * watcher or the regular full check, which these tests don't wait for.
 */
function onlyMyPasses(engine) {
  clearTimeout(engine.debounceTimer);
  engine.schedule = () => {};
}

test('race: PC destination edited after scan is not overwritten; rescan then conflicts safely', async (t) => {
  const { engine, localRoot, remoteRoot, stateFile } = await makeEngine(t);
  onlyMyPasses(engine);
  try {
    write(localRoot, 'doc.txt', 'version-1');
    await engine.reconcile();
    write(remoteRoot, 'doc.txt', 'version-2, longer');
    const remote = engine.remote;
    const real = remote.downloadTo.bind(remote);
    remote.downloadTo = async (rel, tmp, ...rest) => {
      write(localRoot, 'doc.txt', 'sneaky local edit'); // lands after scan, before commit
      return real(rel, tmp, ...rest);
    };
    await engine.reconcile();
    assert.match(engine.status().text, /STALE|changed while syncing/);
    assert.equal(read(localRoot, 'doc.txt'), 'sneaky local edit'); // newer content preserved
    assert.equal(stateBaseHash(stateFile, 'doc.txt'), sha256('version-1')); // baseline not advanced
    remote.downloadTo = real;
    await engine.reconcile(); // rescan: both changed → conflict, neither version lost
    assert.equal(read(localRoot, 'doc.txt'), 'sneaky local edit');
    const conflict = fs.readdirSync(localRoot).find((n) => n.includes('(conflict phone'));
    assert.ok(conflict, 'conflict copy exists');
    assert.equal(read(localRoot, conflict), 'version-2, longer');
    assert.equal(read(remoteRoot, conflict), 'version-2, longer');
  } finally {
    engine.stop();
  }
});

test('race: PC destination edited after scan is not deleted; rescan resurrects it', async (t) => {
  const { engine, localRoot, remoteRoot, stateFile } = await makeEngine(t);
  onlyMyPasses(engine);
  try {
    write(localRoot, 'victim.txt', 'original');
    await engine.reconcile();
    fs.rmSync(path.join(remoteRoot, 'victim.txt')); // phone deletes it
    const remote = engine.remote;
    const realScan = remote.scan.bind(remote);
    remote.scan = async (...args) => {
      const scanned = await realScan(...args);
      write(localRoot, 'victim.txt', 'newer local edit'); // after scan, before delete executes
      return scanned;
    };
    await engine.reconcile();
    assert.equal(read(localRoot, 'victim.txt'), 'newer local edit');
    assert.equal(stateBaseHash(stateFile, 'victim.txt'), sha256('original'));
    remote.scan = realScan;
    await engine.reconcile(); // delete-vs-edit now resolves as resurrection
    assert.equal(read(remoteRoot, 'victim.txt'), 'newer local edit');
  } finally {
    engine.stop();
  }
});

test('race: phone destination edited after scan is not overwritten (strict phone validates)', async (t) => {
  const localRoot = tmpdir(t);
  const remoteRoot = tmpdir(t);
  const stateFile = path.join(tmpdir(t), 's.json');
  const remote = new StrictPhoneRemote(remoteRoot);
  const engine = new BriefcaseSync({ root: localRoot, remote, stateFile, pollMs: 60000, debounceMs: 10 });
  await engine.start();
  onlyMyPasses(engine);
  try {
    write(localRoot, 'doc.txt', 'version-1');
    await engine.reconcile();
    write(localRoot, 'doc.txt', 'version-2, longer');
    const realUpload = remote.uploadFrom.bind(remote);
    remote.uploadFrom = async (rel, src, ...rest) => {
      write(remoteRoot, 'doc.txt', 'phone sneaky edit'); // after scan, before commit validation
      return realUpload(rel, src, ...rest);
    };
    await engine.reconcile();
    assert.match(engine.status().text, /STALE/);
    assert.equal(read(remoteRoot, 'doc.txt'), 'phone sneaky edit');
    assert.equal(stateBaseHash(stateFile, 'doc.txt'), sha256('version-1'));
    remote.uploadFrom = realUpload;
    await engine.reconcile(); // both changed → conflict copies preserve both
    assert.equal(read(localRoot, 'doc.txt'), 'version-2, longer');
    const conflict = fs.readdirSync(localRoot).find((n) => n.includes('(conflict phone'));
    assert.ok(conflict);
    assert.equal(read(localRoot, conflict), 'phone sneaky edit');
  } finally {
    engine.stop();
  }
});

test('race: phone destination edited after scan is not deleted (strict phone validates)', async (t) => {
  const localRoot = tmpdir(t);
  const remoteRoot = tmpdir(t);
  const stateFile = path.join(tmpdir(t), 's.json');
  const remote = new StrictPhoneRemote(remoteRoot);
  const engine = new BriefcaseSync({ root: localRoot, remote, stateFile, pollMs: 60000, debounceMs: 10 });
  await engine.start();
  onlyMyPasses(engine);
  try {
    write(localRoot, 'victim.txt', 'original');
    await engine.reconcile();
    fs.rmSync(path.join(localRoot, 'victim.txt')); // PC deletes it
    const realScan = remote.scan.bind(remote);
    remote.scan = async (...args) => {
      const scanned = await realScan(...args);
      write(remoteRoot, 'victim.txt', 'newer phone edit'); // after scan, before delete executes
      return scanned;
    };
    await engine.reconcile();
    assert.equal(read(remoteRoot, 'victim.txt'), 'newer phone edit');
    assert.equal(stateBaseHash(stateFile, 'victim.txt'), sha256('original'));
    remote.scan = realScan;
    await engine.reconcile();
    assert.equal(read(localRoot, 'victim.txt'), 'newer phone edit'); // resurrected from the newer phone copy
  } finally {
    engine.stop();
  }
});

test('race: destination changing type after scan is refused and preserved', async (t) => {
  const { engine, localRoot, remoteRoot } = await makeEngine(t);
  onlyMyPasses(engine);
  try {
    write(localRoot, 'doc.txt', 'version-1');
    await engine.reconcile();
    write(remoteRoot, 'doc.txt', 'version-2, longer');
    const remote = engine.remote;
    const real = remote.downloadTo.bind(remote);
    remote.downloadTo = async (rel, tmp, ...rest) => {
      fs.rmSync(path.join(localRoot, 'doc.txt'));
      write(localRoot, 'doc.txt/inner.txt', 'inside a folder now');
      return real(rel, tmp, ...rest);
    };
    await engine.reconcile();
    assert.match(engine.status().text, /STALE/);
    assert.ok(fs.statSync(path.join(localRoot, 'doc.txt')).isDirectory());
    assert.equal(read(localRoot, 'doc.txt/inner.txt'), 'inside a folder now');
  } finally {
    engine.stop();
  }
});

test('race: rename with a stale source expectation is refused', async (t) => {
  const { engine, localRoot } = await makeEngine(t);
  try {
    write(localRoot, 'a.txt', 'hello');
    await assert.rejects(
      engine._exec({
        kind: 'rename', side: 'local', from: 'a.txt', to: 'b.txt',
        expectSrc: { kind: 'file', hash: sha256('something else'), size: 5, mtime: 0 },
      }),
      /STALE/,
    );
    assert.equal(read(localRoot, 'a.txt'), 'hello');
    assert.ok(!fs.existsSync(path.join(localRoot, 'b.txt')));
  } finally {
    engine.stop();
  }
});

test('race: directory contents changed after scan fail fingerprint validation', async (t) => {
  const { engine, localRoot } = await makeEngine(t);
  try {
    write(localRoot, 'thing/inner.txt', 'inner');
    const scan = await scanLocal(localRoot, new Map());
    const expect = { kind: 'dir', fingerprint: fingerprintFromScan(scan.entries, 'thing') };
    await engine._validateLocalDest('thing', expect, engine._abs('thing')); // unchanged: passes
    write(localRoot, 'thing/inner.txt', 'tampered');
    await assert.rejects(engine._validateLocalDest('thing', expect, engine._abs('thing')), /STALE/);
    assert.equal(read(localRoot, 'thing/inner.txt'), 'tampered');
  } finally {
    engine.stop();
  }
});

test('engine: startup recovery restores a stranded commit backup and sweeps stale temps', async (t) => {
  const localRoot = tmpdir(t);
  const remoteRoot = tmpdir(t);
  write(localRoot, 'a.txt.win95-bc-backup', 'previous version');
  write(localRoot, '.win95-bc-deadbeef.part', 'half a download');
  const engine = new BriefcaseSync({ root: localRoot, remote: new FolderRemote(remoteRoot), stateFile: path.join(tmpdir(t), 's.json'), pollMs: 60000, debounceMs: 10 });
  await engine.start();
  try {
    assert.equal(read(localRoot, 'a.txt'), 'previous version');
    assert.ok(!fs.existsSync(path.join(localRoot, '.win95-bc-deadbeef.part')));
  } finally {
    engine.stop();
  }
});

// ---------------------------------------------------------------------------------------------
// Progress, cancelling and Update All
// ---------------------------------------------------------------------------------------------

/** A phone folder that copies in chunks and hears the reports; [onChunk] runs after each one. */
class ReportingRemote extends StrictPhoneRemote {
  constructor(root) { super(root); this.reports = []; this.onChunk = () => {}; }
  report(m) { this.reports.push(m); }
  _chunks(size, onProgress) {
    for (let done = Math.min(4, size); ; done = Math.min(done + 4, size)) {
      this.onChunk(done);
      onProgress(done, size);
      if (done >= size) return;
    }
  }
  async downloadTo(rel, tmp, onProgress = () => {}) {
    const got = await super.downloadTo(rel, tmp);
    this._chunks(got.size, onProgress);
    return got;
  }
  async uploadFrom(rel, src, onProgress = () => {}, ...rest) {
    const size = fs.statSync(src).size;
    if (size > 4) this._chunks(size - 4, (done) => onProgress(done, size));
    const reply = await super.uploadFrom(rel, src, () => {}, ...rest);
    onProgress(size, size);
    return reply;
  }
  get phases() { return this.reports.map((r) => r.phase).filter((p, i, a) => p !== a[i - 1]); }
}

function reporting(t) {
  const pc = tmpdir(t);
  const phone = tmpdir(t);
  const remote = new ReportingRemote(phone);
  const stateFile = path.join(tmpdir(t), 'state.json');
  const engine = new BriefcaseSync({ root: pc, remote, stateFile });
  return { pc, phone, remote, engine, stateFile };
}

test('progress: totals come from the plan, never go back or over, and end with done', async (t) => {
  const { pc, phone, remote, engine } = reporting(t);
  write(pc, 'a.txt', 'x'.repeat(100));
  write(pc, 'empty.txt', '');
  write(phone, 'sub/b.txt', 'y'.repeat(50));
  engine._report = function (phase, o = {}) { BriefcaseSync.prototype._report.call(this, phase, { ...o, now: true }); };
  await engine.reconcile();
  const { reports } = remote;
  assert.equal(new Set(reports.map((r) => r.id)).size, 1);
  assert.equal(remote.phases.at(-1), 'done');
  const last = reports.at(-1);
  assert.deepEqual([last.bytes, last.totalBytes, last.files, last.totalFiles], [150, 150, 3, 3]);
  for (let i = 1; i < reports.length; i++) {
    assert.ok(reports[i].bytes >= reports[i - 1].bytes && reports[i].bytes <= 150);
    assert.ok(reports[i].files >= reports[i - 1].files);
  }
  assert.deepEqual(new Set(reports.filter((r) => r.name.endsWith('b.txt') && r.phase === 'copy').map((r) => r.to)), new Set(['pc']));
  assert.ok(reports.some((r) => r.phase === 'verify'));
});

test('progress: a check that finds nothing says nothing, unless it was asked for', async (t) => {
  const { pc, remote, engine } = reporting(t);
  write(pc, 'a.txt', 'hello');
  await engine.reconcile();
  remote.reports.length = 0;
  await engine.reconcile();
  assert.deepEqual(remote.reports, []);
  engine.syncNow();
  await engine.reconcile();
  assert.deepEqual(remote.phases, ['scan', 'done']);
});

test('progress: reports are held back while bytes stream, and a failing report harms nothing', async (t) => {
  const { pc, phone, remote, engine } = reporting(t);
  write(pc, 'a.txt', 'x'.repeat(40000));
  await engine.reconcile();
  assert.ok(remote.reports.length < 60, `${remote.reports.length} reports for 10000 chunks`);
  write(pc, 'b.txt', 'b');
  remote.report = () => { throw new Error('gone'); };
  await engine.reconcile();
  assert.equal(read(phone, 'b.txt'), 'b');
  assert.equal(engine.state, 'synced');
});

for (const side of ['upload', 'download']) {
  test(`cancel during ${side}: no half file, old version and base kept, paused until asked`, async (t) => {
    const { pc, phone, remote, engine, stateFile } = reporting(t);
    write(pc, 'a.txt', 'first');
    await engine.reconcile();
    const base = JSON.stringify([...engine.base]);
    const [from, to] = side === 'upload' ? [pc, phone] : [phone, pc];
    write(from, 'a.txt', 'second, and longer');
    remote.onChunk = (done) => { if (done >= 8) engine.cancel(engine.pass.id); };
    remote.reports.length = 0;
    await engine.reconcile();
    assert.equal(read(to, 'a.txt'), 'first');
    assert.equal(remote.phases.at(-1), 'cancelled');
    assert.equal(engine.state, 'paused');
    assert.equal(JSON.stringify([...engine.base]), base);
    assert.equal(JSON.parse(fs.readFileSync(stateFile, 'utf8')).base['a.txt'].size, 5);
    assert.deepEqual([...fs.readdirSync(pc), ...fs.readdirSync(phone)], ['a.txt', 'a.txt'], 'nothing left behind');

    remote.onChunk = () => {};
    await engine.reconcile(); // the 20-second check, or the phone coming back
    assert.equal(read(to, 'a.txt'), 'first');
    assert.equal(remote.reports.at(-1).phase, 'paused');

    engine.syncNow();
    await engine.reconcile();
    assert.equal(read(to, 'a.txt'), 'second, and longer');
    assert.equal(engine.state, 'synced');
    assert.deepEqual(engine.conflicts, []);
  });
}

test('cancel between files keeps what is done, deletes nothing, and the next sync finishes it', async (t) => {
  const { pc, phone, remote, engine } = reporting(t);
  for (const n of ['a', 'b', 'gone']) write(pc, `${n}.txt`, n);
  await engine.reconcile();
  write(pc, 'a.txt', 'new a');
  write(pc, 'b.txt', 'new b');
  fs.rmSync(path.join(pc, 'gone.txt'));
  const upload = remote.uploadFrom;
  remote.uploadFrom = async function (...args) { const r = await upload.apply(this, args); engine.cancel(); return r; };
  await engine.reconcile();
  assert.deepEqual([read(phone, 'a.txt'), read(phone, 'b.txt'), read(phone, 'gone.txt')], ['new a', 'b', 'gone']);
  remote.uploadFrom = upload;
  engine.syncNow();
  await engine.reconcile();
  assert.deepEqual([read(phone, 'a.txt'), read(phone, 'b.txt')], ['new a', 'new b']);
  assert.equal(fs.existsSync(path.join(phone, 'gone.txt')), false);
  assert.deepEqual(engine.conflicts, []);
  assert.equal(read(pc, 'a.txt'), 'new a');
});

test('cancel: a capitals-only rename with an edit survives being stopped halfway', async (t) => {
  const { pc, phone, remote, engine } = reporting(t);
  write(pc, 'notes.txt', 'one');
  await engine.reconcile();
  fs.renameSync(path.join(pc, 'notes.txt'), path.join(pc, 'Notes.txt'));
  write(pc, 'Notes.txt', 'one, edited since');
  remote.onChunk = () => engine.cancel();
  await engine.reconcile();
  assert.equal(engine.state, 'paused');
  remote.onChunk = () => {};
  engine.syncNow();
  await engine.reconcile();
  // The rename had arrived and the edit had not: as after a lost connection, the phone's old text may
  // stay beside it as a conflict copy, but the newest text is in place and both sides are the same.
  assert.deepEqual(fs.readdirSync(pc).sort(), fs.readdirSync(phone).sort());
  for (const root of [pc, phone]) {
    assert.ok(!fs.readdirSync(root).includes('notes.txt'));
    assert.equal(read(root, 'Notes.txt'), 'one, edited since');
    for (const extra of fs.readdirSync(root).filter((n) => n !== 'Notes.txt')) assert.equal(read(root, extra), 'one');
  }
});

test('cancel before an asked-for sync has begun is answered, and it does not begin', async (t) => {
  const { pc, phone, remote, engine } = reporting(t);
  write(pc, 'a.txt', 'hello');
  engine.syncNow();
  clearTimeout(engine.debounceTimer);
  assert.equal(engine.cancel(''), true);
  assert.equal(remote.reports.at(-1).phase, 'cancelled');
  await engine.reconcile();
  assert.deepEqual(fs.readdirSync(phone), []);
});

test('cancel for another pass, or with none going on, does nothing', async (t) => {
  const { pc, phone, remote, engine } = reporting(t);
  assert.equal(engine.cancel(), false);
  write(pc, 'a.txt', 'hello there');
  remote.onChunk = () => assert.equal(engine.cancel('some other pass'), false);
  await engine.reconcile();
  assert.equal(read(phone, 'a.txt'), 'hello there');
  assert.equal(engine.paused, false);
});

test('a connection that breaks halfway fails the pass, and the next one finishes it', async (t) => {
  const { pc, phone, remote, engine } = reporting(t);
  write(phone, 'a.txt', 'from the phone, in pieces');
  remote.onChunk = (done) => { if (done >= 8) throw new Error('The connection to the phone was lost.'); };
  await engine.reconcile();
  assert.equal(remote.phases.at(-1), 'failed');
  assert.equal(engine.base.size, 0);
  assert.deepEqual(fs.readdirSync(pc), []);
  remote.onChunk = () => {};
  await engine.reconcile(); // not cancelled, so it goes on by itself
  assert.equal(read(pc, 'a.txt'), 'from the phone, in pieces');
});

test('transport: says it reports, and passes on Update All and cancel', async (t) => {
  const wss = new WebSocketServer({ port: 0 });
  t.after(() => wss.close());
  const heard = [];
  wss.on('connection', (ws) => ws.on('message', (d) => {
    const m = JSON.parse(d.toString());
    heard.push(m);
    if (m.type === 'hello') {
      ws.send('{"type":"welcome"}');
      ws.send('{"type":"briefcase.changed"}');
      ws.send('{"type":"briefcase.changed","user":true}');
      ws.send('{"type":"briefcase.cancel","id":"p1"}');
    }
  }));
  const transport = new WsBriefcaseTransport();
  t.after(() => transport.close());
  const got = [];
  await new Promise((resolve) => {
    transport.bind({ onChanged: () => got.push('changed'), onSyncNow: () => got.push('now'), onCancel: (id) => { got.push(id); resolve(); } });
    transport.setTarget(`127.0.0.1:${wss.address().port}`, 'T');
  });
  assert.deepEqual(got, ['changed', 'now', 'p1']);
  transport.report({ phase: 'copy', id: 'p1' });
  while (heard.length < 2) await new Promise((r) => setTimeout(r, 10));
  assert.equal(heard[0].progress, true);
  assert.deepEqual(heard[1], { phase: 'copy', id: 'p1', type: 'briefcase.progress' });
});
