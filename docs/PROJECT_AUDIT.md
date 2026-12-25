# Win95 Android Launcher — Project Audit

Date: 2026-12-25 · Auditor scope: local tree at `Z:\GITHUB\_APPS\Win95 Android Launcher`, compared against `https://github.com/Chimthuwu/Win95-Android-Launcher`.

Legend: **P0** critical · **P1** significant reliability/security/core issue · **P2** quality/maintainability/performance/usability · **P3** polish/optional.
Confidence: *high* = code-verified and reasoned through; *medium* = code-verified, reproduction not executed; *low* = inferred.
Nothing was modified, deleted, committed or deployed during this audit.

---

## 1. Local and remote repository state

| Item | State |
|---|---|
| Branch / HEAD | `main` @ `09a10d8` ("docs: record pending Active Desktop feature handoffs") |
| Remote sync | `git ls-remote origin main` = `09a10d85748688eaa1616c28df378d09bc5f4b72` — local main == origin/main, 0 ahead / 0 behind |
| Working tree | Clean. No staged, unstaged or uncommitted *source* changes; no stashes |
| Other branches | `remote-pc-and-games` (local + origin) — fully merged into `main` (verified `merge-base --is-ancestor`); `origin/claude/bridge-remote-control` (stale, never merged) |
| Tags | `desktop-v0.1.0` … `desktop-v0.5.4`, app tags `v0.1.1` … `v0.5.2`. `desktop-v0.5.4` tagged at `8797043` (3 commits before HEAD, all Android-side) |
| Android version | `versionCode = buildNumber ?: 1`, `versionName = "0.1.$buildNumber"` else `"0.1-dev"` (`app/build.gradle.kts`); live site `version.json` decides update availability |
| Desktop version | `win95-launcher-bridge` **0.5.4** (`desktop/package.json`), matching tag `desktop-v0.5.4`, matching `web/latest.yml` + `web/download.json` (published 2026-12-15, SHA-512 recorded) |
| Installed Windows app | Win95 Launcher Bridge 0.5.4 under `%LOCALAPPDATA%\Programs\win95-launcher-bridge` (registry uninstall entry verified) — **matches the latest release** |
| Installed Android app | Not detectable: no Android device attached (`adb devices` empty via `Z:\Android\Sdk\platform-tools\adb.exe`); on-device verification remains outstanding (also listed in `todo.md`) |
| Update manifests | `web/latest.yml` / `web/download.json` / `web/version.json` consistent with the 0.5.4 release; CI refuses to publish an unsigned APK and guards against replacing a newer live build with a stale queued run |
| Secrets | `signing/win95-release.jks` + `signing/keystore.properties` exist **locally only** and are correctly gitignored; CI uses `SIGNING_KEYSTORE_B64`/`SIGNING_PASSWORD` secrets; no credentials found in tracked files |
| Historical handoffs | `AGENT_HANDOFF.md` holds two pending creative feature specs (Flying Windows; ScanDisk-style audit). Treated as stale historical documentation in this audit — **not** acted upon |

**Authoritative sources:** everything under `app/src/main/java/dev/win95/`, `desktop/` (JS + tests), `cloud/worker.js`, `web/`, `.github/workflows/build.yml`, `tools/*.mjs`. The root `dist/` directory is a *generated* site snapshot from 2026-12-15 (untracked) — `web/` is the tracked source of truth.

Environment notes for this machine: JDK 17 at `C:\Program Files\Java\jdk-17`; Android SDK at `Z:\Android\Sdk` (platform android-35, licenses accepted); **no Gradle wrapper is committed** (see R-3), so local builds need a manually provisioned Gradle 8.9; `adb` is only reachable at its full SDK path.

## 2. Architecture overview

Two deliverables plus a relay:

1. **Android launcher** (`dev.win95.launcher`, minSdk 26, target/compile 35, Compose). `MainActivity` → `LauncherViewModel` (single source of truth, ~1,790 lines) holding: `LauncherConfig` (theme/desktop/labels/icons/folders, prefs-persisted), the app catalogue (`AppCatalog` + prefs cache `app_catalog_cache`), desktop grid geometry (`DesktopGrid`, per-grid-size saved layouts), windows (`WinKind` stack), Active Desktop modules (`ActiveDesktopConfig`), file explorer, recycle bin, bridge/remote/lock/updates.
2. **Windows desktop companion** (`win95-launcher-bridge`, Electron). Main process owns: My Briefcase sync (`briefcase/sync.js` state-based three-way engine), phone remote control (`remote/agent.js` + signaling `server.js` + WebRTC `host.js` + input `input.js`/`input.ps1`), APK install server (`install-server.js`, port 8096), tray lifecycle, electron-updater. Renderer is fully sandboxed (`contextIsolation: true, nodeIntegration: false, sandbox: true`), all IPC via a narrow typed preload surface.
3. **Cloudflare relay** (`cloud/worker.js`) for "Win95 Anywhere": one Durable Object per PC, ECDSA P-256 signed challenge/response, nothing stored, optional TURN.

Cross-cutting facts that hold up under inspection: single-flight catalogue refresh; per-grid-size layout carry; briefcase sync planned from a saved base with conditional (expect-state) destruction on both ends; pairing secrets DPAPI-encrypted on PC, keystore-backed keys on phone, excluded from Android backups.

## 3. Confirmed defects

### D1 — Streak-based pruning can permanently drop shortcuts for temporarily-unavailable apps — **P1**
- **Status (2026-12-25): fixed in code, unit-tested; not yet checked on a device.** The streak rule is gone. `AppPrune.presence` answers PRESENT / CONFIRMED_REMOVED / UNKNOWN and only a confirmed removal prunes. The text below describes the code before the fix.
- **File:** `app/src/main/java/dev/win95/launcher/AppCatalog.kt` (`AppPrune`, `streakOf`/`noteMissing`/`STREAK_LIMIT`), `LauncherViewModel.kt` (`missingStreaks`, `onAppsLoaded`/`refreshApps` prune call).
- **Evidence:** A shortcut is pruned when `streakOf(id) + 1 >= STREAK_LIMIT` (3 consecutive committed refreshes in which the id is absent from the live catalogue). The code comment concedes the intent: *"in practice only happens once a real removal has already been reported"* — but nothing enforces that. Work-profile ids (`@…`) are explicitly excluded only from the *confirmed-uninstalled* path (`shortcutPackageGone` returns false for them), leaving streak-pruning as their only exit, which the code also states. `missingStreaks` is an in-memory `HashMap`, so a process death resets counting, but any three refreshes inside one ViewModel lifetime prune.
- **Consequence:** A paused/locked work profile, a slow app update, or any transient PackageManager gap that spans 3 refreshes (each refresh is triggered by *any* package callback burst, by launcher start, or by the desktop menu) permanently deletes those desktop shortcuts and their saved slots — while the apps remain installed. Shortcut loss is recoverable only by manual re-adding.
- **Reproduction conditions:** Pause or lock the work profile; install/remove any app (or restart the launcher) three times; observe the work shortcuts disappear. (Static code path; not reproduced on a device this session.)
- **Recommended correction:** Before a streak prune, positively confirm with `PackageManager.getPackageInfo`/`LauncherApps` that the package is genuinely unresolvable (and for `@` ids, never streak-prune without a corresponding removed/unavailable callback); alternatively persist streaks with timestamps and require a much longer window (e.g. 48 h) for non-confirmed misses.
- **Verification criteria:** Unit test in `AppCatalogTest` style: three consecutive misses with the package still installed → shortcut retained; confirmed removal → pruned.
- **Confidence:** high (code path), medium (device repro).

### D2 — BridgeGuard trips on transient Wi-Fi blips and stays off — **P2**
- **Status (2026-12-25): fixed in code, unit-tested; not yet checked on a device.** `BridgeRecovery` closes the server on leaving and reopens it on the trusted network. The text below describes the code before the fix.
- **File:** `app/src/main/java/dev/win95/launcher/bridge/BridgeGuard.kt` (network callback handling).
- **Evidence:** The guard tracks the *default* network. A momentary Wi-Fi drop makes the default network cellular (identity `null` → `trip("left the Wi-Fi")`), which disables the bridge and clears `KEY_BRIDGE_ON`; returning to the home Wi-Fi does not re-enable it. The README's claim that "a brief drop and reconnect to the same Wi-Fi doesn't count as a different network" is optimistic — the default-network callback *does* fire for the interim cellular network.
- **Consequence:** Everyday Wi-Fi blips (router reconnect, roaming) silently switch the bridge off; the user must re-enable it manually the next time they want to edit from the PC.
- **Recommended correction:** Debounce the identity-null trip (grace window with a reconnect re-check), or auto-restore when the home identity reappears within a short window; alternatively keep the bridge bound to the Wi-Fi interface rather than the default network.
- **Verification criteria:** Simulate a network-capability flap in a test double; bridge must survive and keep serving after reconnect.
- **Confidence:** high (mechanism), medium (live repro).

### D3 — `BridgeGuard.identity()` network equivalence defeats the safety trip — **P2**
- **Status (2026-12-25): fixed in code, unit-tested; not yet checked on a device.** Matching settings are never enough. Reopening without asking needs the very same Android connection (its network handle, plus the boot count); any new connection needs the paired PC's signed answer or the user's "Use here". Moving straight to a look-alike closes the bridge.
- **Review of the PC's answer (`link`):** a fresh random number per question, so recorded answers fail; the pairing code is never sent and the bridge's code only encrypted (AES-GCM). It now goes over the Wi-Fi being judged only, since a VPN home could otherwise vouch for any network.
- **What it doesn't prove:** the identity of the network. A device on the PC's own network could pass messages on, and a Wi-Fi that copies the name and password of the real one can be roamed to without a new connection. The PC remembers used numbers only while it runs, so a recorded question could be replayed to it after a restart, from its own network. Closing that needs a new message on both sides.
- **File:** `BridgeGuard.kt` (`identity()`: gateway + subnet + DNS).
- **Evidence:** Two different Wi-Fi networks with the same gateway/subnet mask and DNS servers (e.g. two stock-router networks from the same ISP, or a repeater with the same config) produce identical identities, so the "shut the bridge down when you leave home" trip never fires on the foreign network.
- **Consequence:** The unencrypted `ws://` bridge stays enabled on a network it was never meant for. Mitigations still apply: all operations require the pairing token (constant-time compare, 5-strikes/60 s per-IP lockout, 8-second unauthenticated idle cutoff), so exposure is probing + lockout abuse rather than data access — but the guard is the layer users rely on to not think about this.
- **Recommended correction:** Add an independent "am I still home" signal before trusting an identity match — e.g. confirm the paired PC (or the recorded gateway MAC via ARP through a `ping`-reachability check) is reachable, or verify the recorded DNS servers actually resolve through this network; at minimum, document the limitation honestly next to the feature.
- **Verification criteria:** Test with two canned link-property sets differing only in interface; document expected behaviour either way.
- **Confidence:** high (analytical).

### D4 — Updater download has no size cap, no integrity check, and a fixed staging path — **P2**
- **Status (2026-12-25): fixed in code, unit-tested; not yet checked on a device.** `UpdateDownload` (https and same-site redirects only, announced size, SHA-256, own temporary files) and `Updater.check` (package, version, signing key). The checksum comes from the same site, so it is an integrity check; the signature is the safeguard, enforced by Android.
- **PC app:** its copy of the phone's APK (`install-server.js`) had the same gap and got the same checksum rule. Its own updates are checked by electron-updater against the SHA-512 in `latest.yml`, but the installer isn't code-signed, so nothing independent of the website vouches for it. Still open; needs a certificate.
- **File:** `app/src/main/java/dev/win95/launcher/Updater.kt` (`download()`), `WindowsUpdate.kt` (orchestration).
- **Evidence:** `download()` streams the APK to the fixed cache path `update.apk` using `contentLengthLong` only for progress. No byte ceiling, no digest verification against anything published, no cleanup of a partial file on failure. Concurrent downloads are already excluded (single-flight via `updateProgress`), and the platform enforces APK signature continuity + package identity (`setAppPackageName`) at install time, so a corrupted or MITM'd file fails to install rather than installing malware.
- **Consequence:** A compromised/broken CDN can fill the cache dir with an unbounded stream; an interrupted download leaves stale debris; the user sees "update failed" with no checksum-level explanation. Failed install itself cannot brick the launcher (the running app is untouched).
- **Recommended correction:** Cap total bytes (e.g. 256–512 MB) and abort; publish a SHA-256 of the APK in `version.json` and verify before staging into the install session; delete the partial file on any failure.
- **Verification criteria:** Unit test with an oversized `contentLength` stub; verify abort + cleanup.
- **Confidence:** high.

### D5 — Notepad debounce can lose the last edit — **P3**
- **Status (2026-12-25): fixed in code, unit-tested; not yet checked on a device.** `NoteSaver` saves half a second after typing pauses, every 3 seconds while it doesn't, and at once when the launcher leaves the screen or closes. Text over the 20,000-character limit is now cut on screen too, instead of silently when saving.
- **File:** `LauncherViewModel.kt` (`setNotepad`, 500 ms debounce into `prefs.edit().apply()` via `viewModelScope`).
- **Evidence:** The pending save job is cancelled if the ViewModel is cleared or the process dies inside the debounce window.
- **Consequence:** Up to ~500 ms of final keystrokes can vanish if the launcher is killed immediately after typing. Small, but the project elsewhere (RecycleBin index, briefcase state) holds itself to a higher bar.
- **Recommended correction:** Flush the pending note synchronously in `onCleared()` (or shorten/retry).
- **Confidence:** high (code), low severity.

### D6 — Case-only renames are rejected on case-insensitive shared storage — **P3**
- **Status (2026-12-25): fixed in code, unit-tested; not yet checked on a device.** `Renames` compares the folder's own listing (matching canonical paths would mistake two hard links for one file), checks that the name really changed, and otherwise goes through a temporary name that the briefcase scan can put back.
- **Worse than reported:** a case-only rename combined with an edit, or of a file with an identical twin, was planned by the PC's sync as "copy the new, delete the old". On storage that ignores capitals that deletes the file. Fixed in `manifest.js`; the new tests lose the files with the old planner.
- **Left as it is:** when both sides change the capitals of one name differently, sync stops with "STALE" and touches nothing.
- **File:** `Files.kt` (`renameFile` — `target.exists()` guard), `bridge/FileTransfer.kt` (`rename` — same guard).
- **Evidence:** On emulated shared storage (FUSE, case-insensitive), renaming `Foo.txt` → `foo.txt` hits `target.exists() == true` (same file) and is refused as "already exists".
- **Consequence:** Minor usability gap; also means a briefcase rename that differs only by case cannot be applied on the phone.
- **Recommended correction:** Allow the rename when `target.canonicalPath == src.canonicalPath` (i.e. it *is* the same file).
- **Confidence:** high (mechanism; FUSE case-insensitivity).

### D7 — Cloudflare worker rate-map wipe — **P3**
- **Status (2026-12-25): fixed in code and tested, not deployed.** Only finished minutes are removed, at most 10 entries per request. Up to 10,000 addresses are counted per PC; with all of them active, a new address gets "Too many tries" until places free up, so a large enough crowd that knows the PC's id could keep the PC's own reconnect waiting while it lasts.
- **File:** `cloud/worker.js` (`limited()`).
- **Evidence:** When the per-IP rate map exceeds 500 entries it is cleared wholesale, which also resets any attacker's counters (and everyone else's).
- **Consequence:** A burst of spoofed/rotated source IPs can reset lockout accounting; impact bounded by the PC-side allowlist and spend-once challenges.
- **Recommended correction:** Evict only expired entries (walk-and-prune) instead of clearing all.
- **Confidence:** high.

### D8 — README contradicts the implemented grid behaviour — **P3 (docs)**
- **Status (2026-12-25): fixed.** Also corrected: folders, work-profile apps, Active Desktop, My Documents, and which changes aren't released yet.
- **File:** `README.md` line 159 ("Desktop positions reset to a fresh packing if the grid shrinks") vs `LauncherViewModel.kt` (`carryLayout` + `KEY_GRID_LAYOUTS` per-grid-size saved arrangements, `DesktopGridTest` coverage).
- **Consequence:** Documentation undersells a fixed issue; users may avoid rotation thinking icons will scatter.
- **Recommended correction:** Update the README to describe per-orientation layouts and hidden-until-they-fit icons.
- **Confidence:** high.

### D9 — No Gradle wrapper committed — **P2 (hygiene/build)**
- **File:** repository root (no `gradlew`, `gradlew.bat`, `gradle/wrapper/gradle-wrapper.jar` in the repo; `.gitignore` excludes only `.gradle/`).
- **Evidence:** CI uses `gradle/actions/setup-gradle@v4`, so CI builds; every local machine (including this one, where yesterday's build used a since-pruned temp Gradle) must hand-provision Gradle 8.9 before `gradle` exists at all.
- **Consequence:** Local onboarding friction, "gradle/adb not found" class failures, and non-reproducible local builds.
- **Recommended correction:** Run `gradle wrapper --gradle-version 8.9` once and commit `gradlew*` + the wrapper jar (Apache-2.0, standard practice).
- **Confidence:** high.

### D10 — Stale generated artifacts on disk — **P3 (hygiene)**
- **Files:** root `dist/` (site snapshot + 1.8 MB APK from 2026-12-15, untracked), `desktop/apk/`, `desktop/dist/win-unpacked/` (build outputs), plus `history/_APPS.jsonl` (orchestration artifact — intentionally left untouched).
- **Consequence:** Disk noise and a stale APK that could be mistaken for current. Nothing tracked is affected; **nothing was deleted** in this audit.
- **Recommended correction:** Extend `.gitignore` (`/dist/`, `desktop/apk/`, `desktop/dist/`) and delete the stale `dist/` snapshot in a normal cleanup pass (with user consent, outside this audit).

## 4. Suspected defects requiring reproduction

- **S1 — Work-profile refresh partiality commits partial catalogues.** *(Fixed 2026-12-25 with D1: `loadApps` carries over the known apps of a failed, paused or locked profile.)* `AppCatalog.loadApps` catches per-profile failures and returns `emptyList()` for that profile, but the overall list is still committed when non-empty; work apps then go missing and D1's streak clock starts. Reproduce by suspending the work profile while installing an app in the main profile. (Feeds D1; same fix should cover it.)
- **S2 — Repeated refreshes re-decode every icon.** Each committed refresh rasterises all app icons at 24 px and 96 px (`loadApps`); with ~200 apps this is the documented "second or two". Single-flight prevents overlap but not the work itself. An incremental cache keyed by (package, icon-hash) would remove most of it. Reproduce with a package burst + `Win95Diag` timings.
- **S3 — `Phone control` (scrcpy wrapper, `desktop/phone.js`) only statically inspected** (logging, address validation, process teardown present at IPC level). A live pairing session was deliberately not run (would drive the phone's screen).

## 5. Security and privacy findings

Verified strong (checked, not assumed):

- **Bridge protocol** (`MiniWebSocketServer.java`): token auth before any non-`hello` frame (>4 KB pre-auth frames and >8 s pre-auth idle close the socket); post-auth frames capped at 8 MB; 8 sockets max; Host header allowlist (IP/localhost/alias — rebinding-resistant); Origin checked against Host (CSWSH); X-Frame-Options on static editor; static files are exact-name allowlist from assets; token is 8 chars of an unambiguous alphabet (~40 bits) with constant-time compare and per-IP 5-strikes/60 s lockout.
- **Bridge file access** (`FileTransfer.kt`): canonical-path containment with prefix check (traversal blocked), symlinks never followed (scan marks them as errors, fingerprinting treats them as STALE), `.part`/`.briefcase-part` staging with offset validation, briefcase-scoped mutations double-checked (`requireBriefcase`) even though the PC also validates, conditional destruction (hash- or fingerprint-verified `expect` state, "missing expectation is refused, never downgraded"), single-threaded op queue that checks `c.isClosed` before executing queued work, and interrupted-replace recovery (`recoverBackups`) before every scan.
- **Briefcase engine** (`briefcase/sync.js` + `manifest.js`): state-based three-way sync — a file is deleted only when the *base* says both sides had it and one side now lacks it; incomplete scans (unreadable folder/file) pause sync instead of masquerading as "empty folder" (which would mass-delete); conflict copies never discard data (`(conflict …)` naming with deterministic stamps); per-phone identity (SHA-256 of token) resets the base when the target phone changes, preventing the cross-phone mass-delete; hash-verified staged downloads/uploads; `validateRelPath` refuses absolute/backslash/dot-segment/trailing-dot/trailing-space/`WINDOWS_RESERVED` names; PC deletes via sync are permanent `rm` on the PC side but land in the phone's Recycle Bin on the phone side (see Roadmap for the asymmetry).
- **Remote control** (`remote/*`, `desktop/remote/*`): LAN signaling HMAC'd with a 16-char (~79-bit) pairing code, nonce replay set, per-IP lockout, LAN-only address filter (VPN/CGNAT ranges excluded), bridge token sealed AES-256-GCM to the code; Anywhere relay requires ENROLL_SECRET + per-PC Durable Object + spend-once challenges + device allowlist (≤10, format-validated) + signed offer *and* signed answer (relay cannot MITM); phone private key non-exportable in AndroidKeyStore (`DeviceKey.kt`), PC code/devices DPAPI-encrypted (`agent.js` `hide/reveal`); input path whitelists keys, clamps coordinates to 0..1, caps text at 512 chars; **stuck-input protection verified**: `held` map + `releaseAll()` on disconnect/stop, covered by the test "whatever is still held is released on disconnect"; sessions die on `pc.connectionState` failed/closed, a 30 s connect timeout, and a 6 s disconnected grace; removing a device closes its live session (`onDrop` → all waiting + active close); leaving RemoteActivity (`onStop`) blanks the WebView and bumps the generation so no background control survives; WebView locked to the bundled asset page (all navigation blocked).
- **Pairing secrets vs backups** (`backup_rules.xml`, `data_extraction_rules.xml`): `win95_secret.xml` excluded from cloud backup and device transfer; the main prefs (config, layouts) are backed up, which is appropriate. On a restored device the bridge token regenerates and re-pairing is required — correct.
- **Lock screen** (`lock/*`): `LockActivity` uses `setShowWhenLocked` + `setTurnScreenOn` and only *requests dismissal* through `KeyguardManager.requestDismissKeyguard` after correct credentials; it never disables the keyguard, finishes if the device isn't locked, and `LockService` is a quiet `specialUse` foreground service with an in-call guard. Cosmetic layer, no impact on Android device security. ✓
- **Electron app** (`desktop/main.js`, `preload.js`): `contextIsolation: true`, `nodeIntegration: false`, `sandbox: true`; `will-navigate` always prevented; `setWindowOpenHandler` returns `{action:'deny'}` (https URLs go to the shell browser); every IPC handler coerces/validates its string args; secrets via `safeStorage`; single-instance lock; tray lifecycle correct (close hides to tray, `window-all-closed` only quits when no tray exists, explicit Exit only). The uninstaller removes only shortcuts bearing the owner marker and never touches the synced folder.
- **Update pipeline** (`WindowsUpdate.kt`, `desktop/update.js`, CI): HTTPS-only manifest (redirects disabled on the phone), 5-minute check debounce, single-flight install, silent-install gated on Android 12+ **and** install-source == self, user-confirmation PendingIntent otherwise; electron-updater with SHA-512 in `latest.yml` and signed installers; CI refuses unsigned publishes and stale-overwrite deploys. Gaps in D4.
- **Privacy**: the desktop app phones home only to the project's own site (update manifest); the relay stores nothing; no analytics, no ads SDKs; dependencies are minimal (Compose BOM, GMS code-scanner for QR, electron-updater, ws).

Findings carried into §3: D2, D3 (guard robustness), D4 (download integrity), D7 (rate-map wipe).

## 6. Performance and resource-usage findings

- Catalogue refresh cost (S2 above) — the one hot spot; everything else measured or bounded.
- **System Monitor** 2 s loop (`ui/ActiveDesktop.kt` ~line 590) lives in a `LaunchedEffect(Unit)` inside the module body, which only composes while the Active Desktop panel is shown (`Screens.kt` gates it on `vm.activeDesktopShown`) — no background battery drain when the panel is closed. ✓
- **Media Player** is callback-driven (`MediaController` listeners, no polling); position readout is computed on demand. Seek only when the session reports duration (documented limitation, `todo.md`). ✓
- **Briefcase hashing** cached by canonical path + size + mtime on both ends; the watcher invalidates on observed changes; a periodic full rehash (10 min) covers metadata-preserving edits; post-hash re-stat prevents caching torn hashes. ✓
- **Desktop bridge** builds item snapshots on the main thread only from cached bitmaps; PNG/base64 encoding happens on the sender thread. ✓
- **Electron tray-resident CPU**: briefcase polls every 20 s (cheap scan) + fs.watch; remote control is idle unless enabled; no orphaned PowerShell processes observed in code (`input.js` restarts the helper on demand and ends stdin on stop). No duplicate-window paths found (`second-instance` re-opens the editor). ✓
- **Cloudflare free tier**: 1 Durable Object per active PC, WebSocket pings every 30 s, STUN-only by default (TURN optional and explicitly configured via secrets). Self-hostable and effectively free at this scale. ✓

## 7. UX and visual inconsistencies

The Win95 identity is consistently executed (bevels, navy gradient title bars, sunken wells, pixel icons, LCD-green media readouts); no Material/modern leakage found. Specific items:

- **A1 — status (2026-12-25): implemented; not yet tried with TalkBack on a device.** Names, roles, states, actions for every hold/drag/swipe, modal menus and dialogs, and focus that follows and returns (`ui/Access.kt`, `AccessTest`). Left out: playing the games, dragging windows, the remote PC screen. The original finding:
- **A1 (P2): Accessibility is nearly absent.** Exactly one `contentDescription` in the whole app (`StartMenu.kt` line 312). Desktop icons, taskbar buttons, window controls and Active Desktop modules are pointer-only. Touch targets are generous (grid cells ~84×100 dp), so this is purely a semantics gap for TalkBack/switch access.
- **A2 (P3): Media Player seek needs duration-reporting sessions** (e.g. some apps never expose it) — the progress well is correctly hidden, but users get no scrubbing for those apps.
  - **Status (2026-12-25): implemented and unit-tested; not yet checked with real players.** The timeline can be dragged; one seek goes out on release, and none if the track or player has changed meanwhile. Seeking is offered only when the player says it supports it. A player with a length but no seek support gets a gauge without a thumb; without a length only the elapsed time shows, as before.
  - **Also fixed:** the once-a-second refresh pulled the playhead back after a seek; every refresh took the same session for a new one (new callback, artwork decoded again); a player that never says when it reported its position was shown at the end of the track; withdrawn notification access left listeners behind; tracks without a title were shown as "Stopped"; the volume bar ignored the volume keys.
  - **Limits:** a player that says it can seek but doesn't is given 3 seconds, then its own position is shown again. One that seeks without ever reporting it can't be told apart from that.
- **A3 (P3): README's stale grid claim (D8)** misleads users about rotation behaviour.
- **A4 (P3): "Temporary unavailability → shortcut loss" (D1)** surfaces as icons silently vanishing, which users will read as a bug rather than a rule.
- No clipped contents, dead-end menus, placeholder buttons or inconsistent dialog styling were found in the sampled windows (Desktop, Start Menu, Taskbar, Explorer, Recycle Bin, Notepad, Solitaire, Minesweeper, Network Neighborhood, Settings, Active Desktop panel).

## 8. Incomplete or misleading features

- **Active Desktop module set** matches the documentation: Quick Launch, Recent Programs, Media Player, Notepad, System Monitor, Network Neighborhood (optional), Calendar, Control Panel, Games (optional), all persisted via `active_modules`/`active_quick`/`active_recent`/`active_notes` with lenient migration (`ActiveDesktopConfigTest`, 6 cases). ✓
- **Quick Launch pinning** from desktop icons, drawer and folder windows shares `vm.quickPinEntry`; pinning never moves/removes the original; duplicates prevented; removed apps handled via the same catalogue prune path. ✓ (Unit-level; UI not exercised on a device.)
- **Swipe arbitration** (`SwipePlan`/`desktopSwipes`, `ui/Screens.kt`) implements exactly the documented rule (drawer right → Active Desktop takes leftwards swipe and slides from the left edge, etc.) with a 48 dp threshold and single-fire per gesture, on one horizontal listener that doesn't fight Android's back gesture. ✓
- **Settled-grid reconcile** (`ui/Desktop.kt`): transient layout changes hold the settled geometry for 400 ms, keyboard (`imeOpen`) freezes the held height, icons outside the active grid aren't drawn, hidden icons log once via `Win95Diag`. Matches `todo.md`. ✓
- **Media sessions**: `canStop`/`stop()`/album art (256 px) present; transport buttons conditionally shown. ✓
- **"Desktop positions reset"** — misleading documentation only (D8); the carry mechanism preserves per-orientation layouts.
- **Documents claiming on-device verification that hasn't happened**: `todo.md` itself lists on-device verification of both phases as not done. Nothing in the docs overclaims silent updates beyond Android 12 + install-source conditions.

## 9. Repository hygiene issues

- D9 (no Gradle wrapper committed) — the most impactful hygiene item.
- D10 (stale root `dist/`, untracked build outputs) — recommend gitignore additions + consented cleanup later.
- `remote-pc-and-games` and `origin/claude/bridge-remote-control` branches are fully merged/stale — safe to delete at the maintainer's discretion (not done here).
- `tools/` scripts are single-purpose and referenced by CI (`make-site.mjs`, `release.mjs`, `release-desktop.mjs`, `signing-key.mjs`) plus small icon generators — no dead code found.
- `discord-embed.json` in `tools/` appears to be a one-off asset for release announcements — harmless; consider documenting or removing.
- Documentation is otherwise consistent with the implementation (desktop/README briefcase section matches `sync.js` behaviour).

## 10. Test and release-pipeline results

| Suite | Result this session | Notes |
|---|---|---|
| Desktop `npm test` (remote 67 + phone + briefcase) | **Verified passing: 78 pass / 0 fail** (node 26, Windows) | Includes lockout, LAN filtering, stuck-input release, sealed-box pairing, sync planning |
| Desktop `npm run test:anywhere` (relay) | **Verified passing: 11 pass / 0 fail** | Includes "strangers holding sockets open cannot keep the PC out" |
| Desktop `test/remote-e2e.js` | Not run — opens real Electron windows and a screen-share simulation on this desktop; judged disruptive for an audit | Available via `npm run test:remote` |
| Android `testDebugUnitTest` | **Verified: 92 tests / 88 passed / exactly the 4 documented Windows-only failures** (Gradle 8.9 + JDK 17 + `Z:\Android\Sdk`, provisioned for this audit — see D9 and the addendum below) | Matches the 2026-12-24 report at the identical commit |
| Android compilation / lint | Blocked this session pending the same provisioning; `compileReleaseKotlin` was green on 2026-12-24 per `todo.md` at the identical commit | Tree unchanged since (verified git sync) |
| Dependency security checks | `npm audit` style tooling not run (no lockfile drift; deps are few and current: compose BOM 2024-era, electron-updater current). No known-vulnerable versions identified manually | — |
| On-device smoke checks | **Blocked by environment** (no Android device attached) | adb exists at `Z:\Android\Sdk\platform-tools\adb.exe` |

**Android unit test addendum (verified this session):** `:app:testDebugUnitTest` was run on this machine with Gradle 8.9 + JDK 17 + `Z:\Android\Sdk` (provisioned for the audit, see D9). **Result: 92 tests, 88 passed, 0 errors, exactly the 4 documented Windows-only failures** — `RecycleBinTest.recycleAndRestore` / `.foldersAndEmpty` / `.restoreDoesNotOverwrite` ("Could not update the Recycle Bin index") and `BridgeSecurityTest.scanRefusesSymlinksAndReportsIncomplete` ("A required privilege is not held by the caller", symlink creation). The 2026-12-24 figures are **independently reproduced at the identical commit**.

**Update (2026-12-25, Batch 2.2):** no failures are left on Windows. The Recycle Bin now replaces its index with `Files.move`. The symlink test is skipped only where Windows refuses to create the link; on Linux it always runs, and a failure to make the link fails it. `RenamesTest` skips one case on filesystems that ignore capitals.

Classification of the 4 failures — **test-environment limitations, not product defects**, now verified rather than assumed:
- `RecycleBin.kt` line 137 (`tmp.renameTo(index)`) deliberately relies on POSIX rename-replacing an existing file. On Windows, `File.renameTo` refuses to replace an existing destination, so every index update fails in the test env; on Android (Linux kernel) the same call is atomic-replacing and correct on the product platform.
- `BridgeSecurityTest` symlink case fails because creating symlinks on Windows requires developer-mode/privilege; the production code path (`FileTransfer` scan) is precisely what *refuses* symlinks, so the test cannot arrange its fixture on Windows.

Recommendation: either tag these two classes to run only where the fixture is possible (`Assume.assumeTrue(isPosix)`) or implement the Windows-compatible replace (`Files.move(..., REPLACE_EXISTING, ATOMIC_MOVE)` with a non-atomic fallback) purely to keep the suite green locally — behaviour on Android is unchanged either way.

CI (`.github/workflows/build.yml`) is sound: least-privilege permissions, unsigned-publish refusal, stale-deploy guard against the live `version.json`, website smoke-assembly on every push, desktop installer smoke-build on `windows-latest`.

## 11. Feature opportunities

Summarised here; full benefit/effort/priority analysis in `docs/PRODUCT_ROADMAP.md`. Already implemented and **not** to be duplicated: Solitaire (Klondike), Minesweeper, Run dialog, Active Desktop suite, Briefcase two-way sync, APK install server, Wake-on-LAN, mDNS name, remote control LAN + Anywhere, lock screen, updates, Arrange Icons and layout backup/restore, file-copy progress windows, Find Files, Calculator and Character Map (all 2026-12-26, phone check pending). Absent today: multiple desktop profiles/pages, theme import/export, sound schemes, screensavers (spec pending in `AGENT_HANDOFF.md`), Paint/Clipboard Viewer/Address Book/Sound Recorder/Task-Manager-style info (System Monitor partially covers), Run history/autocomplete, interactive help, notification summaries, reminders, FreeCell/Hearts/Reversi/pinball/Tour/CRT effects/boot-shutdown sequences/floppy interactions, multi-PC trust, remote audio, clipboard sync, share-sheet integration, briefcase version history/deleted-file recovery, selective folder sync, PC resource monitoring, troubleshooting wizard.

## 12. Prioritized remediation roadmap

**Batch 1 — P1/P2 correctness (1 session)**
1. **Done 2026-12-25 (device check pending)** — D1 (+S1): never streak-prune without positive confirmation; work-profile ids require an explicit removed/unavailable callback. Tests in `AppCatalogTest`.
2. **Done 2026-12-25 (device check pending)** — D2: debounce the BridgeGuard "left the Wi-Fi" trip; auto-restore on home-identity return. Test with capability-flap doubles.
3. **Done 2026-12-25 (device check pending)** — D4: download size cap + SHA-256 from `version.json` + partial-file cleanup.

**Batch 2 — security hardening & docs (1 session)**
4. D3: document the identity-equivalence limitation; add a paired-PC reachability re-check (cheap, no new permissions).
5. **Done 2026-12-25** — D8: fix README grid claim; document bridge network-change behaviour precisely.
6. D9: commit the Gradle wrapper.

**Batch 3 — quality (1 session)**
7. **Done 2026-12-25 (TalkBack check pending)** — A1: add semantics/contentDescriptions to desktop icons, taskbar, window chrome, Active Desktop controls.
8. **Done 2026-12-25 (device check pending)** — D5: Notepad saving.
9. **Done 2026-12-25 (device check pending)** — D6: case-only renames.
10. **Done 2026-12-25 (not deployed)** — D7: worker rate-map pruning.

**Batch 4 — hygiene (half session, needs user consent for deletions)**
11. D10: gitignore + stale-artifact cleanup; delete merged branches.

**Roadmap for features:** `docs/PRODUCT_ROADMAP.md`.

## 13. Remaining verification requirements

1. **On-device pass** (needs a phone): launcher role changes, work-profile pause vs shortcuts (D1 repro), Wi-Fi blip → bridge state (D2 repro), update install end-to-end, Active Desktop modules, RemoteActivity touch/keyboard, lock screen over keyguard.
2. ~~Android unit test re-run~~ — **done during this audit** (addendum above): 92/88/4 reproduced, symlink/index failures classified as environment limitations.
3. **`remote-e2e`** on a machine where opening the screen-share window is acceptable.
4. **Live Cloudflare behaviour** (deployment untouched, per constraints): relay connectivity from a second network; TURN decision remains "direct connections only".
5. **Installed Android version check** once a device is attached (adb present, just idle).
