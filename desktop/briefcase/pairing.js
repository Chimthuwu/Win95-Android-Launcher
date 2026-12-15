'use strict';
/*
 * My Briefcase — the saved phone pairing (address + bridge token), kept apart
 * from any one remote-control session.
 *
 * The rule that makes shutdown safe: only two events may change the saved
 * target. 'linked' (the phone paired, Network Neighborhood or the editor's
 * manual connect) saves it; 'unpaired' (device removed, pairing code changed,
 * or the user pressed Forget) clears it. 'session-ended' — remote control
 * stopping, the editor closing, the app quitting — changes nothing: the
 * transport may drop, but the next launch restores the same target and
 * reconnects. Conflating session-end with unpairing is what used to erase
 * the saved phone on every normal exit.
 *
 * The token is stored only as encrypt() leaves it (DPAPI via Electron's
 * safeStorage in the real app); this module never sees plaintext at rest.
 */

const fs = require('fs');

class BriefcaseTargetStore {
  constructor({
    file,
    encrypt = (s) => s,
    decrypt = (s) => s,
    readFile = (p) => fs.readFileSync(p, 'utf8'),
    writeFile = (p, data) => fs.writeFileSync(p, data),
    renameFile = (from, to) => fs.renameSync(from, to),
  } = {}) {
    this.file = file;
    this.encrypt = encrypt;
    this.decrypt = decrypt;
    this.readFile = readFile;
    this.writeFile = writeFile;
    this.renameFile = renameFile;
    this.current = null;
    this.unSaved = false; // encrypt() unavailable: pairing works this session but cannot persist
  }

  /** Atomic write (tmp + rename): a crash mid-write never truncates the saved pairing. */
  _writeAtomic(data) {
    const tmp = this.file + '.tmp';
    this.writeFile(tmp, data);
    this.renameFile(tmp, this.file);
  }

  /** What to sync with on startup: {address, token} from disk, or null. */
  load() {
    try {
      const saved = JSON.parse(this.readFile(this.file));
      const token = saved.token ? this.decrypt(saved.token) : '';
      this.current = saved.address && token ? { address: saved.address, token } : null;
    } catch {
      this.current = null;
    }
    return this.current;
  }

  save({ address, token } = {}) {
    if (!address || !token) return false;
    this.current = { address: String(address), token: String(token) };
    const encrypted = this.encrypt(this.current.token);
    if (!encrypted) {
      // No secure storage: keep the pairing for this session only, and say so
      // via unSaved rather than writing a file that loads back as nothing.
      this.unSaved = true;
      return false;
    }
    try {
      this._writeAtomic(JSON.stringify({ address: this.current.address, token: encrypted }));
      this.unSaved = false;
      return true;
    } catch {
      this.unSaved = true;
      return false;
    }
  }

  clear() {
    this.current = null;
    this.unSaved = false;
    try {
      this._writeAtomic(JSON.stringify({ address: '' }));
    } catch { /* unreadable next time reads as no target anyway */ }
  }

  /**
   * Apply a pairing lifecycle event. Returns 'saved' | 'cleared' | 'kept'.
   * 'session-ended' must never clear: it fires on remote-control stop and on
   * application shutdown, neither of which unpairs the phone.
   */
  handleLink(phone, reason = 'linked') {
    if (reason === 'unpaired') {
      this.clear();
      return 'cleared';
    }
    if (reason === 'linked' && phone && phone.address && phone.token) {
      this.save(phone);
      return 'saved';
    }
    return 'kept';
  }
}

module.exports = { BriefcaseTargetStore };
