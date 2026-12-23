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
   is dropped only when its package is confirmed gone or missing 3 refreshes in a row; saved
   grid slot kept while away (`AppPrune` in AppCatalog.kt, tested).
4. Grid size was applied to positions while settling → icons briefly hidden. `ui/Desktop.kt`
   draws the settled `GridGeo` until a change holds on, then reconciles once.
Diagnostics: logcat tag `Win95Diag` (`Diag.kt`) — every refresh logs who asked + why
("startup", package callbacks, "desktop menu"), durations, counts, prune decisions.
Tests: `AppCatalogTest` (cache round-trip/garbage/prune rules), 12 cases.
Note: `RecycleBinTest` (3) + one `BridgeSecurityTest` symlink case fail on Windows only
(privilege/FS quirks, pre-existing — verified failing on a clean tree; green on CI Linux).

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

## Ideas / not done
- On-device verification of both phases on a real phone (local build was emulator-less).
- Media Player seek requires sessions that report duration; session picking prefers playing.
