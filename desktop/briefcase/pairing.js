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
  } = {}) {
    this.file = file;
    this.encrypt = encrypt;
    this.decrypt = decrypt;
    this.readFile = readFile;
    this.writeFile = writeFile;
    this.current = null;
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
    if (!address || !token) return;
    this.current = { address: String(address), token: String(token) };
    try {
      this.writeFile(this.file, JSON.stringify({ address: this.current.address, token: this.encrypt(this.current.token) }));
    } catch { /* this session still syncs; the next link saves again */ }
  }

  clear() {
    this.current = null;
    try {
      this.writeFile(this.file, JSON.stringify({ address: '' }));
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
