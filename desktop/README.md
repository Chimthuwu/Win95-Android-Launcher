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
| phone -> PC | `welcome {protocol, app, version, device}` | login OK |
| phone -> PC | `layout {desktopW, desktopH, top, nav, padX, cellW, cellH, taskbar, cols, rows}` | grid geometry in dp |
| phone -> PC | `items {items:[{id,label,kind,icon}]}` | launchable things; `icon` is base64 PNG |
| phone -> PC | `config {config}` | current config; sent after login and on every change |
| phone -> PC | `error {message}`, `pong` | |

Config: `{"v":1,"theme":{wallpaper,titleStart,titleEnd,label,highlight as "#RRGGBB"},"desktop":[{id,col,row}],"labels":{id:text},"icons":{id:base64 PNG}}`.
Ids look like `sys:computer`, `sys:docs`, `sys:bin`, `app:<package>/<activity>`.

The connection is **not encrypted** - home network only.

`dev/mock-phone.js` implements the phone side of this; use it as a reference.
