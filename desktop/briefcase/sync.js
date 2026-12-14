'use strict';
/*
 * My Briefcase — the sync engine. One instance per PC, owned by the Electron main
 * process (main.js), so it keeps running when the editor window is closed to the
 * tray and only stops on an explicit Exit.
 *
 * The engine is state-based, not event-log-based: it stores the last agreed
 * state (base) in a JSON file, rescans both folders, plans with manifest.js,
 * applies the plan, and only then saves the new base. That one choice covers
 * edits made while the app was closed, while the phone was away, and a crash
 * halfway through: whatever is different gets reconciled next time, and every
 * operation tolerates being redone.
 *
 * The phone side is a [remote] object: scan(), downloadTo(), uploadFrom(),
 * mkdir(), delete(), rename(), copyWithin() — transport.js on the real phone,
 * a folder-backed fake in tests. Local writes land via a temp file in the same
 * folder then rename over, so nobody ever sees a half file.
 */

const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
const { scanLocal, planSync, hashFile, validateRelPath } = require('./manifest');

class BriefcaseSync {
  constructor({
    root,
    remote,
    stateFile = null,
    onStatus = () => {},
    pollMs = 20000,
    debounceMs = 400,
    verifyIntervalMs = 10 * 60 * 1000,
    now = () => new Date(),
  } = {}) {
    this.root = root;
    this.remote = remote;
    this.stateFile = stateFile;
    this.onStatus = onStatus;
    this.pollMs = pollMs;
    this.debounceMs = debounceMs;
    this.verifyIntervalMs = verifyIntervalMs;
    this.now = now;
    this.lastVerifyAt = 0;
    this.base = new Map();
    this.cache = new Map();
    this.running = false; // reconciling right now
    this.queued = false;
    this.stopped = false;
    this.watcher = null;
    this.debounceTimer = null;
    this.pollTimer = null;
    this.lastProgressAt = 0;
    this.state = 'waiting'; // waiting | syncing | synced | error
    this.detail = 'Waiting for your phone…';
    this.conflicts = [];
    this.lastSyncAt = null;
    this.lastError = '';
  }

  status() {
    return {
      state: this.state,
      text: this.detail,
      root: this.root,
      connected: !!(this.remote.isConnected && this.remote.isConnected()),
      conflicts: this.conflicts.map((c) => ({ path: c.path, conflictPath: c.conflictPath, kind: c.kind })),
      lastSyncAt: this.lastSyncAt,
      error: this.lastError,
    };
  }

  _setStatus(state, detail) {
    this.state = state;
    this.detail = detail;
    try { this.onStatus(this.status()); } catch { /* the tray is best-effort */ }
  }

  async start() {
    if (this.stopped === false && this.watcher) return;
    this.stopped = false;
    fs.mkdirSync(this.root, { recursive: true });
    this._loadState();
    if (this.remote.bind) {
      this.remote.bind({
        onConnect: () => this.schedule('phone connected'),
        onDisconnect: () => {
          if (!this.stopped) this._setStatus('waiting', 'Waiting for your phone…');
        },
        onChanged: () => this.schedule('phone folder changed'),
      });
    }
    try {
      this.watcher = fs.watch(this.root, { recursive: true }, (_event, filename) => {
        this._invalidateCacheFor(filename);
        this.schedule('folder changed');
      });
      this.watcher.on('error', () => {});
    } catch (e) {
      // Watching is a promptness extra; the poll below still catches everything.
      this.lastError = e.message;
    }
    if (this.remote.connect) {
      try { this.remote.connect(); } catch { /* retry/transport handles it */ }
    }
    this.pollTimer = setInterval(() => this.schedule('check'), this.pollMs);
    if (this.pollTimer.unref) this.pollTimer.unref();
    this._setStatus(this.remote.isConnected && this.remote.isConnected() ? 'syncing' : 'waiting',
      this.remote.isConnected && this.remote.isConnected() ? 'Syncing…' : 'Waiting for your phone…');
    this.schedule('startup');
  }

  stop() {
    this.stopped = true;
    clearTimeout(this.debounceTimer);
    clearInterval(this.pollTimer);
    this.pollTimer = null;
    if (this.watcher) {
      try { this.watcher.close(); } catch { /* noop */ }
      this.watcher = null;
    }
    if (this.remote.close) {
      try { this.remote.close(); } catch { /* noop */ }
    }
  }

  setTarget(address, token) {
    if (this.remote.setTarget) this.remote.setTarget(address, token);
  }

  clearTarget() {
    if (this.remote.clearTarget) this.remote.clearTarget();
  }

  schedule(_reason) {
    if (this.stopped) return;
    clearTimeout(this.debounceTimer);
    this.debounceTimer = setTimeout(() => {
      this.debounceTimer = null;
      this.reconcile().catch(() => {});
    }, this.debounceMs);
    if (this.debounceTimer.unref) this.debounceTimer.unref();
  }

  /**
   * A watched change invalidates the hash cache for that path (and everything
   * under it, for a folder rename): size+mtime alone can miss an edit that
   * preserves both, so a change we *saw* must never be answered from cache.
   * The periodic full rehash (verifyIntervalMs) covers changes we didn't see.
   */
  _invalidateCacheFor(filename) {
    if (!filename) return;
    const rel = String(filename).split(path.sep).join('/');
    for (const k of [...this.cache.keys()]) {
      if (k === rel || k.startsWith(rel + '/')) this.cache.delete(k);
    }
  }

  /** Serialize reconciliations; a schedule during one queues exactly one more pass.
   *  Callers that arrive mid-pass wait for the queued pass too, so awaiting
   *  reconcile() means "everything scheduled so far has been applied". */
  async reconcile() {
    if (this.running) {
      this.queued = true;
      while (this.running) await this._runningPromise;
      return;
    }
    this.running = true;
    this._runningPromise = new Promise((resolve) => { this._resolveRunning = resolve; });
    try {
      do {
        this.queued = false;
        await this._reconcileOnce();
      } while (this.queued && !this.stopped);
    } finally {
      this.running = false;
      this._resolveRunning();
    }
  }

  async _reconcileOnce() {
    if (this.stopped) return;
    if (this.remote.isConnected && !this.remote.isConnected()) {
      this._setStatus('waiting', 'Waiting for your phone…');
      return;
    }
    this._setStatus('syncing', 'Syncing My Briefcase…');
    let local;
    let remoteScan;
    const verify = Date.now() - this.lastVerifyAt >= this.verifyIntervalMs;
    try {
      local = await scanLocal(this.root, this.cache, { rehashAll: verify });
      const raw = await this.remote.scan({ verify });
      // Older fakes/hand-rolled remotes return a bare Map; treat that as a complete scan.
      remoteScan = raw instanceof Map
        ? { entries: raw, complete: true, errors: [] }
        : { entries: raw.entries, complete: raw.complete !== false, errors: raw.errors || [] };
      if (verify) this.lastVerifyAt = Date.now();
    } catch (e) {
      this.lastError = e.message;
      this._setStatus('waiting', 'Waiting for your phone…');
      return;
    }
    // The phone's paths will become local paths: validate every one before planning.
    for (const p of [...local.entries.keys(), ...remoteScan.entries.keys()]) {
      if (!validateRelPath(p)) {
        this.lastError = `Unsafe path refused: ${JSON.stringify(p)}`;
        this._setStatus('error', 'Your phone sent a file path outside My Briefcase, so nothing was changed. This will be retried.');
        return;
      }
    }
    // An incomplete scan is not "an empty folder": applying a plan from one could
    // delete the other side's files. Keep the last good base and retry next pass.
    if (!local.complete || !remoteScan.complete) {
      const bad = [
        ...(local.complete ? [] : local.errors.map((e) => `this PC: ${e}`)),
        ...(remoteScan.complete ? [] : remoteScan.errors.map((e) => `phone: ${e}`)),
      ];
      this.lastError = bad[0] || 'scan incomplete';
      this._setStatus('error', `Couldn’t read the whole folder (${bad.slice(0, 2).join('; ')}), so nothing was changed. Retrying…`);
      return;
    }
    const remoteMap = remoteScan.entries;
    const plan = planSync(this.base, local.entries, remoteMap, { now: this.now() });
    const errors = [];
    let aborted = false;
    const deletes = [];
    for (const op of plan.ops) {
      if (this.stopped) return;
      if (op.kind === 'delete') { deletes.push(op); continue; }
      try {
        await this._exec(op);
      } catch (e) {
        errors.push(`${op.path || op.from}: ${e.message}`);
        // A failed conflict-preservation copy is critical: never go on to
        // overwrite the original it was meant to preserve.
        if (op.kind === 'write' && op.conflict) { aborted = true; break; }
      }
    }
    // Deletions run last, and only when everything they depend on succeeded.
    if (!aborted && errors.length === 0) {
      for (const op of deletes) {
        if (this.stopped) return;
        try {
          await this._exec(op);
        } catch (e) {
          errors.push(`${op.path || op.from}: ${e.message}`);
        }
      }
    }
    this.conflicts = plan.conflicts;
    if (errors.length === 0) {
      this.base = plan.nextBase;
      this.lastSyncAt = Date.now();
      this.lastError = local.errors.length ? local.errors[0] : '';
      this._saveState();
      const n = plan.conflicts.length;
      this._setStatus('synced', n
        ? `My Briefcase is up to date. ${n} conflict cop${n === 1 ? 'y was' : 'ies were'} kept — look for “(conflict …)” in the folder.`
        : 'My Briefcase is up to date.');
    } else {
      // Base stays where it was: the next pass re-plans and redoes what failed,
      // and every op tolerates having already succeeded once.
      this.lastError = errors[0];
      this._saveState();
      this._setStatus('error', `Some files could not sync: ${errors[0]}${errors.length > 1 ? ` (+${errors.length - 1} more)` : ''} They will be retried.`);
    }
  }

  _progress(text) {
    const t = Date.now();
    if (t - this.lastProgressAt < 250 && this.state === 'syncing' && this.detail.startsWith('Copying')) return;
    this.lastProgressAt = t;
    this._setStatus('syncing', text);
  }

  _abs(rel) {
    const abs = path.resolve(this.root, ...rel.split('/'));
    const rootAbs = path.resolve(this.root);
    if (abs !== rootAbs && !abs.startsWith(rootAbs + path.sep)) {
      throw new Error(`Path escapes My Briefcase: ${JSON.stringify(rel)}`);
    }
    return abs;
  }

  /** Verify a staged file against the manifest entry it is meant to become. */
  async _verifyStaged(tmpAbs, entry, rel) {
    const st = fs.statSync(tmpAbs);
    if (entry && entry.size != null && st.size !== entry.size) {
      throw new Error(`Copy of ${rel} is the wrong size (${st.size} != ${entry.size}); not installed.`);
    }
    if (entry && entry.hash) {
      const got = await hashFile(tmpAbs);
      if (got !== entry.hash) throw new Error(`Copy of ${rel} failed its hash check; not installed.`);
    }
  }

  /**
   * Commit a verified staged file over its destination: the old file moves to a
   * backup name first, the staged file renames in, and only then is the backup
   * deleted. A crash between the renames leaves either the old file or the new
   * one in place — never a gap. (The backup names are excluded from scans.)
   */
  _commit(tmpAbs, destAbs) {
    if (!fs.existsSync(destAbs)) {
      fs.renameSync(tmpAbs, destAbs);
      return;
    }
    const backup = path.join(path.dirname(destAbs), `.win95-bc-backup-${crypto.randomBytes(6).toString('hex')}`);
    fs.renameSync(destAbs, backup);
    try {
      fs.renameSync(tmpAbs, destAbs);
    } catch (e) {
      try { fs.renameSync(backup, destAbs); } catch { /* the backup file is still beside it */ }
      throw e;
    }
    fs.rmSync(backup, { recursive: true, force: true });
  }

  async _exec(op) {
    for (const p of [op.path, op.from, op.to].filter(Boolean)) {
      if (!validateRelPath(p)) throw new Error(`Unsafe path in sync operation: ${JSON.stringify(p)}`);
    }
    if (op.kind === 'mkdir') return this._mkdir(op);
    if (op.kind === 'delete') return this._delete(op);
    if (op.kind === 'rename') return this._rename(op);
    return this._write(op);
  }

  async _mkdir(op) {
    if (op.side === 'remote') return this.remote.mkdir(op.path);
    const abs = this._abs(op.path);
    const existing = fs.existsSync(abs) ? fs.lstatSync(abs) : null;
    if (existing && existing.isDirectory()) return;
    if (existing) fs.rmSync(abs, { recursive: true, force: true }); // a file stood here; the plan preserved it elsewhere
    fs.mkdirSync(abs, { recursive: true });
  }

  async _delete(op) {
    if (op.side === 'remote') {
      try { await this.remote.delete(op.path); } catch (e) {
        if (!/no longer exists/i.test(e.message)) throw e;
      }
      return;
    }
    fs.rmSync(this._abs(op.path), { recursive: true, force: true });
  }

  async _rename(op) {
    if (op.side === 'remote') return this.remote.rename(op.from, op.to);
    const from = this._abs(op.from);
    const to = this._abs(op.to);
    if (!fs.existsSync(from)) {
      if (fs.existsSync(to)) return; // a previous pass already did it
      throw new Error(`“${op.from}” no longer exists.`);
    }
    fs.mkdirSync(path.dirname(to), { recursive: true });
    if (fs.existsSync(to)) fs.rmSync(to, { recursive: true, force: true });
    fs.renameSync(from, to);
  }

  async _write(op) {
    const { side, path: rel, srcSide, srcPath, entry } = op;
    this._progress(`Copying ${rel}…`);
    if (side === 'local' && srcSide === 'local') {
      // Copy within this PC (conflict copies of the PC's own entry), staged and verified.
      const from = this._abs(srcPath);
      const to = this._abs(rel);
      fs.mkdirSync(path.dirname(to), { recursive: true });
      const tmp = path.join(path.dirname(to), `.win95-bc-${crypto.randomBytes(6).toString('hex')}.part`);
      try {
        fs.copyFileSync(from, tmp);
        await this._verifyStaged(tmp, entry, rel);
        this._commit(tmp, to);
      } catch (e) {
        try { fs.rmSync(tmp, { force: true }); } catch { /* noop */ }
        throw e;
      }
      if (entry && entry.mtime) {
        try { fs.utimesSync(to, new Date(), new Date(entry.mtime)); } catch { /* cosmetic */ }
      }
      return;
    }
    if (side === 'local') {
      const to = this._abs(rel);
      fs.mkdirSync(path.dirname(to), { recursive: true });
      const tmp = path.join(path.dirname(to), `.win95-bc-${crypto.randomBytes(6).toString('hex')}.part`);
      let mtime = entry ? entry.mtime : 0;
      try {
        const got = await this.remote.downloadTo(srcPath, tmp, (done, total) => {
          this._progress(total ? `Copying ${rel}… ${Math.round((done / total) * 100)}%` : `Copying ${rel}…`);
        });
        if (got && got.mtime) mtime = got.mtime;
        // Verified before the old file is touched: a short/corrupt transfer
        // leaves the previous version exactly where it was.
        await this._verifyStaged(tmp, entry, rel);
        this._commit(tmp, to);
      } catch (e) {
        try { fs.rmSync(tmp, { force: true }); } catch { /* noop */ }
        throw e;
      }
      if (mtime) {
        try { fs.utimesSync(to, new Date(), new Date(mtime)); } catch { /* cosmetic */ }
      }
      return;
    }
    // side === 'remote'
    if (srcSide === 'remote') {
      if (this.remote.copyWithin) return this.remote.copyWithin(srcPath, rel, entry ? entry.hash : null);
      const tmp = path.join(this.root, `.win95-bc-${crypto.randomBytes(6).toString('hex')}.part`);
      try {
        await this.remote.downloadTo(srcPath, tmp);
        await this._verifyStaged(tmp, entry, rel);
        await this.remote.uploadFrom(rel, tmp, () => {}, entry ? entry.hash : null);
      } finally {
        try { fs.rmSync(tmp, { force: true }); } catch { /* noop */ }
      }
      return;
    }
    const src = this._abs(srcPath);
    await this.remote.uploadFrom(rel, src, (done, total) => {
      this._progress(total ? `Copying ${rel}… ${Math.round((done / total) * 100)}%` : `Copying ${rel}…`);
    }, entry ? entry.hash : null);
  }

  _loadState() {
    this.base = new Map();
    this.cache = new Map();
    if (!this.stateFile) return;
    try {
      const saved = JSON.parse(fs.readFileSync(this.stateFile, 'utf8'));
      for (const [k, v] of Object.entries(saved.base || {})) this.base.set(k, v);
      for (const [k, v] of Object.entries(saved.cache || {})) this.cache.set(k, v);
    } catch { /* first run */ }
  }

  _saveState() {
    if (!this.stateFile) return;
    const data = JSON.stringify({
      version: 1,
      base: Object.fromEntries(this.base),
      cache: Object.fromEntries(this.cache),
    });
    try {
      fs.mkdirSync(path.dirname(this.stateFile), { recursive: true });
      const tmp = this.stateFile + '.tmp';
      fs.writeFileSync(tmp, data);
      fs.renameSync(tmp, this.stateFile);
    } catch { /* the next successful pass saves again */ }
  }
}

module.exports = { BriefcaseSync, createBriefcaseSync: (opts) => new BriefcaseSync(opts) };
