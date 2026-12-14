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

const { scanLocal, planSync } = require('../briefcase/manifest');
const { BriefcaseSync } = require('../briefcase/sync');
const { WsBriefcaseTransport, PHONE_PREFIX } = require('../briefcase/transport');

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
  async scan() { return (await scanLocal(this.root, this.cache)).entries; }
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
            reply({ type: 'fs.scan', path: m.path, entries: await scanEntries(abs) });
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
              reply({ type: 'fs.ok', path: m.path, mtime: Math.round(fs.statSync(abs).mtimeMs) });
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
