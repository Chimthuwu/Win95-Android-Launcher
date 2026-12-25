'use strict';
/*
 * My Briefcase — the phone end of the sync, over the bridge's WebSocket.
 *
 * The phone is the server (Bridge.kt + FileTransfer.kt); this is a client for it,
 * speaking fs.scan / fs.read / fs.write / fs.mkdir / fs.delete / fs.rename scoped
 * to "Documents/My Briefcase" in the phone's shared storage. The connection is
 * unencrypted ws:// on the home Wi-Fi, like the rest of the bridge — pair first
 * (Network Neighborhood), and the phone's BridgeGuard still turns it off when
 * the phone joins another network or sits idle.
 *
 * Reconnects with a capped backoff while it has a target. The engine hears
 * about connects, disconnects, and the phone's "briefcase.changed" nudges
 * (its folder watcher) through bind().
 */

const fs = require('fs');
const os = require('os');
const path = require('path');
const WebSocket = require('ws');
const { validateRelPath, hashFile } = require('./manifest');

const PHONE_PREFIX = 'Documents/My Briefcase';
const CHUNK = 256 * 1024; // matches FileTransfer.CHUNK on the phone

class WsBriefcaseTransport {
  constructor({ requestTimeoutMs = 120000 } = {}) {
    this.ws = null;
    this.target = null; // {address, token}
    this.connected = false;
    this.stopped = false;
    this.pending = new Map(); // req -> {resolve, reject, timer}
    this.nextReq = 1;
    this.handlers = { onConnect: () => {}, onDisconnect: () => {}, onChanged: () => {}, onSyncNow: () => {}, onCancel: () => {} };
    this.reconnectTimer = null;
    this.backoffMs = 1000;
    this.requestTimeoutMs = requestTimeoutMs;
  }

  bind(handlers) {
    // Compose rather than replace, so an earlier listener is not lost.
    for (const key of ['onConnect', 'onDisconnect', 'onChanged', 'onSyncNow', 'onCancel']) {
      if (typeof handlers[key] === 'function') {
        const prev = this.handlers[key];
        this.handlers[key] = (...args) => { prev(...args); handlers[key](...args); };
      }
    }
  }

  isConnected() {
    return this.connected && !!(this.ws && this.ws.readyState === WebSocket.OPEN);
  }

  /** Point at a phone ("192.168.1.23:8095" + pairing code). Connects now, keeps retrying. */
  setTarget(address, token) {
    const next = { address: String(address || ''), token: String(token || '') };
    if (!next.address || !next.token) return;
    if (this.target && this.target.address === next.address && this.target.token === next.token && (this.connected || this.ws)) return;
    this.target = next;
    this.stopped = false;
    this.backoffMs = 1000;
    clearTimeout(this.reconnectTimer);
    this._closeSocket();
    this._connect();
  }

  clearTarget() {
    this.target = null;
    clearTimeout(this.reconnectTimer);
    this._closeSocket();
  }

  close() {
    this.stopped = true;
    this.clearTarget();
  }

  _closeSocket() {
    this.connected = false;
    if (this.ws) {
      const ws = this.ws;
      this.ws = null;
      try { ws.close(); } catch { /* already gone */ }
    }
    this._failAll(new Error('Not connected to the phone.'));
  }

  _failAll(err) {
    for (const p of this.pending.values()) {
      clearTimeout(p.timer);
      p.reject(err);
    }
    this.pending.clear();
  }

  _scheduleReconnect() {
    if (this.stopped || !this.target || this.reconnectTimer) return;
    const wait = this.backoffMs;
    this.backoffMs = Math.min(this.backoffMs * 2, 30000);
    this.reconnectTimer = setTimeout(() => {
      this.reconnectTimer = null;
      this._connect();
    }, wait);
    if (this.reconnectTimer.unref) this.reconnectTimer.unref();
  }

  _connect() {
    if (!this.target || this.ws) return;
    let ws;
    try {
      ws = new WebSocket('ws://' + this.target.address);
    } catch {
      this._scheduleReconnect();
      return;
    }
    this.ws = ws;
    ws.on('open', () => {
      ws.send(JSON.stringify({ type: 'hello', token: this.target.token, client: 'win95-briefcase', progress: true }));
    });
    ws.on('message', (data) => {
      let msg;
      try { msg = JSON.parse(data.toString()); } catch { return; }
      if (msg.type === 'welcome') {
        if (this.ws !== ws) return;
        this.connected = true;
        this.backoffMs = 1000;
        this.handlers.onConnect();
        return;
      }
      if (msg.type === 'briefcase.changed') {
        if (msg.user === true) this.handlers.onSyncNow(); // Update All on the phone
        else this.handlers.onChanged();
        return;
      }
      if (msg.type === 'briefcase.cancel') {
        this.handlers.onCancel(typeof msg.id === 'string' ? msg.id : '');
        return;
      }
      if (msg.req != null && this.pending.has(msg.req)) {
        const p = this.pending.get(msg.req);
        this.pending.delete(msg.req);
        clearTimeout(p.timer);
        if (msg.type === 'fs.error') p.reject(new Error(msg.message || 'The phone refused.'));
        else p.resolve(msg);
        return;
      }
      if (msg.type === 'error') {
        // A refused hello (wrong code / lockout). The close that follows drives the retry.
        this.lastError = msg.message || 'The phone refused the connection.';
      }
    });
    ws.on('close', () => {
      if (this.ws !== ws) return; // a stale socket's close must not fail the live one's requests
      this.ws = null;
      const was = this.connected;
      this.connected = false;
      this._failAll(new Error('The connection to the phone was lost.'));
      if (was) this.handlers.onDisconnect();
      this._scheduleReconnect();
    });
    ws.on('error', () => {});
  }

  request(obj, timeoutMs = this.requestTimeoutMs) {
    return new Promise((resolve, reject) => {
      if (!this.isConnected()) { reject(new Error('Not connected to the phone.')); return; }
      const req = this.nextReq++;
      const timer = setTimeout(() => {
        this.pending.delete(req);
        // A half-open socket would otherwise burn this timeout on every later op:
        // kill it so the reconnect path starts from a clean socket.
        try { if (this.ws) this.ws.terminate(); } catch { /* already gone */ }
        reject(new Error('The phone did not answer.'));
      }, timeoutMs);
      if (timer.unref) timer.unref();
      this.pending.set(req, { resolve, reject, timer });
      this.ws.send(JSON.stringify({ ...obj, req }));
    });
  }

  /** How the sync is going, for the phone's Copying... window. No answer; older phones ignore it. */
  report(progress) {
    if (this.isConnected()) this.ws.send(JSON.stringify({ ...progress, type: 'briefcase.progress' }));
  }

  _phonePath(rel) {
    return rel ? `${PHONE_PREFIX}/${rel}` : PHONE_PREFIX;
  }

  /**
   * Recursive listing of the phone's briefcase:
   * { entries: Map rel -> {dir,size,mtime,hash}, complete, errors }.
   * Every path the phone offers is validated before it can become a local path —
   * a phone (or a bug in one) must never talk us outside the briefcase.
   * { verify: true } asks the phone to re-hash everything, ignoring its cache.
   */
  async scan({ verify = false } = {}) {
    const m = await this.request({ type: 'fs.scan', path: PHONE_PREFIX, briefcase: true, verify }, 300000);
    const out = new Map();
    for (const e of m.entries || []) {
      if (!validateRelPath(e.path)) throw new Error(`The phone sent an unsafe path: ${JSON.stringify(e.path)}`);
      out.set(e.path, { dir: !!e.dir, size: e.size || 0, mtime: e.mtime || 0, hash: e.dir ? null : e.hash || null });
    }
    return { entries: out, complete: m.complete !== false, errors: Array.isArray(m.errors) ? m.errors : [] };
  }

  /** Download [rel] to a local temp file. Returns {size, mtime}. */
  async downloadTo(rel, tmpAbs, onProgress = () => {}) {
    const fd = fs.openSync(tmpAbs, 'w');
    let offset = 0;
    let size = 0;
    let mtime = 0;
    try {
      for (;;) {
        const m = await this.request({ type: 'fs.read', path: this._phonePath(rel), offset, briefcase: true });
        size = m.size || 0;
        mtime = m.mtime || 0;
        const bytes = Buffer.from(m.data || '', 'base64');
        if (offset + bytes.length > size) throw new Error(`Download of ${rel} overran its stated size.`);
        if (bytes.length) fs.writeSync(fd, bytes);
        offset += bytes.length;
        onProgress(offset, size);
        if (m.eof) break;
        if (bytes.length === 0) throw new Error(`Download of ${rel} stalled short.`);
      }
    } finally {
      fs.closeSync(fd);
    }
    return { size, mtime };
  }

  /**
   * Upload a local file over [rel] on the phone (sync writes replace via a temp name).
   * The phone answers with the stored file's hash; when [expectedHash] is given, a
   * mismatch is an error — an upload is not "done" until its contents check out.
   */
  async uploadFrom(rel, srcAbs, onProgress = () => {}, expectedHash = null, expectDest = null) {
    const size = fs.statSync(srcAbs).size;
    const fd = fs.openSync(srcAbs, 'r');
    let offset = 0;
    let reply = null;
    try {
      if (size === 0) {
        reply = await this.request({ type: 'fs.write', path: this._phonePath(rel), offset: 0, data: '', last: true, replace: true, briefcase: true, expect: expectDest });
      }
      while (offset < size) {
        const buf = Buffer.alloc(Math.min(CHUNK, size - offset));
        fs.readSync(fd, buf, 0, buf.length, offset);
        const last = offset + buf.length >= size;
        reply = await this.request({
          type: 'fs.write', path: this._phonePath(rel), offset, data: buf.toString('base64'), last, replace: true, briefcase: true,
          expect: last ? expectDest : undefined,
        });
        offset += buf.length;
        onProgress(offset, size);
      }
    } finally {
      fs.closeSync(fd);
    }
    if (expectedHash && reply && reply.hash && reply.hash !== expectedHash) {
      throw new Error(`Upload of ${rel} did not verify (hash mismatch).`);
    }
    if (expectedHash && reply && !reply.hash) {
      throw new Error(`Upload of ${rel} did not verify (no hash returned).`);
    }
    return reply;
  }

  async mkdir(rel) {
    try {
      await this.request({ type: 'fs.mkdir', path: this._phonePath(rel), briefcase: true });
    } catch (e) {
      if (!/already exists/i.test(e.message)) throw e;
    }
  }

  /** Deleting on the phone sends the file to the phone's Recycle Bin (FileTransfer). */
  async delete(rel, expect = null) {
    try {
      await this.request({ type: 'fs.delete', path: this._phonePath(rel), briefcase: true, expect });
    } catch (e) {
      if (/^STALE:/.test(e.message)) throw e;
      if (!/no longer exists/i.test(e.message)) throw e;
    }
  }

  async rename(from, to, expectSrc = null) {
    await this.request({ type: 'fs.rename', path: this._phonePath(from), to: this._phonePath(to), briefcase: true, expect: expectSrc });
  }

  /** Copy within the phone's briefcase (conflict copies): down to a temp file and back up, hash-checked both ways. */
  async copyWithin(from, to, expectedHash = null, expectDest = null) {
    const tmp = path.join(fs.mkdtempSync(path.join(os.tmpdir(), 'win95-briefcase-')), 'copy');
    try {
      await this.downloadTo(from, tmp);
      const got = expectedHash ? await hashFile(tmp) : null;
      if (expectedHash && got !== expectedHash) throw new Error(`Copy of ${from} did not verify (hash mismatch).`);
      await this.uploadFrom(to, tmp, () => {}, expectedHash, expectDest);
    } finally {
      try { fs.rmSync(path.dirname(tmp), { recursive: true, force: true }); } catch { /* best effort */ }
    }
  }
}

module.exports = { WsBriefcaseTransport, PHONE_PREFIX, CHUNK };
