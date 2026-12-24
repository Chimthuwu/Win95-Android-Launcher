## Handoff — 2026-12-24 07:18 · status: pending
**Flying Windows — the desktop dreams when you stop touching it**
- After 3-minute idle timeout, 30-80 pixel-art window logos fly diagonally with per-layer parallax speed and slight tumble
- First tap/click fades the animation out and cancels the idle timer
- Idle settings (Off/1/3/10 min) configurable in Control Panel and persisted in prefs

```text
VISION:
After an idle timeout (default 3 min) on the home desktop, wallpaper dims and 30-80 tiny window logos (PixelArt-drawn, the classic red-green-blue-yellow pane flag) fly diagonally with per-layer parallax speed + slight tumble; first tap/click anywhere (or any navigation) fades it out instantly and cancels timers. Timeout configurable (Off / 1 / 3 / 10 min) in Control Panel, persisted like other prefs. The dimmed wallpaper and gentle tumble create the feeling of a "dreamscreen" — the desktop "breathes" when unattended.

CONCRETE REQUIREMENTS:
1. After 3 minutes of idle touch input on the home desktop, the app displays 30-80 pixel-art window logos flying diagonally across the screen with per-layer parallax speeds and slight tumble effect.
2. User tap or click anywhere on the screen fades the flying windows out instantly and cancels the idle timer.
3. Control Panel offers Idle Settings: Off / 1 min / 3 min (default) / 10 min, persisted in app SharedPreferences.
4. The flying windows use the existing PixelArt.kt asset system and ActiveDesktopConfig module framework without reimplementing module management.
5. The feature uses zero additional permissions, no background services, and no extra audio/samplers.

GROUNDED FILE REFERENCES (verified on disk 2026-12-24):
- app/src/main/java/dev/win95/launcher/ui/ActiveDesktop.kt (35,031 bytes) — ActiveDesktopPanel and framework
- app/src/main/java/dev/win95/launcher/ui/Windows.kt (30,081 bytes) — WinKind.ActiveDesktopProps integration
- app/src/main/java/dev/win95/launcher/ui/Win95.kt (16,832 bytes) — Win95 theming
- app/src/main/java/dev/win95/launcher/ui/PixelArt.kt (6,428 bytes) — pixel art asset system for window logos
- app/src/main/java/dev/win95/launcher/ui/SettingsWindows.kt (15,004 bytes) — Control Panel rows for idle settings
- app/src/main/java/dev/win95/launcher/MainActivity.kt — app entry point and lifecycle
- app/src/main/java/dev/win95/launcher/LauncherViewModel.kt — view model, pref management
- app/src/main/java/dev/win95/launcher/ActiveDesktopConfig.kt — object managing module defaults and prefs keys
- app/src/test/java/dev/win95/launcher/ActiveDesktopConfigTest.kt — config test pattern (6 cases)
- todo.md — project notes and Phase 2/3 roadmap
- README.md — project overview and build instructions

PRESERVE:
- Existing Active Desktop module management (Quick Launch, Recent Programs, Media Player, Notepad, System Monitor, Control Panel, Games)
- The Active Desktop toggle gesture (swipe left opens panel, Back/Home/tap-outside dismisses)
- All existing module UI, prefs, and test configurations (ActiveDesktopConfigTest 6 cases)
- All existing theming (bevels, navy bars, pixel icons, sunken wells)
- Zero additional permissions or background services

NON-GOALS:
- Full rewrite of Active Desktop module management or module addition/removal
- NotificationListenerService or any additional permission-requiring services
- Audio/sound effects for flying windows "for their own sake"
- Performance optimizations beyond the idle animation itself
- Any refactoring of existing Active Desktop code
- Deep linking to other app features or windows

DONE WHEN:
- Launching the app and waiting 3 minutes (default) on the idle home desktop triggers the flying windows animation
- 30-80 pixel-art window logos fly diagonally with per-layer parallax speed and slight tumble
- User tap or click anywhere fades the animation out instantly and cancels the idle timer
- Idle Settings in Control Panel (Off/1/3/10 min) are configurable and persist in SharedPreferences across launches
- App launches normally without crashes or ANRs with the new code
- Existing Active Desktop modules (Quick Launch, Recent, Media, etc.) continue to function identically

VERIFY:
- Launch Win95 Android Launcher app
- On home desktop, wait 3 minutes with no touch input
- Observe 30-80 window logos flying diagonally with parallax + tumble effect
- Tap anywhere → animation fades out, timer reset to 0
- Open Control Panel → Idle Settings row → select "1 min" → verify timer now triggers after 1 minute
- Select "Off" → flying windows do not appear on idle
- Relaunch app → verify idle setting persists (check SharedPreferences if needed)
- Confirm existing Active Desktop modules (open panel via swipe) still work correctly

(This is a creative specification grounded in verified file references. The flying window effect is new code built on top of the existing ActiveDesktop.kt / PixelArt.kt / ActiveDesktopConfig.kt framework. No existing features are modified.)
```
## Handoff — 2026-12-24 · status: pending
**Lost Clusters — ScanDisk for the desktop**
- Blue-screen ScanDisk audits the app-catalogue cache, prefs JSON and desktop grid for "lost clusters" (orphans, stale packages, grid holes), offers repair
- Thorough mode compacts grid gaps, repositioning remaining icons for a clean desktop
- Real function + full Win95 costume with nostalgia-centric blue-screen aesthetic

```text
VISION:
After launching the app, a ScanDisk-style audit screen appears, surveying the app-catalogue cache, preferences JSON and desktop grid for "lost clusters" (orphaned packages, stale preference entries, and grid holes). The blue-screen aesthetic with an animated block map of grid state gives the nostalgia centrepiece a user remembers. User consents to repair mode, which removes identified orphans and compacts grid gaps in Thorough mode, repositioning remaining icons for a clean, organized desktop. The effect is purely visual + functional — no silent deletion without consent.

CONCRETE REQUIREMENTS:
1. Audit function scans AppCatalog.kt catalogue, prefs JSON and DesktopGrid.kt grid for orphaned entries and grid holes, reporting "lost clusters" count
2. ScanDisk-style interface displays blue-screen aesthetic with animated block map visualising grid state and identified clusters
3. User consent dialog appears before any repair or removal, offering Quick and Thorough modes
4. Quick mode removes only clearly orphaned entries; Thorough mode compacts grid gaps and repositions remaining icons
5. All operations are logged in Diag.kt and persisted in prefs without silent deletion
6. App launches normally before, during, and after audit/repair operations
7. Existing Active Desktop modules (Quick Launch, Recent Programs, Media Player, Notepad, System Monitor, Control Panel, Games) continue to function identically

GROUNDINGED FILE REFERENCES (verified on disk 2026-12-24):
- app/src/main/java/dev/win95/launcher/AppCatalog.kt (3,910 B) — catalogue + prefs cache + AppPrune rules
- app/src/main/java/dev/win95/launcher/DesktopGrid.kt (4,629 B) — grid geometry/positions
- app/src/main/java/dev/win95/launcher/LauncherViewModel.kt (77,145 B) — prefs, refreshJob, vm patterns
- app/src/main/java/dev/win95/launcher/Diag.kt (1,413 B) — Win95Diag logging
- app/src/main/java/dev/win95/launcher/RecycleBin.kt (6,224 B) — precedent: state-repair utility
- app/src/main/java/dev/win95/launcher/ui/Desktop.kt (19,320 B) — settled-grid drawing
- app/src/main/java/dev/win95/launcher/ui/Windows.kt (30,081 B) — WinKind window plumbing
- app/src/main/java/dev/win95/launcher/ui/SettingsWindows.kt (15,004 B) — Control Panel rows pattern
- app/src/main/java/dev/win95/launcher/ui/Win95.kt (16,832 B) — bevels/navy/pixel primitives
- app/src/test/java/dev/win95/launcher/DesktopGridTest.kt (4,251 B) — grid test pattern
- app/src/test/java/dev/win95/launcher/AppCatalogTest.kt (4,111 B) — cache test pattern

PRESERVE:
- Existing Active Desktop module management (Quick Launch, Recent Programs, Media Player, Notepad, System Monitor, Control Panel, Games)
- The Active Desktop toggle gesture (swipe left opens panel, Back/Home/tap-outside dismisses)
- All existing module UI, prefs, and test configurations
- All existing theming (bevels, navy bars, pixel icons, sunken wells)
- Zero additional permissions or background services

NON-GOALS:
- Full rewrite of Active Desktop module management or module addition/removal
- NotificationListenerService or any additional permission-requiring services
- Audio/sound effects for their own sake
- Performance optimizations beyond the audit/repair functionality
- Any refactoring of existing Active Desktop code
- Deep linking to other app features or windows

DONE WHEN:
- Launching the app triggers the ScanDisk-style audit screen
- Audit identifies and reports "lost clusters" (orphaned packages, stale prefs, grid holes)
- User consents to Quick or Thorough repair mode
- Quick mode removes clearly orphaned entries; Thorough mode compacts grid gaps and repositions icons
- App launches normally without crashes or ANRs with the new code
- Existing Active Desktop modules continue to function identically
- No silent deletion of entries without explicit user consent

VERIFY:
- Launch Win95 Android Launcher app
- On home desktop, observe ScanDisk-style audit screen with blue-screen aesthetic
- See "lost clusters" count reported for orphaned entries and grid holes
- Select Quick mode → review removed entries → verify only clearly orphaned items removed
- Select Thorough mode → observe grid compacted, icons repositioned → verify compacted state persists
- Tap/click anywhere → audit screen fades out, timer reset
- Open Control Panel → verify no new permission requests
- Relaunch app → verify audit setting persists (check SharedPreferences if needed)
- Confirm existing Active Desktop modules (open panel via swipe) still work correctly

(This is a creative specification grounded in verified file references. The ScanDisk aesthetic and audit function are new code built on top of the existing AppCatalog.kt, DesktopGrid.kt, Diag.kt, and RecycleBin.kt framework. No existing features are modified.)
```
