// End to end on one PC: the real agent shares the real screen with the phone's viewer page (in an
// Electron window standing in for the WebView), over the real pairing protocol. Input is recorded
// instead of performed, so it never touches your mouse or keyboard.
//   npm run test:remote [-- screenshot.png]
// With --anywhere it then does it again through the rendezvous service (run locally by wrangler, so
// wrangler must be installed): same machine, so it proves the plumbing, not NAT traversal.
const { app, BrowserWindow, ipcMain } = require('electron');
const assert = require('assert');
const crypto = require('crypto');
const fs = require('fs');
const net = require('net');
const os = require('os');
const path = require('path');
const p = require('../remote/protocol');
const { createInput } = require('../remote/input');
const id = require('../remote/identity');
const { spawn, execSync } = require('child_process');

const PORT = 8295;
const VIEWER = path.join(__dirname, '..', '..', 'app', 'src', 'main', 'assets', 'remote', 'viewer.html');
const shot = process.argv.find((a) => a.endsWith('.png'));
const ANYWHERE = process.argv.includes('--anywhere');
const SERVICE = 'http://127.0.0.1:8798';
const SECRET = 'e2e-secret';
let worker = null;
let viaService = null; // once paired: how signalling goes

app.commandLine.appendSwitch('disable-features', 'WebRtcHideLocalIpsWithMdns');
app.setPath('userData', fs.mkdtempSync(path.join(os.tmpdir(), 'w95-remote-')));

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
async function until(what, check, ms = 20000) {
  if (process.env.W95_TRACE) console.log("until", what);
  const end = Date.now() + ms;
  while (Date.now() < end) {
    if (await check()) return;
    await sleep(100);
  }
  throw new Error('timed out waiting for ' + what);
}

function signal(code, sdp) {
  const nonce = crypto.randomBytes(16).toString('hex');
  return new Promise((resolve, reject) => {
    const s = net.connect(PORT, '127.0.0.1', () => s.write(JSON.stringify({ t: 'offer', nonce, sdp, mac: p.mac(code, 'offer', nonce, sdp) }) + '\n'));
    let out = '';
    s.on('data', (d) => { out += d; });
    s.on('end', () => {
      const r = JSON.parse(out);
      if (r.t !== 'answer') return reject(new Error(r.message));
      assert.strictEqual(r.mac, p.mac(code, 'answer', nonce, r.sdp));
      resolve(r.sdp);
    });
    s.on('error', reject);
  });
}

async function run() {
  const { createAgent } = require('../remote/agent');
  const lines = [];
  if (ANYWHERE) {
    fs.mkdirSync(app.getPath('userData'), { recursive: true });
    fs.writeFileSync(path.join(app.getPath('userData'), 'anywhere.json'), JSON.stringify({ url: SERVICE, secret: SECRET }));
    worker = spawn(`wrangler dev --config "${path.join(__dirname, '..', '..', 'cloud', 'wrangler.toml')}" --port 8798 --ip 127.0.0.1 --var ENROLL_SECRET:${SECRET}`, { shell: true, stdio: 'ignore' });
    await until('wrangler', () => fetch(SERVICE).then(() => true, () => false), 60000);
  }
  let overText = 0; // what the pretend PC pointer is over
  const input = createInput((l) => { lines.push(l); if (l === 'C') input.reply('C ' + overText); });
  // A pretend player and volume mixer: nothing on this PC is paused or turned down by the test.
  const mediaLines = [];
  const media = require('../remote/media').createMedia((l) => {
    mediaLines.push(l);
    if (l === 'Q') setImmediate(() => media.reply('NP ' + JSON.stringify({
      current: 'Chrome',
      sessions: [{ id: 'Chrome', title: 'A rather long video title that has to be cut off', artist: 'Somebody', playing: true, pos: 65000, dur: 600000 }],
      apps: [{ name: 'chrome', label: 'Helium', volume: 70, muted: false }, { name: 'Discord', volume: 100, muted: false }],
      devices: [{ id: 'a', name: 'Speakers' }, { id: 'b', name: 'Headphones' }], device: 'a',
    })));
  }, 200);
  const opened = []; // no browser is started
  const agent = createAgent({ input, media, open: (url) => opened.push(url), port: PORT });
  await agent.resume();
  assert.strictEqual(agent.status().enabled, false, 'off until asked for');
  await agent.enable(true);
  assert.strictEqual(agent.status().error, '');
  const code = agent.status().code;

  const phone = new BrowserWindow({
    width: 420, height: 760, show: true,
    webPreferences: { contextIsolation: true, sandbox: true, preload: path.join(__dirname, 'fake-phone-preload.js') },
  });
  const js = (s) => phone.webContents.executeJavaScript(s);
  let servers = '[]';
  ipcMain.on('fake-prepare', () => js(`window.onPrepared(${JSON.stringify(servers)})`));
  ipcMain.on('fake-offer', (_e, sdp) => {
    (viaService ? viaService(sdp) : signal(code, sdp)).then(
      (a) => js(`window.onAnswer(${JSON.stringify(a)}, '${viaService ? 'internet' : 'lan'}')`),
      (e) => js(`window.onFail(${JSON.stringify(e.message)}, true)`),
    );
  });
  await phone.loadFile(VIEWER);

  await until('video frames', () => js('document.getElementById("screen").videoWidth > 0'));
  await until('the PC to see the phone', () => agent.status().connected);
  const size = await js('[screen.videoWidth, screen.videoHeight]'.replace(/screen\./g, 'document.getElementById("screen").'));
  console.log('stream', size.join('x'));

  // A tap in the middle of the picture, through the page's own touch handling.
  const touch = (type, points) => {
    if (process.env.W95_TRACE) console.log('touch', type);
    return phone.webContents.debugger.sendCommand('Input.dispatchTouchEvent', { type, touchPoints: points });
  };
  phone.webContents.debugger.attach();
  const mid = await js('(() => { const r = document.getElementById("stage").getBoundingClientRect(); return { x: r.x + r.width / 2, y: r.y + r.height / 2 }; })()');
  await touch('touchStart', [mid]);
  await touch('touchEnd', []);
  await until('the click', () => lines.includes('B left 0'));
  assert.deepStrictEqual(lines.slice(0, 4).map((l) => l[0]), ['M', 'B', 'M', 'B']);
  const [, x, y] = lines[0].split(' ').map(Number);
  assert.ok(Math.abs(x - 32768) < 800 && Math.abs(y - 32768) < 800, `centre tap went to ${x},${y}`);

  // Long press = right click.
  lines.length = 0;
  await touch('touchStart', [mid]);
  await sleep(800);
  await touch('touchEnd', []);
  await until('the right click', () => lines.includes('B right 0'));
  assert.ok(!lines.includes('B left 1'));

  // Drag holds the left button from start to finish.
  lines.length = 0;
  await touch('touchStart', [mid]);
  for (let i = 1; i <= 8; i++) { await touch('touchMove', [{ x: mid.x + i * 10, y: mid.y }]); await sleep(20); }
  await touch('touchEnd', []);
  await until('the drag', () => lines.includes('B left 0'));
  assert.ok(lines.indexOf('B left 1') < lines.indexOf('B left 0'));
  assert.ok(lines.filter((l) => l[0] === 'M').length > 3);

  // Typing: it waits in the box until Send, which types it and presses Enter. A sticky Ctrl is a shortcut.
  const type = (s) => js(`(() => { const t = document.getElementById("typing"); t.setRangeText(${JSON.stringify(s)}, t.selectionStart, t.selectionEnd, "end"); t.dispatchEvent(new Event("input")); })()`);
  const press = (selector) => js(`document.querySelector(${JSON.stringify(selector)}).click()`);
  const text = (l) => Buffer.from(l.slice(2), 'base64').toString('utf16le');
  const typedOnPc = () => lines.filter((l) => l !== 'C');
  await sleep(400);
  lines.length = 0;
  await press('#kbd');
  await type('helo');
  await press('[data-key=Backspace]');
  await type('lo');
  await sleep(300);
  assert.deepStrictEqual(typedOnPc(), [], 'nothing reaches the PC until it is sent');
  await press('#send');
  await until('the message', () => lines.includes('K 13 0'));
  assert.strictEqual(text(typedOnPc()[0]), 'hello');
  assert.deepStrictEqual(typedOnPc().slice(1), ['K 13 1', 'K 13 0']);
  lines.length = 0;
  await press('[data-mod=ctrl]');
  await type('c');
  await until('the shortcut', () => lines.includes('K 17 0'));
  assert.deepStrictEqual(typedOnPc(), ['K 17 1', 'K 67 1', 'K 67 0', 'K 17 0']);
  // Live: each keystroke goes straight over.
  lines.length = 0;
  await press('#live');
  await type('hi');
  await until('live typing', () => typedOnPc().length > 0);
  assert.strictEqual(text(typedOnPc()[0]), 'hi');
  await press('#live');
  await press('#kbd');

  // A tap that lands in a text field opens the keyboard by itself and zooms there; a tap elsewhere closes it.
  const open = () => js('!document.getElementById("keys").hidden');
  const zoomed = () => js('document.getElementById("screen").style.transform.match(/scale\\(([\\d.]+)\\)/)[1] > 1.5');
  const stageMiddle = () => js('(() => { const r = document.getElementById("stage").getBoundingClientRect(); return { x: r.x + r.width / 2, y: r.y + r.height / 2 }; })()');
  const tap = async () => {
    await sleep(400);
    await touch('touchStart', [await stageMiddle()]);
    await touch('touchEnd', []);
  };
  assert.strictEqual(await open(), false);
  overText = 1;
  await tap();
  await until('the keyboard to open itself', open);
  assert.strictEqual(await zoomed(), true);
  if (shot) {
    await type('This is what you are about to send');
    await sleep(500);
    fs.writeFileSync(shot.replace('.png', '-typing.png'), (await phone.webContents.capturePage()).toPNG());
    await js('(() => { const t = document.getElementById("typing"); t.value = ""; t.dispatchEvent(new Event("input")); })()');
    await sleep(100);
  }
  overText = 0;
  await tap();
  await until('the keyboard to close itself', async () => !(await open()));
  await until('the view to zoom back out', async () => !(await zoomed()));
  lines.length = 0;

  // The remote pad: what's playing, transport through the player, keys, program volume, audio device.
  const textOf = (id) => js(`document.getElementById("${id}").textContent`);
  await press('#remote');
  await until('now playing', async () => (await textOf('time')) === '1:05 of 10:00');
  assert.strictEqual(await textOf('by'), 'Somebody \u00b7 Helium');
  await until('the audio devices', () => js('document.getElementById("devicePick").value === "a"'));
  await js('(() => { const d = document.getElementById("devicePick"); d.value = "b"; d.dispatchEvent(new Event("change")); })()');
  await until('the other device', () => mediaLines.includes('D Yg=='));
  lines.length = 0;
  await press('[data-media=toggle]');
  await press('[data-step="5"]');
  await js('window.onVolumeKey(1)'); // the phone's volume button
  await press('[data-seek="-10"]');
  await press('[data-send=ArrowRight]');
  await press('#back');
  await press('#appMute');
  await until('the volume', () => mediaLines.includes('V Y2hyb21l 80')); // chrome: 70, two steps of 5
  assert.ok(mediaLines.some((l) => l.startsWith('T seek ') && l.endsWith(' -10000')));
  await until('the pad keys', () => lines.includes('K 18 0'));
  assert.ok(mediaLines.some((l) => l.startsWith('T toggle ')), 'play goes to the player, not the keyboard');
  assert.ok(mediaLines.some((l) => l.startsWith('U ') && l.endsWith(' 1')));
  assert.deepStrictEqual(typedOnPc(), ['K 39 1', 'K 39 0', 'K 18 1', 'K 37 1', 'K 37 0', 'K 18 0']);
  if (shot) {
    await sleep(1800);
    fs.writeFileSync(shot.replace('.png', '-pad.png'), (await phone.webContents.capturePage()).toPNG());
    const size = phone.getContentSize();
    phone.setContentSize(760, 380);
    await sleep(800);
    fs.writeFileSync(shot.replace('.png', '-pad-wide.png'), (await phone.webContents.capturePage()).toPNG());
    phone.setContentSize(...size);
    await sleep(800);
  }
  await js('window.onSpoken("cat videos")'); // what Android's speech box hands back
  await until('YouTube', () => opened.length === 1);
  assert.strictEqual(opened[0], 'https://www.youtube.com/results?search_query=cat%20videos');
  await until('the browser to be brought up full screen', () => lines.some((l) => /^Y -?\d+ -?\d+$/.test(l)));
  assert.strictEqual(await js('document.getElementById("pad").hidden'), false, 'the pad stays');
  await press('#remote'); // put it away: the taps below want the whole picture
  await sleep(500);
  lines.length = 0;

  // Another monitor, where there is one: the picture keeps coming and taps follow it.
  const monitors = require('electron').screen.getAllDisplays().length;
  if (monitors > 1) {
    const button = () => js('document.getElementById("screens").textContent');
    await until('the monitor button', async () => (await button()).endsWith('/' + monitors));
    const tapX = async () => {
      lines.length = 0;
      await sleep(400); // not a double tap
      await touch('touchStart', [mid]);
      await touch('touchEnd', []);
      await until('a tap', () => lines.includes('B left 0'));
      return Number(lines.find((l) => l[0] === 'M').split(' ')[1]);
    };
    const seen = new Map();
    for (let i = 0; i < monitors; i++) {
      const name = await button();
      seen.set(name, await tapX());
      await js('document.getElementById("screens").click()');
      await until('the next monitor', async () => (await button()) !== name);
      const before = await js('document.getElementById("screen").getVideoPlaybackQuality().totalVideoFrames');
      await until('its picture', () => js(`document.getElementById("screen").getVideoPlaybackQuality().totalVideoFrames > ${before}`));
    }
    console.log('monitors', JSON.stringify([...seen]));
    assert.strictEqual(new Set(seen.values()).size, monitors, 'each monitor has its own place');
    lines.length = 0;
  }

  if (shot) {
    await sleep(500);
    fs.writeFileSync(shot, (await phone.webContents.capturePage()).toPNG());
  }

  // A new code on the PC: the phone is dropped, tries again, and is locked out.
  agent.newCode();
  await until('the old code to be refused', () => js('document.getElementById("message").textContent === "Wrong pairing code."'));
  assert.strictEqual(agent.status().connected, false);

  await agent.enable(false);
  await assert.rejects(signal(code, 'x'), /ECONNREFUSED/);

  if (ANYWHERE) await anywhere(agent, phone, js, lines, touch, mid, (s) => { servers = s; });
  agent.stop();
}

/** Pair over the LAN, then connect through the service only. */
async function anywhere(agent, phone, js, lines, touch, mid, setServers) {
  await agent.enable(true);
  agent.setAnywhere(true);
  const me = id.newKeys();
  const code = agent.status().code;
  const nonce = crypto.randomBytes(16).toString('hex');
  const box = p.seal(code, { port: 8095, token: 'TEST-CODE', device: { key: me.publicKey, name: 'Test phone' } });
  const paired = await new Promise((resolve, reject) => {
    const s = net.connect(PORT, '127.0.0.1', () => s.write(JSON.stringify({ t: 'link', nonce, box, mac: p.mac(code, 'link', nonce, box) }) + '\n'));
    let out = '';
    s.on('data', (d) => { out += d; });
    s.on('end', () => resolve(p.unseal(code, JSON.parse(out).box)));
    s.on('error', reject);
  });
  assert.strictEqual(paired.cloud, SERVICE);
  assert.match(paired.macs[0], /^[0-9A-F]{2}(:[0-9A-F]{2}){5}$/);
  await until('the PC to sign in to the service', () => agent.status().cloudState === 'online');

  const pcId = id.idOf(paired.pcKey);
  const post = async (action, body) => (await fetch(`${SERVICE}/v1/pc/${pcId}/${action}`, { method: 'POST', body: JSON.stringify(body) })).json();
  const status = async () => {
    const { challenge } = await post('challenge', {});
    return post('status', { key: me.publicKey, challenge, sig: id.sign(me.privateKey, ['status', pcId, challenge]) });
  };
  const first = await status();
  assert.strictEqual(first.online, true);
  setServers(JSON.stringify(first.iceServers));
  viaService = async (sdp) => {
    const { challenge } = await status();
    const time = Date.now();
    const r = await post('connect', { key: me.publicKey, challenge, time, sdp, sig: id.sign(me.privateKey, ['offer', pcId, challenge, time, id.sha256(sdp)]) });
    if (!r.sdp) throw new Error(r.error);
    assert.ok(id.verify(paired.pcKey, r.sig, ['answer', pcId, id.idOf(me.publicKey), challenge, id.sha256(r.sdp)]));
    return r.sdp;
  };

  phone.webContents.debugger.detach();
  await phone.loadFile(VIEWER);
  phone.webContents.debugger.attach();
  await until('video through the service', () => js('document.getElementById("screen").videoWidth > 0'));
  await until('the PC to see the phone', () => agent.status().connected);
  await until('the route to show', () => js('document.getElementById("status").textContent.startsWith("Internet")'));
  lines.length = 0;
  await touch('touchStart', [mid]);
  await touch('touchEnd', []);
  await until('a click through the internet route', () => lines.includes('B left 0'));

  // Removing the phone on the PC ends the session and it can't come back.
  agent.removeDevice(id.idOf(me.publicKey));
  await until('the session to end', () => !agent.status().connected);
  await sleep(500);
  assert.match((await status()).error, /not allowed/);
  // Nor over Wi-Fi: the code it knows no longer works.
  assert.notStrictEqual(agent.status().code, p.formatCode(code));
  await assert.rejects(signal(code, 'x'), /Wrong pairing code/);
  console.log('anywhere route: PASS');
}

app.on('window-all-closed', () => {});
app.whenReady().then(run).then(
  () => { console.log('remote e2e: PASS'); stopWorker(); app.exit(0); },
  (e) => { console.error('remote e2e: FAIL', e); stopWorker(); app.exit(1); },
);
setTimeout(() => { console.error('remote e2e: FAIL (hung)'); stopWorker(); app.exit(1); }, 150000);

function stopWorker() {
  if (worker) try { execSync(`taskkill /pid ${worker.pid} /T /F`, { stdio: 'ignore' }); } catch { /* gone */ }
  worker = null;
}
