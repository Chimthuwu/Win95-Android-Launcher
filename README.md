# Win95 Launcher

An Android home-screen launcher themed as Windows 95. Kotlin + Jetpack Compose, no Material dependency —
every bevel, button and title bar is drawn by hand in `ui/Win95.kt`.

**Install:** get the phone app (APK) and the Windows app from
[windows-95.pages.dev](https://windows-95.pages.dev/). The phone app then updates itself.

Also in this repo: **`web/`**, a PC editor for the desktop layout, icons, labels and colours with a live
preview. The phone serves it itself: turn on Start -> Settings -> Network..., then open
`http://<phone-ip>:8095` in any browser on your PC - nothing to install. **`desktop/`** is an optional
Electron wrapper around the same files. See `desktop/README.md`.

## Build & run

**Android Studio (easiest):** open this folder, let Gradle sync, press Run on a device or emulator
(API 26+). Then press Home and choose *Win95 Launcher* → *Always*. Switch back any time in
Settings → Apps → Default apps → Home app.

**No Android Studio:** push this folder to GitHub. `.github/workflows/build.yml` runs the tests and builds
a release APK on every push; download it from the run's *Artifacts* and sideload it. It publishes
nothing (see [Checking and releasing](#checking-and-releasing)).

**Command line:** `gradle assembleDebug` (Gradle 8.9+, JDK 17, Android SDK with platform 35).

## What's in it

| Windows 95 thing | What it does here |
|---|---|
| Desktop icons | Tap to open. Press-and-hold then drag to move (snaps to a grid). Hold without dragging for a menu (Open / Delete / Uninstall / Properties). Portrait and landscape each keep their own arrangement; an icon that doesn't fit a smaller grid is hidden until it does. |
| Arrange Icons | Hold the desktop > Arrange Icons: By Name, By Type, By Date (when a program was installed; folders and work programs have no date and come last), Auto Arrange, Line Up Icons, Undo Arrange. It arranges the way the phone is held now; the other way keeps its own arrangement (Auto Arrange applies to both). |
| Pages | Hold the desktop > New Page, and swipe sideways between pages; swiping past the last one does what it did before (Active Desktop, Programs bar). Drag an icon off the side, or hold it > Move to Page. Home returns to page 1. |
| Widgets | Hold the desktop > Add Widget. Each sits in a little window: hold its title bar and drag to move it, or use its button for size, page and Remove. Widgets aren't part of layout backups or the PC editor. |
| Notification window | Swipe down on the desktop for your notifications in a Windows 95 window: tap to open, X to dismiss, Quick Settings for Android's own shade. Needs "Device & app notifications" access; what they say is only read while the window is open and is never saved or sent. Switch off in Display Properties. |
| Notification badges | A count on program and folder icons. Needs "Device & app notifications" access; only the number is used. Switch off in Display Properties. |
| Screen Saver | Off until you pick one in Display Properties > Screen Saver: Flying Windows, 3D Pipes or Starfield, while charging and left alone. Also offered to Android's own screen saver setting. |
| CRT screen | Display Properties: scanlines and dark corners, optional rolling flicker, a colour fringe on Android 13+, and a power-off effect. |
| Sounds | Start > Settings > Sounds: built-in sounds (made in code, not copies of Microsoft's), or your own file for each event. Quiet in silent and vibrate mode. |
| Folders | Hold the desktop > New Folder, then drop programs on it or use Add Programs. |
| Active Desktop | Swipe sideways on the desktop for a panel of small tools: Quick Launch, Recent Programs, Media Player (play, skip, volume, and a timeline to drag when the player allows seeking), Notepad, System Monitor, and optionally the PC, a calendar, Control Panel and games. |
| Recycle Bin | Holds deleted files. Drop an app shortcut on it to remove the shortcut from the desktop. |
| My Computer | Window with a disk-usage readout, a floppy that errors out, and Control Panel (= Android Settings). |
| My Documents | An Explorer for the phone's files: open, send, rename, delete to the Recycle Bin. |
| My Briefcase | A folder shared with the PC: changes sync automatically both ways (see below). **Update All** syncs now. |
| Copying... | Flying paper, blue blocks, and how far a copy really is: My Briefcase, files sent from the PC, and Windows Update. Closing it stops nothing; Cancel does. |
| Taskbar | Start button, a task button per open window (tap = restore / minimise), tray with battery and clock. |
| Start menu | Programs (every installed app, work-profile apps included; hold one for *Create Shortcut*), Documents, Settings, Find, Help, Run, Shut Down. |
| Run… | Type an app name, a URL, or `cmd`, `explorer`, `control`, `calc`, `charmap`, `winver`. |
| Calculator | Start > Programs > Accessories. Standard works from left to right, Scientific does * and / first, as they did. Memory, Copy and Paste, and a real keyboard works too. Not there: Hex/Oct/Bin with And/Or/Xor, and the statistics box. |
| Character Map | Start > Programs > Accessories. Unicode by group or by code (`U+20AC`), in the kinds of letters Android has; it says when a character is borrowed from another font or missing. There are no Windows fonts and no Alt+number codes. |
| Find | **Files or Folders...**: by name (part of it, `*.jpg`, or an exact name in quotes), date, type, size, or words in plain text files, with results as they are found. Also in the menu of a folder in My Documents. **Programs...**: live-filtered app search. |
| Display Properties | Pick the desktop colour (desktop long-press → Properties), icon size and bars, and back up or restore the desktop layout. |
| Date/Time | Tap the clock for a calendar. |
| Shut Down | "It's now safe to turn off your computer", restart (boot screen), or restart in MS-DOS mode. |
| MS-DOS Prompt | Tiny fake shell: `dir`, `start <app>`, `ver`, `cls`, `exit`. |
| Network | Start -> Settings -> Network...: opt-in switch for the PC bridge, shows the address and pairing code. |

**New since build 134** (released 2026-12-26; the phone checks in `todo.md` are still open): the charging bolt on the battery,
shortcuts that survive an app being unavailable for a while, reconnecting to the PC after Wi-Fi drops,
checked update downloads, screen reader support, Notepad saving when you leave the launcher, renaming
files by capitals only, dragging the Media Player's timeline, Arrange Icons, backing up the desktop layout,
Find > Files or Folders, Calculator, Character Map, and the Copying window (totals and Cancel for My Briefcase need PC app 0.5.5).

First run puts My Computer, My Documents, Recycle Bin and your default phone / browser / camera /
messages apps on the desktop.

## Layout of the code

```
app/src/main/java/dev/win95/launcher/
  MainActivity.kt          edge-to-edge activity, HOME intent handling
  LauncherViewModel.kt     all state: apps, desktop grid, windows, menus, launching, shutdown
  Config.kt                the single JSON config (theme, desktop slots, labels, custom icons)
  bridge/Bridge.kt         pairing, protocol and snapshots for the PC editor
  bridge/MiniWebSocketServer.java   small dependency-free HTTP + WebSocket server (hardened, JVM-tested)
  bridge/FileTransfer.kt   PC <-> phone files over the bridge (incl. My Briefcase sync ops)
  bridge/TransferTracker.kt  follows what each PC copies, for the Copying... window
  Transfer.kt / TransferController.kt  copying operations and their windows (ui/CopyingWindow.kt)
  bridge/BriefcaseWatcher.kt  watches My Briefcase, invalidates hashes, nudges the PC
  Files.kt / RecycleBin.kt Explorer (My Documents/My Briefcase) and the phone's Recycle Bin
  FileFind.kt / FindSession.kt / FindController.kt  Find > Files or Folders (ui/FindFilesWindow.kt)
  Folders.kt / DesktopGrid.kt  desktop folders, grid placement and arranging
  LayoutBackup.kt / LayoutController.kt  the layout backup file, and saving/restoring it
  GamesController.kt       Minesweeper/Solitaire state
  Calculator.kt / Characters.kt / Accessories.kt  Calculator and Character Map (ui/CalculatorWindow.kt, ui/CharMapWindow.kt)
  remote/                  phone side of remote-controlling a PC (pairing key, PcLink)
  Model.kt / Data.kt       data classes, app-icon rasterising, disk info
  ui/Access.kt             what screen readers are told, and where their focus goes
  ui/Win95.kt              bevels, buttons, window frame, menu rows  <- the theme lives here
  ui/PixelArt.kt           16x16 icons drawn as text grids + nearest-neighbour renderer
  ui/Desktop.kt            icon grid, tap / long-press / drag gesture, context menu layer
  ui/Explorer.kt           the Explorer windows (My Documents, My Briefcase, rename/delete)
  ui/FolderWindows.kt      desktop folder windows
  ui/NetworkWindow.kt      Network Neighborhood (bridge toggle, pairing, wake-PC)
  ui/SettingsWindows.kt    Display Properties, Icons, Lock Screen settings windows
  ui/RecycleBinWindow.kt / MinesweeperWindow.kt / SolitaireWindow.kt
  ui/Taskbar.kt            Start button, task buttons, tray
  ui/StartMenu.kt          Start menu + cascading submenus
  ui/Windows.kt            window host and each window's contents
  ui/Screens.kt            root composable, shutdown / boot / DOS screens
```

## Phone and PC (Network Neighborhood)

One connection does both jobs: the PC arranges the phone, and the phone sees and controls the PC.

1. On the PC: open the desktop app (`cd desktop`, `npm install`, `npm start`) and tick **Allow my phone to
   connect to this PC**. If Windows Firewall asks, allow private networks only.
2. On the phone: open **Network Neighborhood**, press **Scan QR code** and point it at the PC window. The PC
   window turns into the editor. **Control PC** shows the PC's screen. (No camera? Pick the computer and
   type its 16-character code instead. The scanner is Google Play services'.)

Tap = click, press and hold = right click, drag = drag, two fingers = scroll, pinch = zoom. **Keyboard**
shows the phone keyboard plus Ctrl / Alt / Shift / Win, arrows and shortcuts. The top row has Start,
Desktop, Minimize (the window in front), Windows (pick another) and Full screen. With more than one monitor,
**Screen 1/2** steps through them, left to right.

**Typing:** tap a text field on the PC and the keyboard opens by itself, zoomed to that spot. What you type
waits in a large box; **Send** types it and presses Enter, **Type** leaves Enter to you. **Live** sends each
keystroke as you type it, for games and search-as-you-type. (It opens by itself when the PC's pointer is the
text I-beam, so a few apps that don't use that pointer need the **Keyboard** button.)

The screen is streamed with WebRTC (encrypted), and the set-up is signed with the pairing code (port 8195).
The editing connection is the older WebSocket bridge, which is **not encrypted**. Limits: one monitor at a time,
no sound; Windows doesn't let it control the lock screen, UAC prompts or programs running as administrator.

**Wake-on-LAN:** once paired, Network Neighborhood has **Wake up <PC>**. It only works from the same network
(a wake-up can't be sent over the internet), and the PC has to allow it: enable Wake-on-LAN in its BIOS, and
in Device Manager tick the network card's **Power Management > Allow this device to wake the computer**. A
wired PC is far more reliable than one on Wi-Fi. A woken PC that asks for a password stays at the lock
screen, which can't be controlled from the phone; a PC that was shut down also needs the app to start.

**Lost a phone?** Press **New code** on the PC (or **Remove** beside the phone, which also changes the code).

**My Briefcase** is automatic: `%USERPROFILE%\Documents\My Briefcase` on the PC and `Documents/My Briefcase` on the
phone (the My Briefcase desktop icon) are one folder. Files added, edited, renamed, moved or deleted on either side
appear on the other — with the PC app in the tray and no window open on the phone. If both sides change the same
file while apart, neither is lost: the phone's version is kept beside it as a `(conflict phone …)` copy. Sync runs
inside the desktop app (closing its window hides it to the tray; **Exit** stops sync), over the same home-Wi-Fi
bridge connection. On the Windows desktop the folder gets a **My Suitcase** shortcut (Explorer's title bar reads
"My Briefcase" when open, as that is the folder's real name); the Bridge can also start hidden in the tray at
Windows sign-in (both can be turned off in its settings).
While files are copied, My Briefcase shows a line with **Details** for the Copying window. **Cancel** there (or **Stop
this sync** in the PC's tray) leaves unfinished files as they were and pauses syncing until **Update All** or **Sync now**.
See [desktop/README.md](desktop/README.md#my-briefcase-automatic-two-way-sync).

**From another network:** pair once on Wi-Fi, tick **Also allow from anywhere** on the PC, and Network
Neighborhood shows the PC online wherever you are. That checkbox only appears once you have deployed the
small Cloudflare service yourself and handed its setup file to the PC app — see
[cloud/README.md](cloud/README.md).

## Layout backup files

Display Properties > Back Up... writes `Win95 desktop layout <date>.json` wherever you choose in Android's
file picker; Restore... reads one. The format (version 1) is described at the top of `LayoutBackup.kt`:

* **In it:** icon places for every screen size used (portrait, landscape), folders and what is in them, given
  names and pictures, icon style and size, Auto Arrange, Quick Launch, and what each program is called.
* **Never in it:** pairing code and keys, notes, files, recent programs, colours, other settings.
* A file is checked completely first; if anything in it is wrong, all of it is refused and nothing changes.
  A newer format version is refused too. At most 8 MB.
* Restoring asks first, and keeps the layout it replaces for one Undo Restore.
* Programs this phone doesn't have keep their icon, which works once they are installed. A work program is
  matched to this phone's work profile only if there is exactly one candidate, never to your own copy.
* Icons that don't fit a smaller screen are kept and hidden until there is room.

## Games

**Minesweeper** (tap to uncover, hold to flag; three levels, best times) and **Solitaire** (Klondike, draw
1 or 3, undo; tap a card to send it where it fits, or drag it). Both are in Start > Programs, work offline, and keep the game in progress.

## Screen readers (TalkBack)

Built on Android's own accessibility information; there is no separate mode. **Not yet tried with TalkBack on
a phone**: the steps are in `todo.md`.

* Double-tap opens; double-tap and hold shows the menu that pressing and holding does.
* What takes a drag or a swipe is under TalkBack's **Actions**: moving an icon a cell at a time, and on
  "Desktop" opening Active Desktop, the Programs bar and Android's notifications. A program goes into a
  folder with the folder's **Add Programs**, and off the desktop with **Delete** in its menu.
* Menus and dialog boxes keep what's behind them out of reach; closing one goes back to what opened it.
* Not covered: playing Minesweeper and Solitaire, dragging windows, and the PC's screen in **Control PC**.

## Easy things to change

* **Font:** `W95.Font` in `ui/Win95.kt` is the system sans. Drop a bitmap-style TTF (e.g. W95FA) in
  `res/font/` and point it at that for a much more authentic look.
* **Icons:** edit the text grids in `ui/PixelArt.kt` (`k` black, `w` white, `g` gray, `u` blue, …).
* **App icon pixelation:** `ICON_PX` in `LauncherViewModel.kt` (smaller = chunkier).
* **Wallpaper colours:** `WALLPAPERS` in `Model.kt`.

## The PC bridge

`web/` (index.html, app.js, style.css) is packaged into the APK as assets (`app/build.gradle.kts` adds
`../web` as an asset dir) and served only by exact file name. The server rejects requests whose `Host` is
not an IP address and WebSocket upgrades from other sites' pages (Origin check).

Off by default. Turn it on in Start -> Settings -> Network..., then enter the address and pairing code in
the desktop app. All state is one JSON config (`Config.kt`) stored in SharedPreferences; the PC edits that
same document, so what the preview shows is what the phone has. Security model: pairing code (8 random
characters), lockout after 5 wrong tries, size/connection/idle limits before and after login. **The
connection is not encrypted** - use it on a network you trust. It is only open on the network it was
switched on for: elsewhere it closes, and back there it reconnects by itself. Two networks
can look the same to the phone, so unless the Wi-Fi never really disconnected, the paired PC has to answer
first, signed with the pairing code, or you have to choose **Use here**. That shows a PC with the code is
reachable over that network; it doesn't identify the network itself. The server lives in the launcher process,
so it stops if Android kills the launcher.

## Checking and releasing

* **Every push** runs `.github/workflows/build.yml`: Android, PC and service tests, the signed APK
  (artifact `win95-launcher`) and the PC installer. It publishes nothing.
* **A release** is a separate, deliberate step: Actions > **Release** > Run workflow, with the build's version
  and the word `publish`, or `node tools/release.mjs --publish 0.1.135`. It takes the APK that build made
  (it must have passed, on `main`, and be newer than the live one), checks its signature, name and version,
  and puts it on the website with that commit's `web/`. Phones then update themselves.
* The APK's `versionCode` is the run number of `build.yml`. Don't rename or replace that file: numbering
  would start again at 1, and phones refuse older versions.
* `version.json` holds `versionCode`, `versionName`, `sha256` and `size`. Builds after 134 refuse an update
  without the last two; build 134 and older only read the first, so they update as before.
* A PC app with the checksum rule can't refresh its copy of the APK until a site with checksums is live:
  release the phone app first, then the PC app.

## Known gaps / ideas

* Widgets are resized from their menu, not by dragging their edges.
* Windows can't be resized; there's no maximise.
* Custom labels apply to desktop shortcuts only (not the Start menu list).
* The browser route has no QR pairing: type the address shown on the phone.
* Not built yet: notification/media mirroring.
* The games can't be played with a screen reader.
