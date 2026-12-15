'use strict';
/*
 * My Suitcase — the Windows desktop shortcut to the My Briefcase folder.
 * (0.5.2–0.5.3 briefly called it "My Briefcase" too; LEGACY_NAMES below
 * migrates those shortcuts in place. The folder itself never changes name.)
 *
 * A plain .lnk on the user's desktop, pointing at explorer.exe with the
 * briefcase folder as its argument: double-clicking opens the real folder in
 * Explorer, Bridge running or not, and the folder stays an ordinary directory
 * (this module only ever creates/removes the shortcut file itself — never the
 * folder or anything in it).
 *
 * Ownership: a shortcut is ours only if its description carries OWNER_MARKER
 * (the installer.nsh uninstall check looks for the same token). An existing
 * "My Briefcase.lnk" without the marker is somebody else's file: it is never
 * overwritten or deleted; create() reports 'conflict' and the UI offers the
 * alternate name instead. Removing checks ownership the same way.
 *
 * Settings persist in one JSON file: { shortcutEnabled, shortcutName,
 * startupEnabled } — both features on by default, both independently off.
 * The Electron bits (shell.writeShortcutLink/readShortcutLink, login items)
 * are injected, so the logic is testable under plain node with fakes.
 */

const fs = require('fs');
const path = require('path');

const OWNER_MARKER = 'win95-bridge-suitcase-owner-v1';
const OWNER_ID = 'dev.win95.launcher.bridge.suitcase';
const DEFAULT_NAME = 'My Suitcase';
const ALT_NAME = 'My Suitcase (Win95)';
const BACKGROUND_ARG = '--background';
/** 0.5.2–0.5.3 called the shortcut "My Briefcase"; map those names (and their files) forward. */
const LEGACY_NAMES = { 'My Briefcase': 'My Suitcase', 'My Briefcase (Win95)': 'My Suitcase (Win95)' };

class SuitcaseManager {
  constructor({
    settingsFile,
    desktopDir,
    folderDir,
    iconPath,
    explorerPath = path.join(process.env.SystemRoot || 'C:\\Windows', 'explorer.exe'),
    writeLink,
    readLink,
    setLoginItem = null,
    startupSupported = true,
    readFile = (p) => fs.readFileSync(p, 'utf8'),
    writeFile = (p, data) => fs.writeFileSync(p, data),
    exists = (p) => fs.existsSync(p),
    removeFile = (p) => fs.rmSync(p, { force: true }),
  } = {}) {
    this.settingsFile = settingsFile;
    this.desktopDir = desktopDir;
    this.folderDir = folderDir;
    this.iconPath = iconPath;
    this.explorerPath = explorerPath;
    this.writeLink = writeLink;
    this.readLink = readLink;
    this.setLoginItem = setLoginItem;
    this.startupSupported = startupSupported;
    this.readFile = readFile;
    this.writeFile = writeFile;
    this.exists = exists;
    this.removeFile = removeFile;
    this.settings = this._load();
    if (this._nameMigrated) this._save();
  }

  _load() {
    const defaults = { shortcutEnabled: true, shortcutName: DEFAULT_NAME, startupEnabled: true };
    let raw;
    try {
      raw = this.readFile(this.settingsFile);
    } catch {
      return { ...defaults }; // first run: both features on
    }
    try {
      const saved = JSON.parse(raw);
      const savedName = typeof saved.shortcutName === 'string' && saved.shortcutName ? saved.shortcutName : DEFAULT_NAME;
      this._nameMigrated = Boolean(LEGACY_NAMES[savedName]);
      const mapped = LEGACY_NAMES[savedName] || savedName;
      return {
        shortcutEnabled: saved.shortcutEnabled !== false,
        // Only the names this app itself offers are trusted as path components.
        shortcutName: mapped === ALT_NAME || mapped === DEFAULT_NAME ? mapped : DEFAULT_NAME,
        startupEnabled: saved.startupEnabled !== false,
      };
    } catch {
      // Corrupt settings: fall back to OFF rather than silently re-enabling
      // shortcut creation / sign-in startup the user had turned off.
      return { shortcutEnabled: false, shortcutName: DEFAULT_NAME, startupEnabled: false };
    }
  }

  _save() {
    try {
      const tmp = this.settingsFile + '.tmp';
      this.writeFile(tmp, JSON.stringify(this.settings, null, 2) + '\n');
      fs.renameSync(tmp, this.settingsFile);
    } catch { /* settings apply this session regardless */ }
  }

  shortcutPath(name = this.settings.shortcutName) {
    return path.join(this.desktopDir, `${name}.lnk`);
  }

  /** 'owned' | 'foreign' | 'missing' — foreign means "exists, but not ours: hands off". */
  _readExisting(name) {
    const p = this.shortcutPath(name);
    if (!this.exists(p)) return { state: 'missing' };
    try {
      const link = this.readLink(p);
      const owned = (link.description || '').includes(OWNER_MARKER) || link.appUserModelId === OWNER_ID;
      return owned ? { state: 'owned', link } : { state: 'foreign', link };
    } catch {
      return { state: 'foreign' }; // unreadable/invalid .lnk: still not ours to touch
    }
  }

  _write(name, operation = 'create') {
    const ok = this.writeLink(this.shortcutPath(name), operation, {
      target: this.explorerPath,
      args: `"${this.folderDir}"`,
      workingDirectory: this.folderDir,
      description: `My Suitcase — opens ${this.folderDir} (${OWNER_MARKER})`,
      icon: this.iconPath,
      iconIndex: 0,
      appUserModelId: OWNER_ID,
    });
    if (ok === false) throw new Error('Windows refused to create the shortcut.');
  }

  /**
   * Move an owned legacy "My Suitcase" shortcut to the current name.
   * Only ever touches files carrying our owner marker; if the new name is
   * taken by a foreign shortcut, the legacy one is left exactly where it is.
   */
  _migrateLegacyShortcut() {
    const current = this.settings.shortcutName;
    const legacy = Object.keys(LEGACY_NAMES).find((old) => LEGACY_NAMES[old] === current);
    if (!legacy) return;
    if (this._readExisting(legacy).state !== 'owned') return;
    const fresh = this._readExisting(current).state;
    if (fresh === 'foreign') return;
    if (fresh === 'missing') this._write(current, 'create');
    this.removeFile(this.shortcutPath(legacy));
  }

  create(name) {
    try { this._migrateLegacyShortcut(); } catch (e) { console.error('My Briefcase shortcut migration:', e.message); }
    const targetName = name || this.settings.shortcutName;
    const existing = this._readExisting(targetName);
    if (existing.state === 'foreign') return { ok: false, state: 'conflict', name: targetName };
    try {
      // 'create' for a new shortcut, 'update' to refresh our own after an app update;
      // Electron's 'replace' refuses to create a file that is not already there.
      this._write(targetName, existing.state === 'missing' ? 'create' : 'update');
    } catch (e) {
      console.error('My Suitcase shortcut:', e.message);
      return { ok: false, state: 'error', name: targetName, message: e.message };
    }
    if (targetName !== this.settings.shortcutName) {
      const previous = this.settings.shortcutName;
      this.settings.shortcutName = targetName;
      this._save();
      // Renaming moves our shortcut: don't orphan the owned one at the old name.
      if (this._readExisting(previous).state === 'owned') {
        try { this.removeFile(this.shortcutPath(previous)); } catch { /* debris only */ }
      }
    }
    return { ok: true, state: 'owned', name: targetName, created: existing.state === 'missing' };
  }

  createAlternate() {
    return this.create(ALT_NAME);
  }

  remove() {
    const name = this.settings.shortcutName;
    const existing = this._readExisting(name);
    if (existing.state === 'foreign') return { ok: false, state: 'conflict', name };
    if (existing.state === 'owned') {
      this.removeFile(this.shortcutPath(name)); // the shortcut only — never the folder
    }
    // Removal is a decision, not a moment: persist automatic creation as off so
    // the next launch (or restart) does not quietly recreate what was removed.
    // Re-enabling in Settings (setShortcutEnabled(true)) turns it back on.
    this.settings.shortcutEnabled = false;
    this._save();
    return { ok: true, state: existing.state === 'owned' ? 'removed' : 'missing', name };
  }

  /** Launch-time: keep an enabled shortcut present and current. */
  ensureOnLaunch() {
    if (this.settings.shortcutEnabled) this.create();
    return this.status();
  }

  setShortcutEnabled(on) {
    this.settings.shortcutEnabled = !!on;
    this._save();
    if (on) this.create();
    return this.status();
  }

  setStartupEnabled(on) {
    this.settings.startupEnabled = !!on;
    this._save();
    this.applyLoginItem();
    return this.status();
  }

  /** Push the startup setting to Windows (the packaged app gates this to .isPackaged). */
  applyLoginItem() {
    if (this.setLoginItem) {
      try { this.setLoginItem(this.settings.startupEnabled); } catch { /* registry said no */ }
    }
  }

  status() {
    const shortcutState = !this.settings.shortcutEnabled
      ? 'disabled'
      : { owned: 'owned', missing: 'missing', foreign: 'conflict' }[this._readExisting(this.settings.shortcutName).state];
    return {
      shortcutEnabled: this.settings.shortcutEnabled,
      shortcutName: this.settings.shortcutName,
      shortcutState,
      startupEnabled: this.settings.startupEnabled,
      startupSupported: this.startupSupported,
      folderDir: this.folderDir,
      desktopDir: this.desktopDir,
    };
  }
}

module.exports = {
  SuitcaseManager,
  createSuitcaseManager: (opts) => new SuitcaseManager(opts),
  OWNER_MARKER,
  OWNER_ID,
  DEFAULT_NAME,
  ALT_NAME,
  BACKGROUND_ARG,
};
