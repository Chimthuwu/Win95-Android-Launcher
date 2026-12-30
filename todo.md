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

## Done (2026-12-26): Batch 3.2 (Copying... windows)
- `Transfer.kt` (operations, pure), `bridge/TransferTracker.kt` (what each PC copies), `TransferController.kt`
  (windows, Update All, cancel), `ui/CopyingWindow.kt`. The numbers come from the copying itself.
- My Briefcase: the PC plans the sync, so it reports (`briefcase.progress`); Update All and Cancel go to the PC.
  Cancel stops between two chunks, leaves the agreed state alone, and pauses syncing until Update All / Sync now.
- A sync by itself opens no window: My Briefcase and My Documents show a line with Details.
- PC's Explorer: the phone counts as files pass, and can cancel. Unfinished `.part` files are now removed on cancel,
  failure and disconnect. A file that arrives short, or can't fit, is refused.
- Windows Update uses the same window: downloading, checking, handing to Android. It never says "installed".
- Older PC apps keep working: files are shown without totals, a sync can't be cancelled, Update All only asks.
- Stopping between a rename and an edit of the same file can leave an extra conflict copy of the old text, as a lost
  connection always could. Nothing is lost.
- Checked in simulation (not in the repo): the windows in both orientations, and the real phone server with the real
  PC sync engine over a socket: 12 MB, cancel, stays paused, Update All finishes it.

## Done (2026-12-26): Batch 3.3 (Find Files)
- Start > Find > Files or Folders... (the old program search is Find > Programs...), and Find... in a folder's menu.
- `FileFind.kt` (names, filters, the walk; pure), `FindSession.kt` (one search at a time, results, sorting),
  `FindController.kt` (what is filled in), `ui/FindFilesWindow.kt`.
- Only shared storage, as in My Documents: no hidden files, no links, no Android/data or Android/obb.
- Limits, each said when reached: 5,000 results, 500,000 files, 64 folders deep; text in the first 1 MB of a file and
  256 MB altogether, plain text files only.
- Results use Explorer's own menu (Rename and Delete go through the same boxes and the Recycle Bin). There is no Copy
  or Cut, as My Documents doesn't have them either; they would need a batch of their own, with Paste.
- Checked in simulation (not in the repo): menus, tabs, search, sort, Stop, open, containing folder, both orientations.

## Done (2026-12-26): Batch 3.4 (Calculator and Character Map)
- Start > Programs > Accessories (a submenu within Programs), and `calc` / `charmap` in Run.
- `Calculator.kt` (the machine, no Android in it), `Characters.kt` (groups, codes, names), `Accessories.kt` (what the
  windows keep, the clipboard), `ui/CalculatorWindow.kt`, `ui/CharMapWindow.kt`, `ui/Fonts.kt`, `ui/Controls.kt`.
- Calculator: Standard goes strictly from left to right; Scientific puts * / Mod before + - and x^y before those, as the
  original did. Decimal: 40 digits kept, 16 shown; sines, logarithms and other powers are good for 15. Up to 1e+308,
  170!, 25 parentheses. An error stays until C or CE.
- Left out of the original Calculator: Hex/Oct/Bin with And, Or, Xor, Not, Lsh, and the statistics box (Sta).
- Character Map: 38 groups, any other code by Go to; at most 1,024 cells, drawn as they come into sight; 1,000
  characters to copy. Only the kinds of letters Android has; no Windows fonts (Symbol, Wingdings) and no Alt+number
  codes. Which font a character really comes from is only known since Android 12.
- Both keep what is in them while open or minimized, but not when Android ends the launcher. The clipboard is only read
  by Edit > Paste. Accents cover the letter before them in what is copied, and sit on a dotted circle in the grid.
- Checked in simulation (not in the repo): menus, both modes, sums, an error, keyboard, copy and paste, minimize and
  restore, groups, fonts, both orientations. Not covered: turning the phone while they are open, TalkBack.

## Acceptance run (still to be done)
Every device check still open, in one order that needs each thing set up once. Nothing of it has been done on a phone
yet. Features are frozen since 2026-12-26: only confirmed bugs, regressions, security and measured slowness are fixed.
- **Essential** (a failure needs a fix release): 1, 2, 4, 5, 7, 8, 10-13, 15, 22, and a day of normal use without a crash,
  lag that wasn't there before, or unusual battery use.
- **Optional**: 3, 6, 9, 14, 16-21. But anything that loses data, crashes, or leaves the
  launcher unusable is essential, wherever it turns up.
- First copy the real `Documents\My Briefcase` elsewhere: C works on it.

**A. Install (one phone first)**
1. Install the new APK over build 134, without uninstalling: Android takes it as an update. (Or let
   build 134 update itself through Windows Update.)
2. The desktop, folders and settings are as before.

**B. Phone alone**
3. Charger in and out: the bolt appears and goes, the percentage stays.
4. Shortcuts: disable an app, pause the work profile, update an app: the icons stay. Uninstall one: its icon goes.
5. Arrange Icons: each order (By Date: newest program first), Undo Arrange, Auto Arrange on (add, delete, drag) and
   off. Turn the phone: the other arrangement is untouched. Restart the launcher: all as it was.
6. Display Properties, also on its side: Back Up to Downloads and to Drive, move things, Restore, Undo Restore.
   Restore a photo: refused. On a second phone: icons of missing programs stay and work once installed.
7. Notepad: type, at once press Home, swipe the launcher away: the text is there.
8. My Documents: rename notes.txt to Notes.txt, and a folder likewise. Find > Files or Folders: all of C:\ with results
   coming in, Stop, *.jpg of the last month, a word in a .txt; hold a result > Open Containing Folder, Rename, Delete.
9. Media Player: local music (drag, tap, both ends, paused, after locking), a streaming app and a podcast at 1.5x,
   skipping while holding the thumb, live radio (no thumb), two players at once, notification access off and on.
   Accessories: Calculator 2 + 3 * 4 = in both modes (20, 14), 1 / 0, C, Copy; turn the phone, minimize, restore.
   Character Map: another font and group, U+20AC, a face; Select, Copy, paste into Notepad and into another app.

**C. With the PC (PC app 0.5.5)**
10. PC's Explorer to My Documents: one big file, twenty small ones, an empty one, an .apk. My Documents shows the line,
    Details the window; close and reopen it, turn the phone. Cancel halfway: no `.part` file stays.
    Send a file to the PC. Fill the phone up: "not enough free space" and nothing left behind.
11. My Briefcase: a big folder into it on the PC: no window by itself, the line counts. Update All: the window.
    Cancel: paused on both sides, also after a minute; Update All goes on, all files are equal.
12. Wi-Fi off halfway and on again: "connection lost", then it reconnects and finishes by itself. Several times.
    Another network: the connection stays closed.
13. Change one file on both sides while apart: both versions are kept. Rename by capitals plus an edit: nothing lost.
14. Update All with the PC app closed: "Waiting for the PC", goes on when it starts.
15. If a PC still has the old app (0.5.4): files are shown without totals, nothing breaks.

**D. TalkBack**
16. Desktop: swipe through: "Desktop", each icon once, Start, the clock with battery. Double-tap opens, double-tap and
    hold: the menu, Arrange Icons reads by itself, Auto Arrange says on/off, Back returns. Actions > Move right says the
    place. "Desktop" > Actions: Active Desktop, notifications.
17. Start > Programs, Settings > Display (says what is selected); minimize, taskbar button, close goes back to Start.
18. My Documents: into a folder, up, a file's menu, Rename, Delete > No: nothing behind the box can be reached, and the
    focus returns to the file. My Computer > File: choose desktop icons.
    Find: tabs, fields and boxes say what they are, the end of a search is said once, Actions > Open containing folder.
19. Active Desktop: headings, fold one, volume and track position by volume keys; silent while music plays.
20. Copying window: says what starts, ends and fails, not every file; the bar has a percentage; the paper is silent.
21. Network Neighborhood: fields say their caption and text, the code is spelled, Wi-Fi off says "Disconnected".
    Shut Down > Yes, double-tap to turn on.
    Accessories: Calculator says the result once, and errors; Character Map says names, the selected one, "copied".
22. TalkBack off: tap, hold, drag, swipe and typing are as before.

### Released 2026-12-26
Published before the phone checks above, by the owner's decision; they are still open.
- Phone app: build 144, then 145 (the same code), through `release.yml`. Website, APK and checksum verified.
- PC app 0.5.5 on GitHub; the website announces it since build 145. Download and SHA-512 verified.
- Service: version d6600f42 (before it: b0415caa). Answers and limits requests; a real connection from another network
  is still to be tried.
- Still to be seen on real devices: a phone going from 134 to the new build, a PC from 0.5.4 to 0.5.5, and the new
  Windows Update installing something, which needs a build after the one the phone gets now. Never publish a build
  only for that; if it ever refuses, installing the APK by hand over the old one keeps everything.
- Until a PC has 0.5.5, don't rename by capitals only in My Briefcase: 0.5.4 can delete a file that was also edited or
  has a twin.

Later the same day: phone app build 154 and PC app 0.5.6, both verified as served (checksums, signing key, update lists).
- Seen on real devices: PC 0.5.4 to 0.5.5, QR pairing for Control Phone, a 40 MB `adb push` into My Briefcase and its sync.
- Still to be seen: Windows Update on a phone from 145 to 154; the button Let PC control phone... (does Settings scroll to
  Wireless debugging?); Cut, Copy, Paste and Add Files... on a phone; a file dropped with the mouse on the Phone window;
  the update progress of the PC app, which needs a version after 0.5.6.

For the next time: phone app first (`node tools/release.mjs --publish 0.1.<build>`); for a new PC app raise its version,
commit, `node tools/release-desktop.mjs` (publishes at once), commit `web/`, and release the build of that commit.

### Going back
- Have a copy of `signing/` (key and password) off this PC: without it no phone can ever be updated again.
- An installed phone can't go back to 134 without uninstalling, which loses its desktop. Mistakes are fixed forward,
  with a higher build. To stop more phones from updating: Cloudflare > Pages > windows-95 > roll back to 134.
- The PC app likewise: 0.5.4 stays on GitHub to install by hand, a fix gets a higher version. Service: `wrangler rollback`.
- `release.yml` only starts by hand, with the version and the word `publish`. Its `production` environment has no
  required reviewer, so anyone who can write to the repository can start it.

## Plan (2026-12-29): TV-remote Control PC (media, volume, audio devices)

Owner-requested new scope (the feature freeze for the acceptance run above still stands for everything else):
Control PC gains a Remote pad for media players and YouTube, per-app volume, and audio-device switching through
SoundSwitch. Phased; each phase is releasable alone. This plan does not reorder the open acceptance checks.

Flow today: viewer.js (phone) → WebRTC data channel → host.js → IPC `remote-input` → agent.js `input.handle(msg)` →
protocol.js `commands(msg)` → input.ps1 (SendInput). New message types branch in agent.js and reply over the same
channel, like the existing `screen` / `field` / `drop` messages.

- [x] Phase 1 — media keys reach the PC (small).
  - protocol.js VK map += VolumeMute 173, VolumeDown 174, VolumeUp 175, MediaNext 176, MediaPrev 177, MediaStop 178,
    MediaPlayPause 179, Numpad0 96 (96-105 cheap to add). No new message types: {t:'key', k:'MediaPlayPause'} already
    flows through `commands()`.
  - input.ps1: add 173-179 to the extended-key list (real keyboards E0-prefix multimedia keys); verify against
    MPC-HC and Chrome, keep only if it makes a difference.
  - node --test: the new VK names and values; mods filtering unchanged.
- [x] Phase 2 — Remote pad on the phone (medium).
  - assets/remote/viewer.html + viewer.js: a "Remote" toggle in the toolbar; docked panel in the CD Player style:
    transport |< < >|| >| [], mute + Vol- Vol+ (system, via 173-175), arrows / Enter / Esc cluster (YouTube leanback
    navigation), Alt+Left Back. Everything sends existing message types, so it works with the current PC app too.
  - Every control named for TalkBack (the WebView page needs aria-labels, not the Compose Access layer).
  - Manual: transport works with Chrome in the background (media keys are global); arrows navigate youtube.com/tv.
- [x] Phase 3 — Now playing + focus-free control (SMTC, medium).
  - desktop/remote/media.ps1 (new): persistent powershell.exe 5.1 helper (WinRT projection only exists there; pwsh 7
    can't). Line protocol like input.ps1: `Q` prints sessions JSON; `T toggle|play|pause|next|prev|stop [aumid]` calls
    TryTogglePlayPauseAsync etc.; `S <ms>` seeks via TryChangePlaybackPositionAsync when the session allows it; pushes
    `NP <json>` on SessionsChanged / CurrentSessionChanged / MediaPropertiesChanged / TimelinePropertiesChanged and a
    1 s position tick.
  - desktop/remote/media.js (new): createMedia() mirroring input.js — asar.unpacked script path, windowsHide, lazy
    respawn, line parsing, send(), stop().
  - agent.js: route `media` messages to the helper; broadcast a throttled `np` {sessions, current} to the host window
    (which forwards it to the data channel); stop the helper when remote control goes off.
  - protocol.js: mediaCommands(msg) + validation, node --test.
  - viewer.js: pad LCD strip (title, artist, app, m:ss of m:ss) and a read-only position bar; transport prefers
    {t:'media', a:...} and falls back to the VK media keys when the PC reports no session.
- [x] Phase 4 — Audio devices via SoundSwitch (small).
  - agent.js: `soundSwitchCli` setting in remote.json; discovery order PATH `SoundSwitch.CLI.exe` → configurable path
    in the PC window (owner's copy lives in Z:\SoundSwitch\).
  - {t:'audio', a:'cycle'|'status'} → CLI `switch --type Playback --json` / `status --json` + `devices --json`; reply
    {t:'audioinfo', devices, current}. Cycle with two devices == the owner's Ctrl+Numpad0 habit.
  - viewer.js: device row on the pad — current device name + Switch (+ a picker when more than two). Fallback when the
    CLI is missing: synthesize Ctrl+Numpad0 (Numpad0 96 from Phase 1).
- [x] Phase 5 — Per-app volume (medium, riskiest).
  - The Volume Mixer slider for the playing app (CoreAudio IAudioSessionManager2 → ISimpleAudioVolume), never master
    volume (the owner asked for in-app volume only): volume.ps1 (new, Add-Type COM) or folded into media.ps1; the app
    is found by process name mapped from the SMTC AUMID.
  - {t:'appvol', a:'get'|'set'|'mute', app}; broadcast {t:'appvols', apps:[{name, volume, muted}]}. The pad fader
    targets the playing app, with an app picker as fallback.
  - Fallback if sessions prove flaky: system Vol+/- plus a YouTube macro (click the player, then arrows).
- [ ] Phase 6 — Extras, each independent (stretch): a TV mode button ({t:'launch'} → youtube.com/tv fullscreen in the
  default browser); Play on PC (My Documents long-press → the existing phone→PC transfer → enqueue in VLC
  `--started-from-file` or MPC-HC `/add`, player path in settings); clipboard send to the PC; sleep / lock /
  display-off buttons; JSON-defined macro buttons edited from the PC window.

Done 2026-12-30 (phases 1-5; released the same day as phone build 158 and PC app 0.5.7, before any phone check). Differences from the plan:
- media.ps1 is asked once a second while the pad is open (no WinRT events in PowerShell 5.1); it also holds the volume mixer.
- No seek command: the pad's position bar is read-only, so nothing would call it.
- No SoundSwitch (owner: it was only an example). media.ps1 lists the playback devices and sets the default itself, through
  the undocumented IPolicyConfig interface; the pad has a picker. The calls device is left alone.
- Media and volume keys need the new PC app; arrows, Enter, Esc and Back work with 0.5.6.
- Convenience pass (owner: it must be easier than getting up): "PC Remote" desktop icon and Quick Settings tile open the
  pad directly; the phone's volume buttons change the player's volume; big volume/play buttons and -10s/+10s; the screen
  may sleep while the pad is up. Master volume is only the fallback when the mixer isn't known.
- Verified: node tests, remote e2e with a pretend player, volume mixer read and set on the real PC.
- YouTube: say (Android's recognizer) or type a search; it opens in the PC's default browser and the pad closes so a
  video can be tapped on the picture. "Add to queue" is not built: YouTube offers no key or API for it.
- Not built: lock-screen / notification controls without opening the app (needs a foreground service).
- Still to check: a real player (now playing, transport, app name matching - Waterfox's app id is unknown, the pad has a
  picker), media keys in Chrome and MPC-HC, switching to another audio device, the pad on a phone with TalkBack.

Release rules, every phase: node --test green; Windows tests stay 0 fail with the same 2 skipped (baseline 213 run /
211 pass / 2 skipped). APKs only from CI (a local build is versionCode 1 and won't install over a released build);
check the change on a phone from the CI artifact; never rename published APKs. Release the phone app first
(`node tools/release.mjs --publish 0.1.<build>`), then the PC app (raise its version, `node tools/release-desktop.mjs`,
commit `web/`, release the build of that commit; version.json must carry sha256 and size for builds after 134).

## Done (2026-12-31): badges, widgets, pages, screensavers, sounds
- Badges: `media/Badges.kt`, counted by the existing notification listener; Display Properties switch.
- Pages: `DesktopSlot.page`, `Pages.kt`; layout files with more than one page are version 2 (older apps refuse
  them). The web editor has page buttons (not tried in a browser).
- Widgets: `widgets/`; per phone, not in backups. Widgets cover cells that the grid rules keep icons out of.
- Screensavers: `saver/` (in the launcher while charging, and as an Android DreamService).
- Sounds: `sound/Chimes.kt` synthesizes our own; each event also takes the user's own file.
- Checked: unit tests, lint, release build, and once a throwaway Robolectric walk-through with screenshots
  (not in the repo). NOT checked on a phone: a real widget (add, permission, settings screen, touch), badges
  from real notifications, sounds by ear, drag between pages, swipes, the screensaver timer.

## Done (2026-12-31): Windows XP and Mac OS X themes, CRT mode
- `ui/Skin.kt` (choice and colours), `ui/Mac.kt` (menu bar, Dock, wallpaper), `ui/Crt.kt`. Looks follow
  Desktop_Time_Machine's skins. Kept in its own commit so it can be reverted (a rebrand is possible).
- Checked: unit tests, release build, screenshots in a simulator (not in the repo). NOT checked on a phone:
  touch targets, status bar icons on the Mac menu bar, CRT colour fringing (Android 13+ only), shut-down animation.
