# Win95 Android Launcher — project notes

## Done (2026-12-24): Desktop stability + Active Desktop

### Phase 1 — intermittent ~2 s system-icons-only refresh (commit c869591, CI green)
Root causes fixed (not masked):
1. Labels/visuals depended on an async catalogue; a recreated ViewModel drew only system
   icons. Catalogue (id/label/component/user) now cached in prefs (`app_catalog_cache`,
   `AppCatalog.kt`) and restored synchronously in `LauncherViewModel.init` before refresh.
2. Overlapping refresh jobs each decoded every icon → single-flight `refreshJob`,
   newest-request-wins, only newest result commits, empty/failed load never replaces catalogue.
3. Unavailable packages were pruned as uninstalled (permanent shortcut loss). Now a shortcut
   is dropped only when its package is confirmed gone (the 3-misses rule was removed 2026-12-25); saved
   grid slot kept while away (`AppPrune` in AppCatalog.kt, tested).
4. Grid size was applied to positions while settling → icons briefly hidden. `ui/Desktop.kt`
   draws the settled `GridGeo` until a change holds on, then reconciles once.
Diagnostics: logcat tag `Win95Diag` (`Diag.kt`) — every refresh logs who asked + why
("startup", package callbacks, "desktop menu"), durations, counts, prune decisions.
Tests: `AppCatalogTest` (cache round-trip/garbage/prune rules), 12 cases.
Note: `RecycleBinTest` (3) + one `BridgeSecurityTest` symlink case fail on Windows only
(privilege/FS quirks, pre-existing — verified failing on a clean tree; green on CI Linux). Fixed in Batch 2.2.

### Phase 2 — Active Desktop quick-access panel (commit b7788d2)
- Swipe left opens the panel; Programs bar keeps its original gesture. ONE horizontal
  pointer listener (`desktopSwipes` + `SwipePlan` in ui/Screens.kt) arbitrates both; with
  the drawer docked right (claims leftward swipe), Active Desktop moves to the rightward
  swipe and slides from the left edge. Reverse swipe / Back / Home / tap-outside dismiss.
- `ui/ActiveDesktop.kt`: modules Quick Launch (pin via program long-press menu), Recent
  Programs, Media Player (`media/MediaSessions.kt` + `MediaListener` NotificationListenerService
  — needs "Device & app notifications" access, module shows how), Notepad (persisted, debounced),
  System Monitor (battery/memory/drive/network, 2 s refresh), optional PC Connection, Calendar,
  Control Panel, Games. All Win95 primitives (bevels, navy bars, pixel icons, sunken wells).
- `WinKind.ActiveDesktopProps` (Windows.kt): tick + Up/Down per module; saved in prefs
  (`active_modules`, `active_quick`, `active_recent`, `active_notes`), survives process death.
- Tests: `ActiveDesktopConfigTest` (6 cases).

## Done (2026-12-24): Active Desktop refinement (miniature-utilities pass)
- `ui/ActiveDesktop.kt`: panel title bar now runs up behind the status-bar icons (white status
  icons on navy, fixed contrast); module caption bars are thin navy gradients (20 dp, 11 sp) with
  smaller fold buttons (24x18 dp, pressed state); paddings/margins tightened throughout; one-line
  hints replace the long empty states. Panel still scrolls; taskbar/desktop untouched.
- Quick Launch: desktop-style icon grid (FlowRow, 58 dp cells), long-press menu = Open / Pin-Unpin
  / Move Up / Move Down (`vm.quickMenu`, `vm.moveQuick`), small "Add Program..." button (opens
  My Computer).
- Recent Programs: compact 26 dp rows with 18 dp icons, newest first, 8 shown, "N program(s)" +
  Clear button (`vm.clearRecent`, persisted).
- Media Player: CD Player look — black recessed display with green LCD text (track, artist/app,
  elapsed `m:ss` + "of m:ss"), 34 dp artwork when the session provides it, green progress well
  (only when duration known; tap to seek), transport |< / >-II / >| plus [] Stop only when the
  session supports it, Vol fader writes STREAM_MUSIC via AudioManager. Permission prompt is one
  line + "Allow access...". `MediaSessions` gained `canStop`, `stop()`, `albumArt` (scaled to 256).
- Notepad: default 84 dp (was 150), File menu strip (Larger window... / Clear) via Popup; new
  `WinKind.Notepad` full window (Untitled - Notepad, File > New/Exit, char count, same autosave).
  Desktop icons stay put while typing (settled-grid behaviour, unchanged).
- System Monitor: segmented 14-block meters in sunken wells for Battery / Memory / Drive C: plus
  a Network status line; 2 s refresh. CPU intentionally omitted (no reliable public API).
- PC Connection module renamed Network Neighborhood (same `PcLink` id, prefs compatible): paired
  PC name + status (bridge clients / away online), Remote (Wi-Fi or away), Wake-on-LAN, Briefcase,
  Network... settings; unpaired shows a one-line hint + "Set up...". Uses the existing bridge only.
- Active Desktop Properties: rows compacted (34 dp), Restore Defaults button (`vm.resetActiveModules`).
- Pin to Quick Launch now also offered on desktop icon menus and inside folder windows
  (`vm.quickPinEntry` shared by drawer/desktop/folder/panel); pinning never moves the icon.
- Tests: 92 pass except the 4 pre-existing Windows-only symlink failures; compileReleaseKotlin green.

## Ideas / not done
- On-device verification of both phases on a real phone (local build was emulator-less).
- Media Player seek requires sessions that report duration and seek support; the player in use is kept while it plays.

## Audit 2026-12-25 (no code changed; deliverables in docs/)
- docs/PROJECT_AUDIT.md + docs/PRODUCT_ROADMAP.md written (uncommitted by design — audit task forbade commit/push).
- Verified: desktop tests 78 pass; relay tests 11 pass; Android unit tests 92 tests / 88 pass / exactly the 4 known Windows-only failures (reproduced; classified as environment limitations: Windows rename-replace + symlink privilege).
- Top findings: D1 (P1) streak-prune can drop work-profile/temporarily-unavailable app shortcuts; D2 (P2) BridgeGuard trips on Wi-Fi blips and stays off; D3 identity-equivalence; D4 updater download lacks size cap/checksum; D9 no Gradle wrapper committed (local builds need manual Gradle 8.9; SDK lives at Z:\Android\Sdk, JDK 17 at C:\Program Files\Java\jdk-17).
- Next per roadmap: ~~Batch 1.1 (prune safety)~~ → ~~1.2 (guard debounce)~~ → ~~1.3 (download integrity)~~ → 1.4 (only D8 left).

## Done (2026-12-25): charging bolt + Batch 1.1 (audit D1/S1)
- Tray battery: pixel lightning bolt while charging; starts from the sticky battery broadcast.
- Shortcuts: only a confirmed uninstall removes one (`AppPrune.presence`). Own apps: PackageManager
  says not installed (hidden/disabled apps still count as installed). Work apps: that answer plus an
  `onPackageRemoved` report for that same profile, with the profile running and unlocked.
- Failed/paused/locked profiles keep their known apps; missing shortcuts stay visible and deletable.
- Known limit: an app uninstalled while the launcher isn't running keeps its icon until it is
  deleted by hand (closed later the same day: own apps need a removal report too, because an app whose
  update drops its launcher icon looks uninstalled).
- Tests: 102 run, 98 pass, the same 4 Windows-only failures. Signed release APK built locally.
- NOT RELEASED: pushed with [skip ci], because CI deploys every push to main to the live site. The
  next push without it publishes this too.
- Still to check on a phone: (1) bolt on plug/unplug and right after launcher start; (2) pause the
  work profile, Refresh 4+ times, resume: icons, folders, Quick Launch intact; (3) disable an app in
  Settings, Refresh: icon stays; (4) update an app: icon stays; (5) uninstall an app: icon goes;
  (6) uninstall only the work copy of an app: only that icon goes.

## Done (2026-12-25): Batch 1.2, PC connection resilience (audit D2)
- `bridge/BridgeRecovery.kt` (pure, `BridgeRecoveryTest`, 21 cases) decides; `BridgeGuard` only watches
  the network. States: ON, WAITING, OTHER_NETWORK, RECONNECTING, STOPPED, UNSURE, OFF.
- Leaving the network closes the server at once; switch, pairing and trusted network are kept. Back on
  it: (the 30 s rule here was replaced the same day, see below) the paired PC must answer a
  signed `link` (silent on the PC). 6 attempts, 1-30 s apart, then again when the launcher is opened.
- Without a paired PC (browser only) a longer absence asks "Use here", since nothing can prove it.
- The trusted network is in the secret prefs. Updating from an older build with the connection on turns
  it off once, because that build never recorded a network.
- Tests: 125 run, 121 pass, the same 4 Windows-only failures. Signed release APK built locally.
- NOT RELEASED. (Pushes no longer publish, so [skip ci] isn't needed any more: see README, Checking and releasing.)
- Still to check on a phone: (1) toggle Wi-Fi off/on within 30 s: PC editor and briefcase reconnect;
  (2) the same after a few minutes, PC on: reconnects; PC off: ends "Disconnected", works again after
  starting the PC and pressing Home; (3) join another Wi-Fi or hotspot: port 8095 closed there, back
  home it reconnects; (4) Turn off during "Reconnecting...": stays off; (5) restart the launcher at
  home and away; (6) with a VPN on; (7) update an app so its icon goes: shortcut stays.

## Done (2026-12-25): D3, Batch 1.3 (D4), CI split from publishing
- Bridge: reopens by itself only on the very same Android connection; a new connection to a matching
  network needs the paired PC's answer (sent over that Wi-Fi only) or "Use here". A VPN no longer hides
  a change of Wi-Fi; switching a VPN on or off closes the bridge. The idle limit counts open time.
- Updater: `UpdateDownload.kt` (pure, `UpdateDownloadTest`) + `Updater.check`. version.json has sha256 and size.
- CI: `build.yml` tests and builds on every push, never publishes. `release.yml` publishes by hand.
- Windows tests: 157 run, 153 pass, the same 4 Windows-only failures.
- Known: `desktop/test/briefcase.test.js` "race: ..." cases fail now and then on this PC (seen in 2 of 4
  runs, unrelated files); not looked into yet.
- NOT RELEASED: the site is still on build 134.
- Before the first release, on a phone. Use the APK from the CI run: a local build is versionCode 1 and
  Android won't put it over an installed 134.
  (1) Wi-Fi off/on, PC on: reconnects within seconds; PC off: "Disconnected", with Use here / Try again;
  (2) mobile data taking over while Wi-Fi stays connected: back by itself; (3) another Wi-Fi: closed;
  (4) VPN on and off; (5) walking between mesh points: stays open; (6) restart the launcher at home;
  (7) IMPORTANT, the updater reads certificates in ways that differ per Android version, and a mistake
  there stops all later updates: install the CI build, then try an update from a test site or a next
  release on one phone first, on Android 8, 9 and 13+ if possible.

## Done (2026-12-25): D8 (README), Batch 2.1 (TalkBack)
- `ui/Access.kt` is the shared layer. New controls: `Modifier.press` instead of `clickable`; `readerItem` beside
  a `pointerInput`; `name =` on a `W95Button` without words; `label =` on a `W95TextField`; `unread()` for decoration.
  A control may have only one focus place: pass `start =`, don't add `readerStart` to it.
- `Layer.top` + `LayerHistory` decide where the focus goes; input focus is only moved while touch exploration is on.
- Checked: `AccessTest` (12), and once with a throwaway Robolectric harness on the real launcher (not in the repo):
  every control named, nothing behind menus/dialogs, focus there and back, and with no screen reader tap, hold,
  drag and swipe on the desktop as before. That is NOT a check of what TalkBack says.
- Windows tests: 169 run, 165 pass, the same 4 Windows-only failures.
- NOT RELEASED: the site is still on build 134.

## Done (2026-12-25): Batch 2.2 (D5, D6, D7), Windows tests, update lock
- Notepad: `NoteSaver` (pause 500 ms, at most 3 s, flush in `onPause` and `onCleared`).
- Renames: `Renames.kt` for Explorer and the bridge. PC sync pairs names that differ only in capitals first
  (`manifest.js`): before, an edit or an identical twin made it delete the file.
- Worker: `limited()` removes finished minutes only. NOT DEPLOYED: needs `wrangler deploy` when authorised.
- Update lock: `OneUpdate` holds the order and the lock, `Updater` the Android parts. The lock covers a run up to
  handing the APK to Android; Android's own confirmation comes after it.
- Windows tests: 193 run, 191 pass, 2 skipped (symlink privilege; needs a case-sensitive disk), 0 fail.
  PC 77, service 12. Both skipped ones must run on Linux.
- NOT RELEASED: the site is still on build 134.

## Done (2026-12-25): Batch 2.3 (Media Player timeline)
- `media/Timeline.kt`: position, dragging, waiting for the player, what a screen reader is told; plain Kotlin,
  tested in `TimelineTest`. `MediaSessions` only reads the session and sends the commands.
- Every seek is hold > move > `MediaSessions.release()`, which reads the session once more before sending.
- Checked once with a throwaway Robolectric harness on the real panel (not in the repo): drag, tap, vertical
  scroll over the bar, track change under the finger, gauge, live radio, access withdrawn, portrait, landscape.
- Windows tests: 213 run, 211 pass, the same 2 skipped.
- NOT RELEASED: the site is still on build 134.

## Done (2026-12-26): Batch 3.1 (Arrange Icons, layout backup)
- `DesktopGrid.arrange/compact/lineUp` (pure), `LayoutBackup.kt` (file format, strict reader), `LayoutController.kt`
  (file picker, messages). Context menus can have a submenu and a tick (`MenuItem.sub`, `.checked`).
- Line Up used to pack all icons together; it now only moves icons that are off the grid or in each other's way.
  Closing gaps is Auto Arrange. Auto Arrange runs when icons are added, removed or dropped, not on a refresh.
- By Date uses Android's first-install time. Work programs have none: Android can answer with your own copy's date.
- Undo Arrange goes back to before the first of several arrangements in a row; choosing it again returns.
- Restore saves everything in one write together with the old layout (Undo Restore); a failed write is put back.
- Display Properties was taller than a phone on its side, so its lower half couldn't be reached: it scrolls now.
- Simulated Android (not in the repo): menus, sorting, Auto Arrange, backup, bad file, restore, both orientations,
  rotation, restart, failed write. The file picker itself and By Date with real programs were not covered.

### Desktop layout check (phone, about 5 minutes)
1. Hold the desktop > Arrange Icons: each order (By Date: newest program first), then Undo Arrange. Turn the phone:
   the other arrangement is untouched. Restart the launcher: all as it was.
2. Auto Arrange on: tick shown; add a shortcut (goes last), delete one (gap closes), drag one. Off: nothing moves.
3. Display Properties > Back Up... to Downloads: the name has the date, a message says it worked. Once to Drive too.
4. Move icons, delete a folder, Restore... that file: the question, then everything is back. Undo Restore.
5. Restore... a photo or any other file: refused, desktop unchanged.
6. On another phone (other screen, without some of the programs, with a work profile): icons of missing programs stay
   and start working once installed.
7. TalkBack: the submenu is read by itself, "Auto Arrange" says on/off, Back returns to the menu.
8. On its side: Display Properties scrolls to Back Up and Restore.

### Media Player check (phone, about 5 minutes)
1. Local music: drag the thumb (the time follows, the sound doesn't until release), tap the bar, both ends.
   Paused too. Lock and unlock, then the position is still right.
2. A streaming app (Spotify, YouTube Music) and a podcast at 1.5x: as above, and the clock keeps pace with the app.
   Skip in the app while holding the thumb: nothing may jump in the new track.
3. Live radio or a live stream: elapsed time only, or a dim bar without a thumb. An advert that can't be skipped: the same.
4. Two players: start the second while the first is paused; close it; the module follows.
5. Take notification access away while music plays: "Allow access..." within a second or two; give it back.
6. TalkBack: the bar says position and length, volume keys move it 10 seconds or more, and it stays quiet
   while music plays (at most once a minute with the focus on it). Volume keys without TalkBack move the Vol bar.

### TalkBack walkthrough (phone, about 10 minutes)
1. Desktop: swipe through. "Desktop" first, then each icon once, Start, the clock with battery and charging.
2. An icon: double-tap opens it. Double-tap and hold: menu, focus on Open; Back returns to the icon.
   Actions > Move right: says the new column and row. At the edge it says so.
3. "Desktop" > Actions: Active Desktop, notifications (and Programs bar if on).
4. Start > Programs: focus in the list; open an app. Start > Settings > Display: focus on the title; the choices
   say which is selected. Minimize, then its taskbar button; Close goes back to Start.
5. My Documents: into a folder (the path is said), Up one folder, a file's menu > Rename, then Delete > No.
   Nothing behind the box may be reachable, and focus must return to the file.
6. My Computer > File: focus in the menu; choose desktop icons, tick one.
7. Active Desktop: headings jump between modules; fold one; volume and track position with volume keys/swipes;
   nothing may keep talking while music plays. Properties: tick a module, move it up.
8. Network Neighborhood: both fields say their caption AND what is typed; the pairing code is spelled; turn
   Wi-Fi off: "Disconnected" is said.
9. Shut Down > Yes, then double-tap to turn it back on.
10. TalkBack off: tap, hold, drag, swipe and typing are as before, also with a keyboard window (Run) open.

### Still to check before the first release (all from the lists above)
- Phone: battery bolt, shortcuts (work profile, disabled/updated/uninstalled app), Wi-Fi reconnecting.
- Phone: the updater reading a real APK's certificate and installing it, one phone first.
- Phone: type in Notepad and at once press Home, then swipe the launcher away or restart it: the text is there.
- Phone: rename notes.txt to Notes.txt and a folder likewise, in My Documents and in My Briefcase; the PC follows.
- Phone: the Media Player check above.
- Phone: the desktop layout check above.
- Phone: the TalkBack walkthrough above.
- The PC app: needs a release of its own for the My Briefcase fix (capitals + edit deleted a file), after the phone app's.
- The service: deploy `cloud/worker.js`, then connect once from another network.
- `release.yml` has never run; follow its first run closely.
