// End to end on one PC: the real agent shares the real screen with the phone's viewer page (in an
// Electron window standing in for the WebView), over the real pairing protocol. Input is recorded
// instead of performed, so it never touches your mouse or keyboard.
//   npm run test:remote [-- screenshot.png]
const { app, BrowserWindow, ipcMain } = require('electron');
const assert = require('assert');
const crypto = require('crypto');
const fs = require('fs');
const net = require('net');
const os = require('os');
const path = require('path');
const p = require('../remote/protocol');
const { createInput } = require('../remote/input');

const PORT = 8295;
const VIEWER = path.join(__dirname, '..', '..', 'app', 'src', 'main', 'assets', 'remote', 'viewer.html');
const shot = process.argv.find((a) => a.endsWith('.png'));

app.commandLine.appendSwitch('disable-features', 'WebRtcHideLocalIpsWithMdns');
app.setPath('userData', fs.mkdtempSync(path.join(os.tmpdir(), 'w95-remote-')));

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
async function until(what, check, ms = 20000) {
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
  const agent = createAgent({ input: createInput((l) => lines.push(l)), port: PORT });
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
  ipcMain.on('fake-offer', (_e, sdp) => {
    signal(code, sdp).then(
      (a) => js(`window.onAnswer(${JSON.stringify(a)})`),
      (e) => js(`window.onFail(${JSON.stringify(e.message)}, true)`),
    );
  });
  await phone.loadFile(VIEWER);

  await until('video frames', () => js('document.getElementById("screen").videoWidth > 0'));
  await until('the PC to see the phone', () => agent.status().connected);
  const size = await js('[screen.videoWidth, screen.videoHeight]'.replace(/screen\./g, 'document.getElementById("screen").'));
  console.log('stream', size.join('x'));

  // A tap in the middle of the picture, through the page's own touch handling.
  const touch = (type, points) => phone.webContents.debugger.sendCommand('Input.dispatchTouchEvent', { type, touchPoints: points });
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

  // Typing, with a sticky Ctrl.
  lines.length = 0;
  await js('document.getElementById("kbd").click(); const t = document.getElementById("typing"); t.value += "hi"; t.dispatchEvent(new Event("input"))');
  await js('document.querySelector("[data-mod=ctrl]").click(); const u = document.getElementById("typing"); u.value += "c"; u.dispatchEvent(new Event("input"))');
  await until('typing', () => lines.includes('K 17 0'));
  assert.strictEqual(Buffer.from(lines[0].slice(2), 'base64').toString('utf16le'), 'hi');
  assert.deepStrictEqual(lines.slice(1), ['K 17 1', 'K 67 1', 'K 67 0', 'K 17 0']);

  if (shot) {
    await sleep(500);
    fs.writeFileSync(shot, (await phone.webContents.capturePage()).toPNG());
  }

  // Disconnect from the PC: the phone notices and reconnects; a new code then locks it out.
  agent.openPanel();
  await sleep(500);
  const panel = BrowserWindow.getAllWindows().find((w) => w.getTitle() === 'Phone Remote Control');
  await panel.webContents.executeJavaScript('window.remote.newCode()');
  await until('the old code to be refused', () => js('document.getElementById("message").textContent === "Wrong pairing code."'));
  assert.strictEqual(agent.status().connected, false);

  await agent.enable(false);
  await assert.rejects(signal(code, 'x'), /ECONNREFUSED/);
  agent.stop();
}

app.on('window-all-closed', () => {});
app.whenReady().then(run).then(
  () => { console.log('remote e2e: PASS'); app.exit(0); },
  (e) => { console.error('remote e2e: FAIL', e); app.exit(1); },
);
setTimeout(() => { console.error('remote e2e: FAIL (hung)'); app.exit(1); }, 90000);
