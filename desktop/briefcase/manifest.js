'use strict';
/*
 * My Briefcase — the pure half of two-way sync: folder scans and the three-way plan.
 *
 * A scan is a Map of relative paths ("docs/report.txt", forward slashes) to
 * { dir, size, mtime, hash }. Hash is SHA-256 hex for files, null for folders.
 * The plan is a pure function of (base, local, remote): base is the last state both
 * sides agreed on, so one-sided changes propagate, deletions propagate, and when
 * both sides changed the same thing differently neither version is discarded —
 * the PC's stays put and the phone's is kept beside it as a "(conflict …)" copy.
 * Renames are detected (a vanished path and a new path with the same content,
 * folders by their whole subtree) so a move is a move, not a delete plus a copy.
 */

const fs = require('fs');
const path = require('path');
const crypto = require('crypto');

/** Names sync never touches: dotfiles (Recycle Bin, our temp downloads) and in-flight uploads/backups. */
const isExcludedName = (name) =>
  name.startsWith('.') || name.endsWith('.briefcase-part') || name.endsWith('.briefcase-backup') || name.endsWith('.win95-bc-backup');

/**
 * Is [rel] a safe briefcase-relative path? Sync paths are always relative, '/'-separated,
 * and inside the root. Anything absolute, drive- or UNC-prefixed, backslash-bearing,
 * dot-segmented, empty-segmented or NUL-bearing is refused — the PC validates every
 * path the phone's manifest offers before it touches the local disk, and the phone
 * enforces the same boundary canonical-side (FileTransfer.requireBriefcase).
 */
const WINDOWS_RESERVED = /^(con|prn|aux|nul|com[1-9]|lpt[1-9])(\..*)?$/i;

function validateRelPath(rel) {
  if (typeof rel !== 'string' || rel.length === 0) return false;
  if (rel.includes('\0') || rel.includes('\\')) return false;
  if (rel.startsWith('/') || /^[a-zA-Z][a-zA-Z0-9+.-]*:/.test(rel)) return false; // absolute or drive/scheme
  // Per-segment Windows hazards Android permits but NTFS/Win32 aliases or refuses:
  // illegal chars, trailing dot/space, reserved device names, control chars.
  return rel.split('/').every((seg) =>
    seg.length > 0 && seg.length <= 255 && seg !== '.' && seg !== '..' &&
    !/[<>:"|?*\x00-\x1f]/.test(seg) && !/[. ]$/.test(seg) && !WINDOWS_RESERVED.test(seg));
}

function hashFile(abs) {
  return new Promise((resolve, reject) => {
    const h = crypto.createHash('sha256');
    const s = fs.createReadStream(abs);
    s.on('data', (d) => h.update(d));
    s.on('end', () => resolve(h.digest('hex')));
    s.on('error', reject);
  });
}

/**
 * Scan a local briefcase folder. [cache] maps path -> {size, mtime, hash} and is
 * updated in place, so unchanged large files are not re-hashed on every scan;
 * pass { rehashAll: true } for a full content verification pass (the engine does
 * this periodically, and watch events invalidate individual cache entries — a
 * size+mtime cache alone can miss an edit that preserves both).
 *
 * Returns { entries, errors, complete }. complete is false when anything in the
 * intended root could not be listed or hashed — callers must not treat such a
 * scan as authoritative (in particular, never as "the folder is empty").
 * Unreadable files are included with hash null and named in [errors].
 */
async function scanLocal(rootAbs, cache = new Map(), { rehashAll = false } = {}) {
  const entries = new Map();
  const errors = [];
  async function walk(absDir, relDir) {
    let names;
    try {
      names = fs.readdirSync(absDir);
    } catch (e) {
      errors.push(`${relDir || '(briefcase)'}: ${e.message}`);
      return;
    }
    for (const name of names.sort()) {
      if (isExcludedName(name)) continue;
      const rel = relDir ? `${relDir}/${name}` : name;
      const abs = path.join(absDir, name);
      let st;
      try {
        st = fs.lstatSync(abs);
      } catch (e) {
        errors.push(`${rel}: ${e.message}`);
        continue;
      }
      if (st.isSymbolicLink()) {
        // Never follow one, and don't silently omit it either: an omitted entry
        // looks like a deletion. An incomplete scan pauses sync instead.
        errors.push(`${rel}: symbolic links are not synced`);
        continue;
      }
      const mtime = Math.round(st.mtimeMs);
      if (st.isDirectory()) {
        entries.set(rel, { dir: true, size: 0, mtime, hash: null });
        await walk(abs, rel);
      } else if (st.isFile()) {
        let hash = null;
        const hit = cache.get(rel);
        if (!rehashAll && hit && hit.size === st.size && hit.mtime === mtime) {
          hash = hit.hash;
        } else {
          try {
            hash = await hashFile(abs);
            // Re-stat after hashing: if the file changed while we read it, the hash
            // may be torn — report it unusable (incomplete scan) instead of caching it.
            const after = fs.lstatSync(abs);
            if (after.size !== st.size || Math.round(after.mtimeMs) !== mtime) {
              errors.push(`${rel}: changed while hashing`);
              hash = null;
            } else {
              cache.set(rel, { size: st.size, mtime, hash });
            }
          } catch (e) {
            errors.push(`${rel}: ${e.message}`);
            hash = null;
          }
        }
        entries.set(rel, { dir: false, size: st.size, mtime, hash });
      }
    }
  }
  await walk(rootAbs, '');
  // Forget cache entries for files that are gone, so the map stays briefcase-sized.
  for (const k of [...cache.keys()]) if (!entries.has(k)) cache.delete(k);
  return { entries, errors, complete: errors.length === 0 };
}

const pad2 = (n) => String(n).padStart(2, '0');

/** "report (conflict phone 20260830-121500).txt" — a name that cannot collide with the original. */
function conflictNameFor(rel, taken, now = new Date(), label = 'phone') {
  const slash = rel.lastIndexOf('/');
  const dir = slash >= 0 ? rel.slice(0, slash + 1) : '';
  const name = slash >= 0 ? rel.slice(slash + 1) : rel;
  const dot = name.lastIndexOf('.');
  const stem = dot > 0 ? name.slice(0, dot) : name;
  const ext = dot > 0 ? name.slice(dot) : '';
  const stamp = `${now.getFullYear()}${pad2(now.getMonth() + 1)}${pad2(now.getDate())}-${pad2(now.getHours())}${pad2(now.getMinutes())}${pad2(now.getSeconds())}`;
  let candidate = `${dir}${stem} (conflict ${label} ${stamp})${ext}`;
  for (let n = 2; taken.has(candidate); n++) candidate = `${dir}${stem} (conflict ${label} ${stamp}) (${n})${ext}`;
  return candidate;
}

/** Same content? Hash decides for files when both sides have one; folders compare by type only. */
function sameContent(a, b) {
  if (!a || !b) return false;
  if (a.dir || b.dir) return a.dir && b.dir;
  if (a.hash && b.hash) return a.hash === b.hash;
  return a.size === b.size && a.mtime === b.mtime;
}

const depthOf = (p) => p.split('/').length;
const byDepthAsc = (a, b) => depthOf(a) - depthOf(b) || (a < b ? -1 : 1);
const byDepthDesc = (a, b) => depthOf(b) - depthOf(a) || (a < b ? -1 : 1);
const isUnder = (p, prefix) => p === prefix || p.startsWith(prefix + '/');

/** Move every entry at/under [from] in [map] to the same relative place under [to]. */
function remapInPlace(map, from, to) {
  const moved = [];
  for (const [k, v] of map) {
    if (isUnder(k, from)) moved.push([k, v]);
  }
  for (const [k] of moved) map.delete(k);
  for (const [k, v] of moved) map.set(to + k.slice(from.length), v);
}

/** "sub/file.txt|<hash>" lines for everything under [root] in [map], for rename matching. */
function subtreeSignature(map, root) {
  const lines = [];
  for (const [p, e] of map) {
    if (p.startsWith(root + '/')) lines.push(`${p.slice(root.length + 1)}|${e.dir ? 'dir' : e.hash || `${e.size}:${e.mtime}`}`);
  }
  return lines.sort().join('\n');
}

/**
 * Conditional-operation expectations (v0.5.4): every destructive op carries the
 * destination state it was planned against, so execution can refuse to overwrite
 * or delete a newer version that appeared after scanning.
 *   file:    { kind:'file', hash, size, mtime }   (hash is authoritative)
 *   dir:     { kind:'dir', fingerprint }          (sha256 over sorted "rel:hash:size" lines)
 *   absent:  { kind:'absent' }
 * The same fingerprint algorithm runs on the phone (FileTransfer.fingerprint).
 */
function fingerprintEntries(entries) {
  const sorted = [...entries].sort((a, b) => (a.path < b.path ? -1 : a.path > b.path ? 1 : 0));
  const lines = sorted.map((e) => `${e.path}:${e.dir ? 'dir' : e.hash || ''}:${e.size}`);
  return crypto.createHash('sha256').update(lines.join('\n')).digest('hex');
}

function subtreeEntriesOf(map, root) {
  const out = [];
  for (const [p, e] of map) {
    if (p.startsWith(root + '/')) out.push({ path: p.slice(root.length + 1), dir: e.dir, size: e.size, hash: e.hash || null });
  }
  return out;
}

function expectForEntry(map, p) {
  const e = map.get(p);
  if (!e) return { kind: 'absent' };
  if (e.dir) return { kind: 'dir', fingerprint: fingerprintEntries(subtreeEntriesOf(map, p)) };
  return { kind: 'file', hash: e.hash || null, size: e.size, mtime: e.mtime };
}

function fingerprintFromScan(map, p) {
  return fingerprintEntries(subtreeEntriesOf(map, p));
}

/**
 * Plan one reconciliation. [base]/[local]/[remote] are scan Maps.
 * Returns { ops, nextBase, conflicts } where ops run in a safe order:
 * renames, conflict-preservation copies, mkdirs, other writes, deletes.
 * A write op is { kind:'write', side, path, srcSide, srcPath, entry, conflict } —
 * content travels from srcSide:srcPath to side:path.
 */
function planSync(baseIn, localIn, remoteIn, { now = new Date(), remoteLabel = 'phone' } = {}) {
  const B = new Map(baseIn);
  const L = new Map(localIn);
  const R = new Map(remoteIn); // may be virtually renamed below; this is the "real" remote
  const ops = [];
  const conflicts = [];

  // ---- rename detection -------------------------------------------------
  // A rename on side S: a base path vanished from S (unchanged on the other side)
  // and a new path appeared on S with identical content/subtree. Pair them and
  // virtually rename the other side + base, so the rest of the plan sees no change.
  function detectRenames(changed, other, changedSide) {
    const otherSide = changedSide === 'local' ? 'remote' : 'local';
    // Subtree signatures are cached per path and only invalidated for paths a
    // remap touches (at/under/above the moved pair) — recomputing them all on
    // every pairing made large moved trees quadratic.
    const sigCacheB = new Map();
    const sigCacheChanged = new Map();
    const sigOf = (cache, map, p) => {
      if (!cache.has(p)) cache.set(p, subtreeSignature(map, p));
      return cache.get(p);
    };
    const invalidateSigs = (from, to) => {
      for (const cache of [sigCacheB, sigCacheChanged]) {
        for (const k of [...cache.keys()]) {
          if (isUnder(k, from) || isUnder(from, k) || isUnder(k, to) || isUnder(to, k)) cache.delete(k);
        }
      }
    };
    for (let guard = 0; guard < 10000; guard++) {
      // Folders first (shallowest), one pair at a time, then files.
      const goneDirs = [...B.keys()].filter((p) => B.get(p).dir && !changed.has(p) && other.has(p) && sameContent(other.get(p), B.get(p)));
      const newDirs = [...changed.keys()].filter((p) => changed.get(p).dir && !B.has(p) && !other.has(p));
      // The same name with other capitals is a rename even if the file was edited too, or has twins.
      // Taken for a new file plus a deleted one, a phone or PC that ignores capitals would write the
      // new one over the old and then delete it.
      let paired = null;
      const added = new Map([...changed.keys()].filter((q) => !B.has(q) && !other.has(q)).map((q) => [q.toLowerCase(), q]));
      if (added.size) {
        const gone = [...B.keys()].filter((p) => !changed.has(p) && other.has(p) && added.has(p.toLowerCase())).sort(byDepthAsc);
        for (const p of gone) {
          const q = added.get(p.toLowerCase());
          if (other.get(p).dir === changed.get(q).dir && B.get(p).dir === changed.get(q).dir) { paired = { from: p, to: q }; break; }
        }
      }
      const bySig = new Map();
      for (const p of goneDirs) {
        const sig = sigOf(sigCacheB, B, p);
        if (!bySig.has(sig)) bySig.set(sig, []);
        bySig.get(sig).push(p);
      }
      const addedBySig = new Map();
      for (const q of newDirs) {
        const sig = sigOf(sigCacheChanged, changed, q);
        if (!addedBySig.has(sig)) addedBySig.set(sig, []);
        addedBySig.get(sig).push(q);
      }
      goneDirs.sort(byDepthAsc);
      for (const p of paired ? [] : goneDirs) {
        const sig = sigOf(sigCacheB, B, p);
        const froms = bySig.get(sig);
        const tos = addedBySig.get(sig) || [];
        // An empty folder matches every empty folder; only trust a unique pairing.
        if (froms.length === 1 && tos.length === 1) { paired = { from: p, to: tos[0] }; break; }
      }
      if (!paired) {
        const goneFiles = [...B.entries()].filter(([p, e]) => !e.dir && e.hash && !changed.has(p) && other.has(p) && sameContent(other.get(p), e));
        const addedByHash = new Map();
        for (const [q, e] of changed) {
          if (e.dir || !e.hash || B.has(q) || other.has(q)) continue;
          if (!addedByHash.has(e.hash)) addedByHash.set(e.hash, []);
          addedByHash.get(e.hash).push(q);
        }
        const goneByHash = new Map();
        for (const [p, e] of goneFiles) {
          if (!goneByHash.has(e.hash)) goneByHash.set(e.hash, []);
          goneByHash.get(e.hash).push(p);
        }
        for (const [p, e] of goneFiles.sort((a, b) => (a[0] < b[0] ? -1 : 1))) {
          const froms = goneByHash.get(e.hash);
          const tos = addedByHash.get(e.hash) || [];
          if (froms.length === 1 && tos.length === 1) { paired = { from: p, to: tos[0] }; break; }
        }
      }
      if (!paired) return;
      ops.push({
        kind: 'rename', side: otherSide, from: paired.from, to: paired.to,
        expectSrc: expectForEntry(other, paired.from),
      });
      remapInPlace(other, paired.from, paired.to);
      remapInPlace(B, paired.from, paired.to);
      invalidateSigs(paired.from, paired.to);
      // The changed side already has the new path; nothing to remap there.
    }
  }
  detectRenames(L, R, 'local');
  detectRenames(R, L, 'remote');

  // ---- file-vs-folder clashes where both sides diverged ------------------
  // The PC's entry keeps the name; the phone's file (or whole folder subtree) is
  // remapped to a conflict name in R2, so it survives as a copy instead of
  // being overwritten by the mkdir/write that replaces it.
  const R2 = new Map(R); // remote as seen by the final-state builder
  const remoteOrigPath = new Map(); // R2 path -> path on the real remote
  for (const p of R2.keys()) remoteOrigPath.set(p, p);
  const conflictCopies = new Set(); // final paths that are preserved conflict copies
  const taken = new Set([...B.keys(), ...L.keys(), ...R.keys()]);
  const clashPaths = [...L.keys()].filter((p) => R.has(p) && L.get(p).dir !== R.get(p).dir).sort(byDepthAsc);
  for (const p of clashPaths) {
    const b = B.get(p);
    const divergedBoth = !b || (!sameContent(L.get(p), b) && !sameContent(R.get(p), b));
    if (!divergedBoth) continue; // one-sided type change: it simply propagates
    const cp = conflictNameFor(p, taken, now, remoteLabel);
    taken.add(cp);
    conflictCopies.add(cp);
    conflicts.push({ path: p, conflictPath: cp, kind: 'type-clash' });
    const moved = [...R2.entries()].filter(([k]) => isUnder(k, p));
    for (const [k, v] of moved) {
      R2.delete(k);
      const nk = cp + k.slice(p.length);
      R2.set(nk, v);
      remoteOrigPath.set(nk, k);
      taken.add(nk);
    }
  }

  // ---- build the final agreed state --------------------------------------
  const F = new Map(); // path -> { entry, srcSide, srcPath }
  const put = (p, entry, srcSide, srcPath) => F.set(p, { entry: { ...entry }, srcSide, srcPath });
  const allPaths = [...new Set([...B.keys(), ...L.keys(), ...R2.keys()])].sort(byDepthAsc);
  for (const p of allPaths) {
    const b = B.get(p);
    const l = L.get(p);
    const r = R2.get(p);
    if (l && r) {
      if (l.dir !== r.dir) {
        // One-sided type change (both-diverged was remapped above): the changed side wins.
        if (b && sameContent(l, b)) put(p, r, 'remote', remoteOrigPath.get(p) || p);
        else put(p, l, 'local', p);
      } else if (l.dir) {
        put(p, l, 'local', p);
      } else if (b) {
        const lc = sameContent(l, b);
        const rc = sameContent(r, b);
        if (!lc && rc) put(p, l, 'local', p); // only the PC changed it
        else if (lc && !rc) put(p, r, 'remote', remoteOrigPath.get(p) || p); // only the phone changed it
        else if (!lc && !rc && !sameContent(l, r)) {
          const cp = conflictNameFor(p, taken, now, remoteLabel);
          taken.add(cp);
          conflictCopies.add(cp);
          conflicts.push({ path: p, conflictPath: cp, kind: 'both-modified' });
          put(p, l, 'local', p); // PC version keeps the name…
          put(cp, r, 'remote', remoteOrigPath.get(p) || p); // …phone version is preserved beside it
        } else put(p, l, 'local', p); // unchanged, or both changed to the same thing
      } else if (sameContent(l, r)) {
        put(p, l, 'local', p); // both created it identically
      } else {
        const cp = conflictNameFor(p, taken, now, remoteLabel);
        taken.add(cp);
        conflictCopies.add(cp);
        conflicts.push({ path: p, conflictPath: cp, kind: 'both-created' });
        put(p, l, 'local', p);
        put(cp, r, 'remote', remoteOrigPath.get(p) || p);
      }
    } else if (l) {
      // Only on the PC: new, or the phone deleted it.
      if (!b || !sameContent(l, b)) put(p, l, 'local', p); // phone's deletion of an unchanged file wins
    } else if (r) {
      if (!b || !sameContent(r, b)) put(p, r, 'remote', remoteOrigPath.get(p) || p);
    }
    // in neither: deleted on both sides — nothing survives.
  }

  // Every ancestor of a surviving entry survives as a folder, and nothing can
  // live underneath a surviving file.
  const preservedRoot = new Map(); // replaced-folder ancestor -> its conflict sibling root
  for (const p of [...F.keys()].sort(byDepthAsc)) {
    const parts = p.split('/');
    let ok = true;
    for (let i = 1; i < parts.length; i++) {
      const anc = parts.slice(0, i).join('/');
      const f = F.get(anc);
      if (f && !f.entry.dir) { ok = false; break; }
      if (!f) {
        const srcSide = L.has(anc) ? 'local' : R2.has(anc) ? 'remote' : F.get(p).srcSide;
        const srcEntry = (srcSide === 'local' ? L : R2).get(anc);
        put(anc, srcEntry || { dir: true, size: 0, mtime: 0, hash: null }, srcSide,
          srcSide === 'remote' ? remoteOrigPath.get(anc) || anc : anc);
      }
    }
    if (!ok) {
      // p lives under a path that survives as a file: dropping it silently would
      // destroy a diverged edit. Preserve files under a conflict sibling of that
      // ancestor ("docs (conflict …)/a.txt" beside the file "docs").
      const dropped = F.get(p);
      F.delete(p);
      if (dropped && !dropped.entry.dir) {
        const parts2 = p.split('/');
        let anc = p;
        for (let i = 1; i < parts2.length; i++) {
          const a = parts2.slice(0, i).join('/');
          if (F.get(a) && !F.get(a).entry.dir) { anc = a; break; }
        }
        if (!preservedRoot.has(anc)) {
          const root = conflictNameFor(anc, taken, now, remoteLabel);
          taken.add(root);
          preservedRoot.set(anc, root);
        }
        const cp = preservedRoot.get(anc) + p.slice(anc.length);
        taken.add(cp);
        conflictCopies.add(cp);
        conflicts.push({ path: p, conflictPath: cp, kind: 'replaced-folder' });
        put(cp, dropped.entry, dropped.srcSide, dropped.srcPath);
      }
    }
  }

  // ---- diff each side against the final state ----------------------------
  const mkdirs = [];
  const writes = [];
  const deletes = [];
  const sides = [
    { side: 'local', current: L },
    { side: 'remote', current: R },
  ];
  for (const { side, current } of sides) {
    for (const [p, f] of F) {
      const cur = current.get(p);
      if (cur && sameContent(cur, f.entry)) continue;
      if (f.entry.dir) {
        mkdirs.push({ kind: 'mkdir', side, path: p, expectDest: expectForEntry(current, p) });
      } else {
        writes.push({
          kind: 'write', side, path: p, srcSide: f.srcSide, srcPath: f.srcPath, entry: f.entry,
          expectDest: expectForEntry(current, p),
          conflict: conflictCopies.has(p) && !(f.srcSide === side && f.srcPath === p),
        });
      }
    }
    for (const p of current.keys()) {
      if (!F.has(p)) deletes.push({ kind: 'delete', side, path: p, entry: current.get(p), expect: expectForEntry(current, p) });
    }
  }
  const isConflictWrite = (o) => o.kind === 'write' && o.conflict;
  ops.push(
    ...writes.filter(isConflictWrite).sort((a, b) => (a.path < b.path ? -1 : 1)),
    ...mkdirs.sort((a, b) => byDepthAsc(a.path, b.path)),
    // Downloads (writes to local) before uploads, so a conflict copy is safely
    // home before the phone original it came from is overwritten.
    ...writes.filter((o) => !isConflictWrite(o) && o.side === 'local'),
    ...writes.filter((o) => !isConflictWrite(o) && o.side === 'remote'),
    ...deletes.sort((a, b) => byDepthDesc(a.path, b.path)),
  );

  const nextBase = new Map();
  for (const [p, f] of F) nextBase.set(p, f.entry);
  return { ops, nextBase, conflicts };
}

module.exports = { scanLocal, hashFile, conflictNameFor, sameContent, planSync, isExcludedName, validateRelPath, fingerprintEntries, fingerprintFromScan, expectForEntry };
