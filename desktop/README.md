# Win95 Launcher Bridge (PC editor)

Edits the phone launcher's desktop over your Wi-Fi. The editor is the static page in `../web`; there are
three ways to open it, all identical:

1. **Browser, nothing installed:** on the phone enable Start -> Settings -> Network..., then open the
   `http://<phone-ip>:8095` it shows. The address is filled in for you; enter the pairing code.
2. **This Electron app** (below), which loads `../web/index.html` from disk and connects to an address
   you type.
3. **Any static server** (`npx serve ../web`), then type the phone's address. Note a page served over
   *https* (e.g. Cloudflare) cannot connect to the phone's unencrypted `ws://` - browsers block it.

```
cd desktop
npm install
npm start          # real use
npm run mock       # a fake phone on 127.0.0.1:8095, code TEST-CODE; also serves the browser editor at http://127.0.0.1:8095/
```

On the phone: Start -> Settings -> Network..., tick **Allow**, then type the shown
address (e.g. `192.168.1.23:8095`) and pairing code into the app.

What you can do: drag icons around a live preview that uses the phone's real grid; add apps (button or
drag from the Apps tab); rename shortcuts; replace an icon with any image (cropped to a square and
downscaled to 64x64); remove shortcuts (Delete key, button, or drag onto the Recycle Bin); change the five
theme colours or pick a preset; "Open on phone" launches an app. Edits are pushed after ~80 ms; if the
phone changes too, the preview follows.

## Phone pairing and remote control

The app has one window: it shows a QR code and the pairing code, and once the phone has linked (Network Neighborhood >
Connect) it becomes the editor. Closing the window hides it to the tray — background work (below) keeps running;
**Exit** in the tray menu is what stops the app.

| Port | Use |
|---|---|
| UDP 8195 | discovery: `WIN95-PC?1` -> `{app, name, port}` |
| TCP 8195 | one line `{t:"link", nonce, box, mac}` -> `{t:"linked", mac}`: how to reach the phone's bridge |
| TCP 8195 | one line `{t:"offer", nonce, sdp, mac}` -> `{t:"answer", sdp, mac}`: screen sharing |

`mac` is HMAC-SHA256 over the message type, nonce and payload (newline-separated), keyed by the pairing
code; `box` is the bridge's port and password, AES-256-GCM encrypted. Input travels on the WebRTC data
channel (`remote/protocol.js`) to `remote/input.ps1` (`SendInput`). The QR code is
`win95pc://pair?host=&port=&code=&name=`; the phone only accepts home-network addresses from it.

## My Briefcase (automatic two-way sync)

My Briefcase is a shared folder, like the Windows 95 original: add, edit, rename, move or delete a file on either
device and it appears on the other, with no app open on either side. It runs in this app's main process, so closing
the editor window (it hides to the tray) does not stop it; **Exit** in the tray menu does. The tray menu shows its
state and can open the PC folder.

| Side | Folder |
|---|---|
| PC | `%USERPROFILE%\Documents\My Briefcase` (or `$WIN95_BRIEFCASE_DIR` for development) |
| Phone | `Documents/My Briefcase` in shared storage — the **My Briefcase** desktop icon, or any file manager |

Both are ordinary folders in each device's own file manager. How it decides what changed: the PC keeps the last
state both sides agreed on (`briefcase-state.json` in the app's settings folder) and, on every pass, compares it
with a fresh hash scan of both folders. Only-one-side-changed propagates; both-changed keeps both versions — the
PC's under the real name, the phone's beside it as `name (conflict phone 20260830-121500).ext` on both devices —
and a delete racing an edit brings the edited file back instead of losing it. Renames (files and folders) are
detected by content, so a move is a move, not a copy. Changes are noticed by a folder watch on the PC, a folder
watch on the phone (`briefcase.changed`), and a 20-second poll as a safety net, on top of the reconnect scan after
any time apart. Transfers are chunked (256 KB) and staged through temp files whose size and SHA-256 must match
the manifest entry before they are committed over the old file (old version kept as a backup until the new one is
in place), so a half file never appears under its real name and a bad transfer changes nothing; a file locked or
busy on one side is retried next pass, not fatal. Destructive operations are conditional: each carries the
destination state it was planned against (SHA-256 for files, a subtree fingerprint for folders) and both sides
re-check it at execution time — if the destination changed since the scan, the operation is refused as stale,
the newer content is preserved untouched, the baseline does not advance, and the next pass replans from fresh
state. If either side's scan is incomplete (a folder could not be
read, a file could not be hashed, a symlink is in the way), the pass applies nothing at all — an unreadable
folder is never read as "deleted everything" — and retries with the last good state intact. Every sync operation
(read, write, scan, mkdir, rename, delete) is confined to the briefcase folder on both sides, and the PC validates
every path in the phone's manifest before using it locally. The saved phone pairing is its own record
(`briefcase-target.json`, token DPAPI-encrypted): it survives remote-control stops, window closes and app
shutdowns, and is cleared only by removing the device, changing the pairing code, or **Forget this phone** in
settings.

### My Suitcase, and starting at sign-in

On the Windows desktop the folder appears as **My Suitcase**: a shortcut (created on first launch) with a
Windows 95 briefcase icon, opening `%USERPROFILE%\Documents\My Briefcase` in Explorer. Explorer's title bar will
read “My Briefcase” when open, because that is the folder's real name — the shortcut is the Suitcase, the folder
is the Briefcase. It is a plain shortcut to the real folder — not an app window, not a second copy — and it works
whether or not the Bridge is running.
Settings (in the editor's connect window, under **My Suitcase & sign-in**) control both behaviours below:

* **Create My Suitcase on my desktop** (on by default): create it, remove it (files are never touched; removing
  also turns automatic creation off, so it stays gone across restarts until you re-enable it), or recreate it if
  it goes missing. If a shortcut with that name already exists that isn't ours, it is left alone and you can
  create **My Suitcase (Win95)** instead. Uninstalling the Bridge removes only our own shortcut.
* **Start Win95 Launcher Bridge when I sign in to Windows** (on by default in the installed app): at sign-in the
  Bridge starts in the tray only — sync engine running, saved phone restored and reconnecting — with no editor
  window. Launching it yourself still opens the editor. (In a dev checkout the checkbox is stored but only the
  installed app registers the login item.)

Limits, honestly:

* **Home Wi-Fi only.** Sync rides the same unencrypted bridge WebSocket as everything else (pairing-code
  authenticated, path-checked on the phone, and the sync ops may only touch the briefcase folder). The phone's
  BridgeGuard still switches the bridge off on another network or after 30 idle minutes; sync then waits, and
  reconciles when the bridge is on and the phone is reachable again.
* **Desktop app only.** The browser editor has no background process, so in a browser My Briefcase is just a
  folder in the manual Files tab. Sync needs this app running (tray is fine).
* Dotfiles and in-flight temp files are not synced; a symlink in the folder pauses the pass (see above) rather
  than being followed or silently dropped. A delete propagated from the PC lands in the phone's Recycle Bin
  (undoable on the phone); a delete on the PC is gone from the PC for good, as in Windows.
* The first sync hashes both folders once. After that, unchanged large files are not re-read on every pass
  (size + time + cached hash), but watched changes invalidate their cache entries immediately and both sides
  fully re-hash periodically (10 minutes), so an edit that preserves size and timestamp is still caught.

## Control Phone (the phone on the PC)

**Control Phone** runs [scrcpy](https://github.com/Genymobile/scrcpy) (`phone.js`): the phone's screen in a
window, driven by the PC's mouse and keyboard. The first press downloads the pinned release into the app's
settings folder and checks its SHA-256. The phone needs **USB debugging** (cable) or, on Android 11+,
**Wireless debugging** (paired once from the same window). This is Android's debugging link, separate from
the launcher's pairing code. Home-network addresses only.

## Updates

The installed app (0.3.0 on) updates itself: `update.js` reads `latest.yml` from the website, downloads the
installer in the background and offers to restart. `node tools/release-desktop.mjs` publishes both: bump
the version in `package.json` first. A checkout run with `npm start` doesn't update itself.

Reaching the PC from other networks (`remote/cloud.js`, `remote/identity.js`) is described in
[cloud/README.md](../cloud/README.md).

Tests: `npm test` (remote protocol/server, scrcpy parsing, and the briefcase sync engine/planner/
pairing/shortcut suites), `npm run test:remote` (shares your real screen with a stand-in
phone window on this PC; input is recorded, not performed), `npm run test:anywhere` (the internet service,
run locally; needs `wrangler`). CI also builds the packaged installer as a smoke check.

The installed app runs only the editor built into it, so editor changes reach it with a new installer:
bump `version` in `package.json`, `npm run dist`, and publish it (`tools/release-desktop.mjs`), which
regenerates `web/latest.yml`/`web/download.json`. Commit and push those two files, then release that build
(see "Checking and releasing" in the main README): installed apps see the new version only then.

## Installing the launcher on a phone (QR code)

The connect screen shows an **Install on your phone** QR code. Scan it with the phone's camera.

* **windows-95.pages.dev** links to the APK published next to the page.
* **This Electron app** serves the APK from `desktop/apk/` on your Wi-Fi (port 8096). The phone and PC must
  be on the same network. The first time, Windows may ask whether Electron may accept connections on
  private networks: allow it.

To refresh them with a CI build (needs `gh`):

```
npm run fetch-apk                                # the Electron copy; publishes nothing
node ../tools/release.mjs --publish 0.1.<build>  # the website, and so every phone
```

## Protocol (JSON text frames over WebSocket, port 8095 by default)

The first frame must be `{"type":"hello","token":"ABCD-EFGH"}`. Before login frames are capped at 4 KB,
after login at 8 MB; 5 bad codes lock the phone out for 60 s; max 8 sockets; the phone pings every 20 s
and drops silent clients after 60 s.

| Direction | Message | Meaning |
|---|---|---|
| PC -> phone | `hello {token}` | authenticate |
| PC -> phone | `setConfig {config}` | replace the config (phone sanitises it and echoes `config`) |
| PC -> phone | `getConfig`, `getItems`, `ping` | request state / keep alive |
| PC -> phone | `launch {id}` | open an app or system item on the phone |
| PC -> phone | `fs.list {req,path}` | list a folder of the phone's shared storage (`""` = root, shown as `C:\`) |
| PC -> phone | `fs.read {req,path,offset}` | read up to 256 KB of a file -> `fs.data {req,offset,size,mtime,data(base64),eof}` |
| PC -> phone | `fs.write {req,path,offset,data,last}` | append to `<name>.part`; on `last` it is renamed (to `name (2).ext` if taken) -> `fs.ok` |
| PC -> phone | `fs.write {..., size, batch:{id,files,bytes,done}}` | optional: the file's size and the group it is copied with, for the phone's Copying window. With `size` the phone also refuses a file that arrives short or doesn't fit |
| PC -> phone | `fs.write {req,path,offset,data,last,replace:true,briefcase:true}` | My Briefcase sync: stages to `<name>.briefcase-part` and replaces the target on `last` -> `fs.ok {path,size,mtime,hash}` |
| PC -> phone | `fs.scan {req,path,briefcase:true,verify}` | recursive listing for sync -> `fs.scan {req,path,entries:[{path,dir,size,mtime,hash}],complete,errors}` (`verify:true` re-hashes ignoring caches; `complete:false` means "do not trust this listing") |
| PC -> phone | `fs.rename {req,path,to,briefcase:true}` | move/rename inside My Briefcase (refused outside it, and onto an existing name) -> `fs.ok` |
| PC -> phone | `fs.mkdir {req,path}`, `fs.delete {req,path}` | new folder / delete (to the phone's Recycle Bin) -> `fs.ok` (sync adds `briefcase:true` to both, and to `fs.read`) |
| phone -> PC | `briefcase.changed {user}` | My Briefcase changed on the phone; reconcile now. `user:true`: Update All was pressed, which also ends a pause |
| PC -> phone | `hello {..., client:"win95-briefcase", progress:true}` | this connection is My Briefcase, and reports its progress |
| PC -> phone | `briefcase.progress {id,phase,name,to,conflict,bytes,totalBytes,files,totalFiles,conflicts,text}` | how pass `id` is going. `phase`: `scan`, `copy`, `verify`, `apply`, then `done`, `failed` or `cancelled`; or `paused`. At most 5 a second, no answer. Quiet checks that find nothing send none |
| phone -> PC | `briefcase.cancel {id}` | stop that pass. The agreed state stays as it was, and syncing waits for `user:true` or **Sync now** |
| phone -> PC | `fs.error {req,message}` | a file request failed; paths outside shared storage are always refused |
| phone -> PC | `welcome {protocol, app, version, device}` | login OK |
| phone -> PC | `layout {desktopW, desktopH, top, nav, padX, cellW, cellH, taskbar, cols, rows, barW, barSide}` | grid geometry in dp (`barW`/`barSide` describe a docked Programs bar) |
| phone -> PC | `items {items:[{id,label,kind,icon}]}` | launchable things; `icon` is base64 PNG |
| phone -> PC | `config {config}` | current config; sent after login and on every change |
| phone -> PC | `error {message}`, `pong` | |

Config: `{"v":1,"theme":{wallpaper,titleStart,titleEnd,label,highlight as "#RRGGBB"},"desktop":[{id,col,row}],"labels":{id:text},"icons":{id:base64 PNG},"folders":[{id,name,items:[ids],icon}]}`.
Ids look like `sys:computer`, `sys:docs`, `sys:bin`, `app:<package>/<activity>`.

The connection is **not encrypted** - home network only.

`dev/mock-phone.js` implements the phone side of this; use it as a reference.
