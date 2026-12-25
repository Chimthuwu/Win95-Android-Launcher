# Win95 Android Launcher — Product Roadmap

Companion to `docs/PROJECT_AUDIT.md` (2026-12-25). Batches are deliberately sized for one focused implementation session each. Guiding rule: **protect the user's files and arrangement first, then polish the Win95 identity, then add.** Nothing here recommends a rewrite — the codebase's incremental architecture (single ViewModel, prefs-backed config, state-based briefcase) is sound and worth keeping.

**Frozen on 2026-12-26.** Everything not marked as implemented (Batches 3.5, 3.6, and all of Phases 4 and 5) is deferred and kept for reference only: this is not a queue. Until further notice only confirmed bugs, regressions, security defects and measured performance problems are worked on. What is left before the release is in `todo.md`.

---

## Phase 1 — Reliability and security (do first)

**Batch 1.1 — Shortcuts must not disappear on their own (audit D1/S1, P1)** — *implemented 2026-12-25; on-device check pending (steps in `todo.md`).*
- Never prune a shortcut on the 3-miss streak alone: require a positive "package really gone" check (`PackageManager.getPackageInfo` / `LauncherApps` resolve), and for work-profile ids (`@…`) require an explicit removed/unavailable callback.
- Commit partial catalogues only when every profile that was queried succeeded (treat failed profiles as "unknown", not "missing").
- Reuse: `AppCatalog.kt` prune logic, `missingStreaks`, `AppCatalogTest` patterns.
- Done when: a work profile paused across arbitrarily many refreshes keeps its shortcuts; a truly uninstalled app's shortcut still disappears.
- Verify: new `AppCatalogTest` cases; on-device work-profile toggle when a phone is available.

**Batch 1.2 — BridgeGuard that survives real Wi-Fi (D2, P2)** — *implemented 2026-12-25; on-device check pending (steps in `todo.md`).*
- As built: no grace with the server open. It closes at once and reopens by itself, so a running session reconnects rather than continues.
- Debounce the "left the Wi-Fi" trip (e.g. 20–30 s grace with a reconnect re-check); auto-restore the bridge when the home identity returns within that window.
- Keep the fail-closed behaviour for genuinely different networks.
- Reuse: `BridgeGuard.kt` callback plumbing; add a capability-flap test double.
- Done when: a Wi-Fi blip neither kills a running edit session nor requires manual re-enable, and switching to a foreign network still shuts the bridge down.

**Batch 1.3 — Update download integrity (D4, P2)** — *implemented 2026-12-25; on-device check pending (steps in `todo.md`).*
- Cap download size (abort above ~512 MB), verify a SHA-256 published in `version.json` before staging, delete partial files on failure.
- Reuse: `Updater.kt` `download()`, `WindowsUpdate.kt` single-flight; `tools/release.mjs` writes `version.json` already — extend its schema.
- Done when: an interrupted/oversized download cleans up and the next attempt succeeds; tampered bytes are refused before any install session is created.

**Batch 1.4 — Guard honesty + docs (D3, D8, P2/P3)** — *done 2026-12-25 (D3's on-device check pending).*
- Document the identity-equivalence limitation of `BridgeGuard.identity()` next to the toggle; add a cheap paired-PC reachability re-check on identity match (no new permissions).
- Fix README line 159 (grid shrink claim) to describe per-orientation layouts.
- Done when: docs match behaviour; a second network with the same L3 config triggers a reachability re-check before the bridge keeps running.

## Phase 2 — Existing feature completion and visual polish

**Batch 2.1 — TalkBack support (A1, P2)** — *implemented 2026-12-25; "done when" needs TalkBack on a phone (steps in `todo.md`).*
- Add `semantics`/`contentDescription` to desktop icons, taskbar buttons, Start Menu entries (Start Menu already has one — extend the pattern), window chrome, Active Desktop controls.
- Done when: every actionable element has a label and TalkBack can launch an app, close a window, and toggle an Active Desktop module.

**Batch 2.2 — Small correctness sweep (D5, D6, D7, P3)** — *implemented 2026-12-25, including the Windows test fixes; phone check and Worker deployment pending.*
- Notepad: flush the pending save in `onCleared()`.
- Renames: allow case-only renames when canonical paths match (Files + FileTransfer).
- Cloudflare worker: prune expired rate entries instead of wiping the map.
- RecycleBin/RecycleBinTest + BridgeSecurityTest: make the suites green on Windows (`Assume.isPosix` or `Files.move(REPLACE_EXISTING)`) without changing Android behaviour — optional but keeps local runs clean.

**Batch 2.3 — Media Player completion (A2, P3)** — *implemented 2026-12-25; "done when" needs real players on a phone (steps in `todo.md`). Next: Batch 3.1.*
- Keep seek hidden for duration-less sessions; for sessions that do report duration, surface a working scrub. Investigate `MediaController.seekTo` gating already present in `media/MediaSessions.kt`.
- Done when: Spotify-like apps scrub; apps without duration still show elapsed time only.

## Phase 3 — Daily-use improvements

**Batch 3.1 — Layout safety net (new)** — *implemented 2026-12-26; still to be tried on a phone (steps in `todo.md`). Next: Batch 3.2.*
- "Arrange Icons" (auto-arrange + align-to-grid) in the desktop context menu, plus a `KEY_GRID_LAYOUTS`-sparing layout backup/restore (export/import one JSON through My Briefcase or a file picker).
- Reuse: `DesktopGrid` lineUp/firstFree, existing carry plumbing, `ui/Desktop.kt` context menu.
- Benefit: users regain confidence after any experimentation. Effort: small.

**Batch 3.2 — Transfer activity window (new)** — *implemented 2026-12-26; still to be tried with a phone and PC (steps in `todo.md`), and the PC app needs a release for the sync part. Next: Batch 3.3.*
- A visible "Copying…" window (Win95 file-copy style with the flying-paper animation) fed by the bridge's existing op-queue progress, for both My Briefcase sync and APK transfers.
- Reuse: `FileTransfer` op queue, `WinKind` window stack, `Art` pixel assets.
- Benefit: the current sync is silent; users can't tell progress from a hang. Effort: medium.

**Batch 3.3 — Find Files (new)** — *implemented 2026-12-26; still to be tried on a phone (steps 8 and 18 in `todo.md`). Pinning a result to the desktop was left out: there are no file shortcuts yet (Batch 3.6).*
- Index-free search over the storage root (name + date + size filters), presented as the classic Find window; results can be opened, pinned, or shown in folder.
- Reuse: `Files.kt` browse, `Explorer.kt` list UI. Effort: small-medium. No background service (Android restrictions respected).

**Batch 3.4 — Calculator + Character Map (new)** — *implemented 2026-12-26; still to be tried on a phone (after step 9 and in step 21 in `todo.md`, which also lists what was left out of the originals).*
- Two tiny utilities in the WinKind window system, matching the aesthetic; zero permissions. Character Map inserts into Notepad via clipboard.
- Effort: small each; high nostalgia-per-line ratio.

**Batch 3.5 — Copy, Cut and Paste in Explorer** — *done 2026-12-26, at the user's request: one file or folder at a time, also in My Briefcase, with Add Files...; not in Find Files*
- For files and folders in My Documents and in Find's results. Pasting must never overwrite silently, must survive being interrupted (staged writes as in `FileTransfer`), show the Copying window, and refuse a folder into itself.
- Effort: medium. Not started.

**Batch 3.6 — Shortcuts to files on the desktop (deferred from 3.3)** — *deferred*
- Needs a new kind of desktop item, also in folders, layout backup and Auto Arrange. A file that is gone must keep its shortcut with a clear message, as D1 does for programs.
- Effort: small-medium. Not started.

## Phase 4 — Expanded PC integration

**Batch 4.1 — Multiple trusted PCs (new)** — *deferred*
- Generalise the single paired PC (prefs `KEY_PC_*` in `win95_secret.xml`) to a small list; PC side already has a device allowlist concept in the relay. Migration: treat the existing entry as the first list member.
- Effort: medium; touches pairing, BridgeGuard, Network Neighborhood UI. Verify no regression to the current single-PC path (`PcLinkTest`).

**Batch 4.2 — Briefcase version history + deleted-file recovery (new, the highest-value data-safety feature)** — *deferred*
- Keep N previous versions per changed file in a phone-side `Briefcase History` folder (size-capped, LRU); the PC-side permanent `rm` then always has a phone-side counterpart. Surface "Restore previous versions" in the Recycle Bin window and Explorer properties.
- Reuse: `RecycleBin` patterns, `manifest.js` base snapshots, `FileTransfer` staged writes.
- Benefit: closes the one real irreversibility gap in the briefcase (audit §5). Effort: medium.

**Batch 4.3 — PC resource monitoring in Active Desktop (new)** — *deferred*
- The bridge already talks to the PC; add a lightweight "PC stats" module (CPU/RAM/disk text meters) served over the existing authenticated socket; degrade to "PC unreachable" gracefully.
- Reuse: Active Desktop System Monitor body, `bridge/Bridge.kt` snapshot protocol. Effort: small-medium. Keep the 2 s cadence only while visible (same pattern as the phone-side monitor).

**Batch 4.4 — Share-sheet integration (new)** — *deferred*
- Register as a share target to send files/text into My Briefcase or the paired PC's clipboard. No new permissions (share sheet only).
- Effort: small. Benefit: closes the "phone → PC" quick-send gap without any new protocol.

## Phase 5 — Nostalgia and optional enhancements

**Batch 5.1 — Flying Windows screensaver (spec already written)** — *deferred*
- Implement the pending handoff in `AGENT_HANDOFF.md` (idle timeout in Control Panel, dimmed wallpaper, 30–80 tumbling logos, tap to wake). Zero new permissions, pure `PixelArt` + `ActiveDesktopConfig`.
- Only after Phase 1 ships — a screensaver must never fire mid-transfer (check bridge/briefcase activity before dimming).

**Batch 5.2 — ScanDisk-style lost-cluster audit (spec already written)** — *deferred*
- Implement the pending handoff: blue-screen audit of orphaned catalogue entries and grid holes, Quick/Thorough consent modes, VERIFY list. Built strictly on `AppCatalog`/`DesktopGrid`/`Diag`/`RecycleBin`.

**Batch 5.3 — Games: FreeCell, then Reversi (new)** — *deferred*
- FreeCell is the natural third card game (reuses `SolitaireWindow.kt` engine patterns); Reversi is small and self-contained. Skip Hearts (4-player AI cost/benefit is poor).
- Effort: medium each.

**Batch 5.4 — Sound schemes + shutdown screen (new, opt-in)** — *deferred*
- Tiny `SoundPool` startup/shutdown/error blips behind a Control Panel toggle, default off. Respect the project's zero-audio-dependency history (`AGENT_HANDOFF.md` non-goal applies to Flying Windows only; make this its own opt-in).
- Effort: small. P3.

**Batch 5.5 — Explicitly deferred:** remote audio (WebRTC capture complexity, marginal benefit), CRT effects (performance cost on low-end phones), virtual floppy interactions (novelty, low utility), weather/RSS modules (maintenance burden for little identity gain), multi-desktop pages (grid layouts already scale to a 7×10 grid; revisit only if a user actually fills it).

---

## Five highest-value new features (independent of defect remediation)

1. **Briefcase version history + deleted-file recovery (4.2)** — the only place the ecosystem can still destroy data irreversibly; the feature directly serves "file safety is more important than more sync features". Effort: medium; reuses RecycleBin + manifest base snapshots. Limitations: storage quota needs a cap UI. Security: history stays inside the briefcase scope, inherits all existing containment.
2. **Transfer activity window (3.2)** — *done 2026-12-26* — converts every silent sync into visible, interruptible progress; the most requested-feeling gap for daily use. Effort: medium; reuses the op queue + window system.
3. **Layout safety net: auto-arrange + layout backup/restore (3.1)** — *done 2026-12-26* — cheap insurance that makes users willing to customise at all. Effort: small.
4. **Multiple trusted PCs (4.1)** — the single most common real-world constraint of the current one-PC design (desktop + laptop). Effort: medium; must not weaken pairing (new entries always via on-screen code on the same network).
5. **Find Files (3.3)** — *done 2026-12-26* — genuine daily utility, high nostalgia value, near-zero risk, reuses existing UI kit. Effort: small-medium.

## Practical next implementation prompt (historical)

*(Done 2026-12-25, as are 1.2, 1.3 and the D3 part of 1.4.)*

> In `Z:\GITHUB\_APPS\Win95 Android Launcher` (branch `main`), implement **Batch 1.1 from docs/PRODUCT_ROADMAP.md**: stop streak-based pruning from ever removing a shortcut whose package is still resolvable. Concretely: in `AppCatalog.kt`/`LauncherViewModel.kt`, before a streak prune, positively confirm the package is gone via `PackageManager.getPackageInfo` (and for work-profile ids starting with `@`, prune only on an explicit removed/unavailable package callback, never on streaks alone); treat a failed per-profile catalogue load as "profile unknown" so a partial list never counts as evidence of removal. Add unit tests to `AppCatalogTest.kt` covering: (a) three consecutive misses with the package still installed → shortcut retained; (b) confirmed uninstall → shortcut pruned; (c) work-profile id missing across refreshes with no removal callback → retained. Keep all existing behaviour otherwise, run `gradle :app:testDebugUnitTest` and the desktop suite unchanged, and commit as `fix(launcher): never prune shortcuts for packages that still exist`.

*End of roadmap. The audit (docs/PROJECT_AUDIT.md) remains the source of truth for severities, evidence and verification criteria.*
