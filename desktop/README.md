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

On the phone: Start -> Settings -> Network..., tick *Allow my PC to connect*, then type the shown
address (e.g. `192.168.1.23:8095`) and pairing code into the app.

What you can do: drag icons around a live preview that uses the phone's real grid; add apps (button or
drag from the Apps tab); rename shortcuts; replace an icon with any image (cropped to a square and
downscaled to 64x64); remove shortcuts (Delete key, button, or drag onto the Recycle Bin); change the five
theme colours or pick a preset; "Open on phone" launches an app. Edits are pushed after ~80 ms; if the
phone changes too, the preview follows.

## Installing the launcher on a phone (QR code)

The connect screen shows an **Install on your phone** QR code. Scan it with the phone's camera.

* **windows-95.pages.dev** links to the APK published next to the page.
* **This Electron app** serves the APK from `desktop/apk/` on your Wi-Fi (port 8096). The phone and PC must
  be on the same network. The first time, Windows may ask whether Electron may accept connections on
  private networks: allow it.

To refresh both with the latest CI build (needs `gh`, and `wrangler` for the deploy):

```
npm run fetch-apk   # only the Electron copy
npm run release     # Electron copy + deploy web/ and the APK to windows-95.pages.dev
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
| PC -> phone | `fs.read {req,path,offset}` | read up to 256 KB of a file -> `fs.data {req,offset,size,data(base64),eof}` |
| PC -> phone | `fs.write {req,path,offset,data,last}` | append to `<name>.part`; on `last` it is renamed (to `name (2).ext` if taken) -> `fs.ok` |
| PC -> phone | `fs.mkdir {req,path}`, `fs.delete {req,path}` | new folder / delete (folders recursively) -> `fs.ok` |
| phone -> PC | `fs.error {req,message}` | a file request failed; paths outside shared storage are always refused |
| phone -> PC | `welcome {protocol, app, version, device, features}` | login OK |
| phone -> PC | `layout {desktopW, desktopH, top, nav, padX, cellW, cellH, taskbar, cols, rows}` | grid geometry in dp |
| phone -> PC | `items {items:[{id,label,kind,icon}]}` | launchable things; `icon` is base64 PNG |
| phone -> PC | `config {config}` | current config; sent after login and on every change |
| phone -> PC | `error {message}`, `pong` | |
| PC -> phone | `getState` | ask for `state` (also sent after login and whenever it changes) |
| PC -> phone | `action {name, id?, win?, text?}` | do what a tap on the phone would. Start menu: `start`, `closeMenus`, `open {id}`, `myComputer`, `documents`, `find`, `help`, `run`, `runCommand {text}`, `shutDownDialog`, `dos`. Settings: `controlPanel`, `display`, `icons`, `lockScreen`, `network`, `defaultHome`, `windowsUpdate`, `about`, `dateTime`, `recycleBin`. Power: `shutDown`, `restart`, `wake`. Windows: `winToggle`, `winFront`, `winMinimize`, `winClose` `{win}`. Icons: `createShortcut`, `deleteShortcut`, `uninstall`, `appInfo` `{id}`, `newFolder`, `lineUp`, `refresh`. Phone: `back`, `home`, `notifications` |
| PC -> phone | `frame` | one picture of the launcher's screen -> `frame {w,h,jpg}`, or `frame {off:true}` while another app is in front. Ask for the next one after each reply |
| PC -> phone | `touch {action,x,y}` | finger `down` / `move` / `up` / `cancel`; x, y are fractions (0-1) of the screen |
| PC -> phone | `scroll {x,y,dy}` | mouse wheel, played as a short drag of `dy` screen heights |
| PC -> phone | `type {text}`, `key {key}` | typing into the focused box; keys: Enter, Backspace, Delete, Tab, Escape (= Back), arrows, Home, End |
| phone -> PC | `state {screen, visible, startOpen, windows:[{id,kind,title,minimized,focused}]}` | what the launcher shows; `screen` is Desktop, SafeToTurnOff, Booting or Dos; `visible` is false while another app is in front |

Config: `{"v":1,"theme":{wallpaper,titleStart,titleEnd,label,highlight as "#RRGGBB"},"desktop":[{id,col,row}],"labels":{id:text},"icons":{id:base64 PNG}}`.
Ids look like `sys:computer`, `sys:docs`, `sys:bin`, `app:<package>/<activity>`.

The connection is **not encrypted** - home network only.

`dev/mock-phone.js` implements the phone side of this; use it as a reference.
