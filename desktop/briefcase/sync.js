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
 *
 * While it copies it tells the phone how far it is (remote.report), for the Copying...
 * window there. Someone can stop a pass (cancel): it ends between two chunks like any
 * failed pass, with the base untouched, and nothing starts again until syncNow().
 */

const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
const { scanLocal, planSync, hashFile, validateRelPath, fingerprintEntries, fingerprintFromScan, isExcludedName } = require('./manifest');

const PAUSED = 'Paused: a sync was cancelled. Choose Sync now (or Update All on the phone) to go on.';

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
    this.identity = null; // sha256 of the current phone's token: the base belongs to one phone
    this._started = false;
    this._lastSavedJson = null;
    this._localScan = null;
    this._remoteScan = null;
    this.base = new Map();
    this.cache = new Map();
    this.running = false; // reconciling right now
    this.queued = false;
    this.pass = null; // what the pass going on now is copying, see _reconcileOnce
    this.asked = false; // someone pressed Update All
    this.paused = false; // someone cancelled: wait to be asked
    this.lastReportAt = 0;
    this.stopped = false;
    this.watcher = null;
    this.debounceTimer = null;
    this.pollTimer = null;
    this.lastProgressAt = 0;
    this.state = 'waiting'; // waiting | syncing | synced | error | paused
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
      paused: this.paused,
      connected: !!(this.remote.isConnected && this.remote.isConnected()),
      paired: !!this.remote.target,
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
    if (this._started) return;
    this._started = true;
    this.stopped = false;
    try {
      fs.mkdirSync(this.root, { recursive: true });
    } catch (e) {
      // Sync cannot run without its folder, but the app must: report and carry on.
      this.lastError = e.message;
      this._setStatus('error', `My Briefcase folder could not be opened (${this.root}): ${e.message}`);
      return;
    }
    this._loadState();
    this._recoverBackups();
    if (this.remote.bind) {
      this.remote.bind({
        onConnect: () => this.schedule('phone connected'),
        onDisconnect: () => {
          if (!this.stopped) this._setStatus('waiting', 'Waiting for your phone…');
        },
        onChanged: () => this.schedule('phone folder changed'),
        onSyncNow: () => this.syncNow(),
        onCancel: (id) => this.cancel(id),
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
    this._started = false;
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

  /**
   * Point sync at a phone. The agreed base state belongs to one phone (identified
   * by its token): switching to a *different* phone resets the base, so the new
   * phone's folder is reconciled as "both created" (conflicts preserved) instead
   * of the old phone's files being read as deleted on this one — which would
   * otherwise delete the whole local folder. Same phone, new address: no reset.
   */
  setTarget(address, token) {
    if (token) {
      const id = crypto.createHash('sha256').update(String(token)).digest('hex');
      if (this.identity && id !== this.identity) {
        this.base = new Map();
        this.cache = new Map();
        this.conflicts = [];
        this.paused = false;
        this._lastSavedJson = null;
      }
      this.identity = id;
    }
    if (this.remote.setTarget) this.remote.setTarget(address, token);
    this.schedule('target changed');
  }

  clearTarget() {
    if (this.remote.clearTarget) this.remote.clearTarget();
    if (!this.stopped) this._setStatus('waiting', 'Waiting for your phone…');
  }

  /**
   * Startup recovery for interrupted commits: a "<name>.win95-bc-backup" file is
   * the previous version whose replacement never landed. If the destination is
   * missing, put it back; if the destination exists, the commit succeeded and
   * the backup is debris. Stale staged ".part" downloads are swept too.
   */
  _recoverBackups() {
    const walk = (absDir) => {
      let names;
      try { names = fs.readdirSync(absDir); } catch { return; }
      for (const name of names) {
        const abs = path.join(absDir, name);
        let st;
        try { st = fs.lstatSync(abs); } catch { continue; }
        if (st.isDirectory() && !st.isSymbolicLink()) { walk(abs); continue; }
        try {
          if (name.endsWith('.win95-bc-backup')) {
            const dest = abs.slice(0, -'.win95-bc-backup'.length);
            if (fs.existsSync(dest)) fs.rmSync(abs, { force: true });
            else fs.renameSync(abs, dest);
          } else if (name.startsWith('.win95-bc-') && name.endsWith('.part')) {
            fs.rmSync(abs, { force: true });
          }
        } catch { /* best effort; the next scans reconcile what's left */ }
      }
    };
    walk(this.root);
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

  /** Update All: also goes on after a cancel. */
  syncNow() {
    this.paused = false;
    this.asked = true;
    if (this.running) this.queued = true;
    this.schedule('asked');
  }

  /** Stop the pass that is copying now ([id]: only if it is that one). False if there is none. */
  cancel(id = '') {
    if (!this.pass && this.asked && !id) { // asked for, not begun yet
      this.paused = true;
      this.asked = false;
      this._setStatus('paused', PAUSED);
      if (this.remote.report) try { this.remote.report({ id: '', phase: 'cancelled' }); } catch { /* best effort */ }
      return true;
    }
    if (!this.pass || (id && id !== this.pass.id)) return false;
    this.pass.cancelled = true;
    this.pass.visible = true; // whoever cancelled wants to hear that it stopped
    this.paused = true;
    this.asked = false;
    return true;
  }

  /** Tells the phone how the pass is going. Best effort: it never holds up or fails a sync. */
  _report(phase, { now = false, ...more } = {}) {
    const p = this.pass;
    if (!p || !p.visible || !this.remote.report) return;
    const t = Date.now();
    if (!now && t - this.lastReportAt < 200) return;
    this.lastReportAt = t;
    const msg = { id: p.id, phase, name: p.name, to: p.to, conflict: p.conflict, bytes: p.bytes + p.current, files: p.files, ...more };
    if (p.totalFiles != null) Object.assign(msg, { totalBytes: p.totalBytes, totalFiles: p.totalFiles });
    try { this.remote.report(msg); } catch { /* the sync matters, not the window */ }
  }

  /** Between two chunks and two operations: the only places where a pass can be cut short. */
  _checkCancelled() {
    if (this.pass && this.pass.cancelled) throw new Error('Stopped by the user.');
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
    if (this.paused) {
      this._setStatus('paused', PAUSED);
      if (this.remote.report) try { this.remote.report({ phase: 'paused' }); } catch { /* best effort */ }
      return;
    }
    const pass = this.pass = {
      id: crypto.randomBytes(8).toString('hex'),
      visible: this.asked, // a check that finds nothing to do isn't worth mentioning
      cancelled: false,
      name: '', to: 'phone', conflict: false,
      bytes: 0, current: 0, totalBytes: null, files: 0, totalFiles: null,
    };
    this.asked = false;
    try {
      this._report('scan', { now: true });
      await this._onePass(pass);
      if (this.stopped) return;
      if (pass.cancelled) {
        this._setStatus('paused', PAUSED);
        this._report('cancelled', { now: true });
      } else if (this.state === 'synced') {
        this._report('done', { now: true, conflicts: this.conflicts.length });
      } else {
        this._report('failed', { now: true, text: this.state === 'waiting' ? this.lastError : this.detail });
      }
    } finally {
      this.pass = null;
    }
  }

  /** Scans, plans and carries out. How it went is in this.state; a cancelled pass just returns. */
  async _onePass(pass) {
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
        : { entries: raw.entries, complete: raw.complete === true, errors: raw.errors || [] };
    } catch (e) {
      this.lastError = e.message;
      // A refused unsafe path is a security event, not "phone is away": say so.
      if (/unsafe path/i.test(e.message)) {
        this._setStatus('error', 'Your phone sent a file path outside My Briefcase, so nothing was changed. This will be retried.');
      } else {
        this._setStatus('waiting', 'Waiting for your phone…');
      }
      return;
    }
    if (pass.cancelled) return;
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
    if (verify) this.lastVerifyAt = Date.now();
    const remoteMap = remoteScan.entries;
    // Snapshots the executor revalidates against before destructive steps.
    this._localScan = local.entries;
    this._remoteScan = remoteMap;
    let plan;
    try {
      plan = planSync(this.base, local.entries, remoteMap, { now: this.now() });
    } catch (e) {
      this.lastError = e.message;
      this._setStatus('error', `Sync hit a problem (${e.message}). Nothing was changed; retrying…`);
      return;
    }
    if (plan.ops.length) {
      const writes = plan.ops.filter((op) => op.kind === 'write');
      pass.visible = true;
      pass.totalFiles = writes.length;
      pass.totalBytes = writes.reduce((n, op) => n + ((op.entry && op.entry.size) || 0), 0);
      this._report(writes.length ? 'copy' : 'apply', { now: true });
    }
    const errors = [];
    let aborted = false;
    const deletes = [];
    for (const op of plan.ops) {
      if (this.stopped || pass.cancelled) return;
      if (op.kind === 'delete') { deletes.push(op); continue; }
      try {
        await this._exec(op);
      } catch (e) {
        if (pass.cancelled) return;
        // Folder→file on the phone: the destination is still a folder. Run its
        // pending deletions now, recycle the folder itself, and retry once —
        // otherwise write and delete wait on each other forever.
        if (op.kind === 'write' && op.side === 'remote' && /is a folder/i.test(e.message)) {
          try {
            for (const d of [...deletes]) {
              if (d.path === op.path || d.path.startsWith(op.path + '/')) {
                await this._exec(d);
                deletes.splice(deletes.indexOf(d), 1);
              }
            }
            // Fingerprint the folder as it is *now* (children just deleted), from a
            // fresh scan — the pass snapshot still lists those children.
            const freshRaw = await this.remote.scan({});
            const fresh = freshRaw instanceof Map ? freshRaw : freshRaw.entries;
            const fp = fingerprintFromScan(fresh, op.path);
            await this.remote.delete(op.path, { kind: 'dir', fingerprint: fp });
            // The folder is gone now: the retry's precondition is absence.
            await this._exec({ ...op, expectDest: { kind: 'absent' } });
            continue;
          } catch (e2) {
            errors.push(`${op.path}: ${e2.message}`);
            if (op.conflict) { aborted = true; break; }
            continue;
          }
        }
        errors.push(`${op.path || op.from}: ${e.message}`);
        // A failed conflict-preservation copy is critical: never go on to
        // overwrite the original it was meant to preserve.
        if (op.kind === 'write' && op.conflict) { aborted = true; break; }
      }
    }
    // Deletions run last, and only when everything they depend on succeeded.
    if (!aborted && errors.length === 0) {
      for (const op of deletes) {
        if (this.stopped || pass.cancelled) return;
        try {
          await this._exec(op);
        } catch (e) {
          errors.push(`${op.path || op.from}: ${e.message}`);
        }
      }
    }
    // The base only moves on after a pass that was let finish.
    if (pass.cancelled) return;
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
    // Deterministic backup name beside the destination, so a startup recovery
    // sweep (_recoverBackups) can find and restore it after a crash.
    const backup = destAbs + '.win95-bc-backup';
    if (fs.existsSync(backup) && !fs.existsSync(destAbs)) {
      try { fs.renameSync(backup, destAbs); } catch { /* handled by the sweep */ }
    }
    if (!fs.existsSync(destAbs)) {
      fs.renameSync(tmpAbs, destAbs);
      return;
    }
    try { fs.rmSync(backup, { recursive: true, force: true }); } catch { /* stale debris */ }
    fs.renameSync(destAbs, backup);
    try {
      fs.renameSync(tmpAbs, destAbs);
    } catch (e) {
      try { fs.renameSync(backup, destAbs); } catch { /* the backup file is still beside it */ }
      throw e;
    }
    fs.rmSync(backup, { recursive: true, force: true });
  }

  /**
   * Fingerprint a local directory subtree exactly as the planner does from a scan:
   * sorted "rel:hash-or-dir:size" lines, SHA-256. A symlink encountered now is a
   * change since scan (STALE), never something to follow.
   */
  async _fingerprintLocalDir(absDir) {
    const entries = [];
    const walk = async (dirAbs, prefix) => {
      for (const name of fs.readdirSync(dirAbs).sort()) {
        if (isExcludedName(name)) continue;
        const abs = path.join(dirAbs, name);
        const rel = prefix ? `${prefix}/${name}` : name;
        const st = fs.lstatSync(abs);
        if (st.isSymbolicLink()) throw new Error(`STALE: ${rel} changed while syncing`);
        if (st.isDirectory()) {
          entries.push({ path: rel, dir: true, size: 0, hash: null });
          await walk(abs, rel);
        } else if (st.isFile()) {
          entries.push({ path: rel, dir: false, size: st.size, hash: await hashFile(abs) });
        } else {
          throw new Error(`STALE: ${rel} changed while syncing`);
        }
      }
    };
    await walk(absDir, '');
    return fingerprintEntries(entries);
  }

  /**
   * Conditional-destruction check (v0.5.4): hash/fingerprint the destination *now*
   * and compare with the state the plan was made against. Any mismatch — different
   * content, different type, appeared/vanished — refuses the operation as STALE,
   * preserving the newer content for the next rescan to reconcile.
   */
  async _validateLocalDest(rel, expect, destAbs) {
    if (!expect || !expect.kind) throw new Error(`STALE: missing expected state for ${rel}`);
    const exists = fs.existsSync(destAbs);
    if (expect.kind === 'absent') {
      if (exists) throw new Error(`STALE: ${rel} appeared while syncing`);
      return;
    }
    if (expect.kind === 'file') {
      if (!exists || !fs.lstatSync(destAbs).isFile()) throw new Error(`STALE: ${rel} changed while syncing`);
      const st = fs.statSync(destAbs);
      if (!expect.hash || st.size !== expect.size || await hashFile(destAbs) !== expect.hash) {
        throw new Error(`STALE: ${rel} changed while syncing`);
      }
      return;
    }
    if (expect.kind === 'dir') {
      if (!exists || !fs.lstatSync(destAbs).isDirectory()) throw new Error(`STALE: ${rel} changed while syncing`);
      const fp = await this._fingerprintLocalDir(destAbs);
      if (fp !== expect.fingerprint) throw new Error(`STALE: contents of ${rel} changed while syncing`);
      return;
    }
    throw new Error(`STALE: unknown expected state for ${rel}`);
  }

  /** mkdir on the phone, replacing a file that stands in the way (per the scan snapshot). */
  async _remoteMkdir(rel) {
    const cur = this._remoteScan && this._remoteScan.get(rel);
    if (cur && cur.dir) return;
    if (cur && !cur.dir) {
      if (!cur.hash) throw new Error(`STALE: missing expected state for ${rel}`);
      await this.remote.delete(rel, { kind: 'file', hash: cur.hash, size: cur.size, mtime: cur.mtime });
    }
    try {
      await this.remote.mkdir(rel);
    } catch (e) {
      // Created earlier in this same pass (snapshot is stale) counts as success;
      // a file standing there will surface as a write error, which fails the pass safely.
      if (!/already exists/i.test(e.message)) throw e;
    }
    if (this._remoteScan) this._remoteScan.set(rel, { dir: true, size: 0, mtime: 0, hash: null });
  }

  async _ensureRemoteParents(rel) {
    const parts = rel.split('/').slice(0, -1);
    for (let i = 1; i <= parts.length; i++) {
      await this._remoteMkdir(parts.slice(0, i).join('/'));
    }
  }

  async _exec(op) {
    for (const p of [op.path, op.from, op.to].filter(Boolean)) {
      if (!validateRelPath(p)) throw new Error(`Unsafe path in sync operation: ${JSON.stringify(p)}`);
    }
    // Never downgrade a conditional operation into an unconditional one.
    const expected = op.kind === 'write' || op.kind === 'mkdir' ? op.expectDest
      : op.kind === 'delete' ? op.expect
      : op.kind === 'rename' ? op.expectSrc : undefined;
    if (expected !== undefined && (!expected || !expected.kind)) {
      throw new Error(`STALE: missing expected state for ${op.path || op.from}`);
    }
    this._checkCancelled();
    const pass = this.pass;
    if (pass) {
      const writing = op.kind === 'write';
      Object.assign(pass, { name: op.path || op.to || op.from, to: op.side === 'remote' ? 'phone' : 'pc', conflict: !!op.conflict, current: 0 });
      this._report(writing ? 'copy' : 'apply');
      if (writing) {
        await this._write(op);
        pass.files++;
        pass.bytes += (op.entry && op.entry.size) || 0;
        pass.current = 0;
        this._report('copy');
        return;
      }
    }
    if (op.kind === 'mkdir') return this._mkdir(op);
    if (op.kind === 'delete') return this._delete(op);
    if (op.kind === 'rename') return this._rename(op);
    return this._write(op);
  }

  async _mkdir(op) {
    if (op.side === 'remote') return this._remoteMkdir(op.path);
    const abs = this._abs(op.path);
    const existing = fs.existsSync(abs) ? fs.lstatSync(abs) : null;
    if (existing && existing.isDirectory()) return;
    if (existing) {
      await this._validateLocalDest(op.path, op.expectDest, abs);
      fs.rmSync(abs, { recursive: true, force: true }); // a file stood here; the plan preserved it elsewhere
    }
    fs.mkdirSync(abs, { recursive: true });
  }

  async _delete(op) {
    if (op.side === 'remote') {
      try { await this.remote.delete(op.path, op.expect || null); } catch (e) {
        // Already gone counts as deleted — including when a parent file replaced
        // the folder earlier in this pass (ENOTDIR from the unlink itself).
        // A STALE refusal is never swallowed: the newer content wins this pass.
        if (/^STALE:/.test(e.message)) throw e;
        if (!/no longer exists/i.test(e.message) && e.code !== 'ENOTDIR' && e.code !== 'ENOENT') throw e;
      }
      return;
    }
    const abs = this._abs(op.path);
    // Already gone (e.g. a parent replacement earlier in this pass took it with
    // the folder) is the deletion's goal state, not a stale precondition.
    if (!fs.existsSync(abs) && op.expect && op.expect.kind !== 'absent') return;
    await this._validateLocalDest(op.path, op.expect, abs);
    try {
      fs.rmSync(abs, { recursive: true, force: true });
    } catch (e) {
      // A parent replaced by a file earlier in this pass already took the path
      // with it (ENOTDIR on unlink) — that is the deletion having happened.
      if (e.code !== 'ENOTDIR' && e.code !== 'ENOENT') throw e;
    }
  }

  /** Is [to] really [from], on a disk that ignores capitals? The folder's own listing knows. */
  _sameButCapitals(from, to) {
    if (path.dirname(from) !== path.dirname(to) || from.toLowerCase() !== to.toLowerCase()) return false;
    const names = fs.readdirSync(path.dirname(from));
    return !(names.includes(path.basename(from)) && names.includes(path.basename(to)));
  }

  async _rename(op) {
    if (op.side === 'remote') return this.remote.rename(op.from, op.to, op.expectSrc || null);
    const from = this._abs(op.from);
    const to = this._abs(op.to);
    if (!fs.existsSync(from)) {
      if (fs.existsSync(to)) return; // a previous pass already did it
      throw new Error(`“${op.from}” no longer exists.`);
    }
    await this._validateLocalDest(op.from, op.expectSrc, from);
    if (fs.existsSync(to) && !this._sameButCapitals(from, to)) throw new Error(`STALE: ${op.to} appeared while syncing`);
    fs.mkdirSync(path.dirname(to), { recursive: true });
    fs.renameSync(from, to);
  }

  /** A chunk has arrived: [done] of [total] bytes of [rel]. Throws when the pass was cancelled. */
  _chunk(rel, done, total) {
    this._progress(total ? `Copying ${rel}… ${Math.round((done / total) * 100)}%` : `Copying ${rel}…`);
    if (this.pass) this.pass.current = done;
    this._report('copy');
    this._checkCancelled();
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
        await this._validateLocalDest(rel, op.expectDest, to);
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
        const got = await this.remote.downloadTo(srcPath, tmp, (done, total) => this._chunk(rel, done, total));
        if (got && got.mtime) mtime = got.mtime;
        // Checking something big takes a while: say so.
        this._report('verify', { now: !!entry && entry.size > 8 * 1024 * 1024 });
        // Verified before the old file is touched: a short/corrupt transfer
        // leaves the previous version exactly where it was.
        await this._verifyStaged(tmp, entry, rel);
        await this._validateLocalDest(rel, op.expectDest, to);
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
    await this._ensureRemoteParents(rel);
    if (srcSide === 'remote') {
      if (this.remote.copyWithin) return this.remote.copyWithin(srcPath, rel, entry ? entry.hash : null, op.expectDest || null);
      const tmp = path.join(this.root, `.win95-bc-${crypto.randomBytes(6).toString('hex')}.part`);
      try {
        await this.remote.downloadTo(srcPath, tmp);
        await this._verifyStaged(tmp, entry, rel);
        await this.remote.uploadFrom(rel, tmp, () => {}, entry ? entry.hash : null, op.expectDest || null);
      } finally {
        try { fs.rmSync(tmp, { force: true }); } catch { /* noop */ }
      }
      return;
    }
    const src = this._abs(srcPath);
    if (entry && entry.hash) {
      const now = await hashFile(src);
      if (now !== entry.hash) throw new Error(`STALE: ${rel} changed while syncing`);
    }
    await this.remote.uploadFrom(rel, src, (done, total) => this._chunk(rel, done, total), entry ? entry.hash : null, op.expectDest || null);
  }

  _loadState() {
    this.base = new Map();
    this.cache = new Map();
    this.identity = null;
    if (!this.stateFile) return;
    try {
      const saved = JSON.parse(fs.readFileSync(this.stateFile, 'utf8'));
      // Drop anything malformed rather than letting it poison every future plan.
      const cleanEntry = (v) => v && typeof v === 'object' && typeof v.dir === 'boolean' &&
        Number.isFinite(v.size) && Number.isFinite(v.mtime) &&
        (v.hash === null || v.hash === undefined || typeof v.hash === 'string');
      for (const [k, v] of Object.entries(saved.base || {})) {
        if (validateRelPath(k) && cleanEntry(v)) this.base.set(k, { dir: v.dir, size: v.size, mtime: v.mtime, hash: v.hash || null });
      }
      for (const [k, v] of Object.entries(saved.cache || {})) {
        if (validateRelPath(k) && cleanEntry(v) && typeof v.hash === 'string') this.cache.set(k, v);
      }
      if (typeof saved.identity === 'string' && saved.identity) this.identity = saved.identity;
    } catch { /* first run */ }
  }

  _saveState() {
    if (!this.stateFile) return;
    const data = JSON.stringify({
      version: 2,
      identity: this.identity,
      base: Object.fromEntries(this.base),
      cache: Object.fromEntries(this.cache),
    });
    if (data === this._lastSavedJson) return; // the 20 s poll must not rewrite an unchanged state
    try {
      fs.mkdirSync(path.dirname(this.stateFile), { recursive: true });
      const tmp = this.stateFile + '.tmp';
      fs.writeFileSync(tmp, data);
      fs.renameSync(tmp, this.stateFile);
      this._lastSavedJson = data;
    } catch { /* the next successful pass saves again */ }
  }
}

module.exports = { BriefcaseSync, createBriefcaseSync: (opts) => new BriefcaseSync(opts) };
