// "Control Phone": shows the phone's screen in a window on this PC, using scrcpy
// (https://github.com/Genymobile/scrcpy, Apache 2.0) over USB or Android's Wireless debugging.
// scrcpy is downloaded on first use, pinned to one release and checked against its SHA-256.
const { execFile, spawn } = require('child_process');
const crypto = require('crypto');
const fs = require('fs');
const net = require('net');
const path = require('path');

const VERSION = 'v5.1';
const NAME = `scrcpy-win64-${VERSION}`;
const URL_ZIP = `https://github.com/Genymobile/scrcpy/releases/download/${VERSION}/${NAME}.zip`;
const SHA256 = 'c605b06a5875f54dcceecc499dcee0eca0e3102ecfacf738660c12dbcbdc78d4';
/** SHA-256 of the two executables inside that verified zip, re-checked on every use. */
const EXE_SHA256 = {
  'scrcpy.exe': '2d5262cff7b7848f31e42d01538de358743339ab502657aeb96213aaa9b833ce',
  'adb.exe': '850de62ff164027a78f23f4ff3e38b1c0b697d84b3271e72f27c345aac02bb5a',
};

/** My Briefcase on the phone, as FileTransfer.kt has it (BRIEFCASE_REL). */
const BRIEFCASE = '/sdcard/Documents/My Briefcase';

/** "host:port" on a home network, or '' if it isn't one. Only these are ever handed to adb. */
function homeAddress(raw) {
  const m = /^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3}):(\d{1,5})$/.exec(String(raw || '').trim());
  if (!m) return '';
  const [a, b, c, d, port] = m.slice(1).map(Number);
  if ([a, b, c, d].some((n) => n > 255) || port < 1 || port > 65535) return '';
  // private ranges, link-local, and 100.64/10 (Tailscale and other private overlays)
  const home = a === 10 || (a === 172 && b >= 16 && b <= 31) || (a === 192 && b === 168) ||
    (a === 169 && b === 254) || (a === 100 && b >= 64 && b <= 127);
  return home ? `${a}.${b}.${c}.${d}:${port}` : '';
}

/** `adb devices` -> [{serial, state}], USB first. */
function parseDevices(out) {
  const wireless = (d) => d.serial.includes(':') || d.serial.includes('_adb-tls');
  return out.split(/\r?\n/).map((l) => /^(\S+)\t(\S+)/.exec(l)).filter(Boolean)
    .map((m) => ({ serial: m[1], state: m[2] }))
    .sort((x, y) => wireless(x) - wireless(y));
}

/** `adb mdns services` -> the addresses phones announce to 'connect' to, or while they show a code, for 'pairing'. */
function parseServices(out, kind = 'connect') {
  const line = new RegExp(`_adb-tls-${kind}\\._tcp\\S*\\s+(\\S+)`);
  return out.split(/\r?\n/).map((l) => (line.exec(l) || [])[1])
    .map(homeAddress).filter(Boolean);
}

/** What Android's "Pair device with QR code" reads. The phone then announces itself under [name], with [secret] as its code. */
function newQr() {
  const letters = 'ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789';
  const random = (n) => Array.from({ length: n }, () => letters[crypto.randomInt(letters.length)]).join('');
  const name = `win95-${random(10)}`;
  const secret = random(12);
  return { name, secret, text: `WIFI:T:ADB;S:${name};P:${secret};;` };
}

/** Where the phone that scanned the QR code [name] waits to be paired, or ''. */
function scannedBy(out, name) {
  const line = out.split(/\r?\n/).filter((l) => l.split(/\s/)[0] === name);
  return parseServices(line.join('\n'), 'pairing')[0] || '';
}

const NOT_PAIRED = (at) => `Your phone is there (${at.split(':')[0]}), but it doesn't let this PC in yet. ` +
  'Scan the QR code below, once.';
const NEED_SETUP = 'No phone found. Plug it in with a USB cable (USB debugging on), or scan the QR code below.';

/** dir: where scrcpy is kept. progress(text): what's happening, while it takes a moment. */
function createPhoneControl(dir, progress = () => {}) {
  const home = path.join(dir, NAME);
  const exe = (name) => path.join(home, name);
  let child = null;
  let startedAdb = false;
  let busy = null;
  let qr = null; // the QR code on the screen now

  async function install() {
    // Re-verify the executables we are about to run, every time: a tampered copy
    // in the settings folder must never be executed just because it exists.
    if (fs.existsSync(exe('scrcpy.exe'))) {
      const intact = Object.entries(EXE_SHA256).every(([name, want]) => {
        try { return crypto.createHash('sha256').update(fs.readFileSync(exe(name))).digest('hex') === want; }
        catch { return false; }
      });
      if (intact) return;
      progress('The downloaded scrcpy copy did not verify, so downloading it again...');
    }
    progress('Downloading scrcpy (11 MB, first time only)...');
    const res = await fetch(URL_ZIP, { signal: AbortSignal.timeout(180000) });
    if (!res.ok) throw new Error(`Could not download scrcpy (HTTP ${res.status}).`);
    const zip = Buffer.from(await res.arrayBuffer());
    if (crypto.createHash('sha256').update(zip).digest('hex') !== SHA256) {
      throw new Error('The scrcpy download was damaged or altered, so it was not used.');
    }
    fs.mkdirSync(dir, { recursive: true });
    const tmp = fs.mkdtempSync(path.join(dir, 'unpack-'));
    try {
      const file = path.join(tmp, 'scrcpy.zip');
      fs.writeFileSync(file, zip);
      // Windows' own tar reads zip files (Windows 10 1803 on).
      const tar = path.join(process.env.SystemRoot || 'C:\\Windows', 'System32', 'tar.exe');
      await run(tar, ['-xf', file, '-C', tmp]);
      fs.rmSync(home, { recursive: true, force: true });
      fs.renameSync(path.join(tmp, NAME), home);
    } finally {
      fs.rmSync(tmp, { recursive: true, force: true });
    }
  }

  function run(file, args, timeout = 30000) {
    return new Promise((resolve, reject) => {
      execFile(file, args, { timeout, windowsHide: true }, (err, stdout, stderr) => {
        if (err) reject(new Error((stderr || stdout || err.message).trim()));
        else resolve(`${stdout}${stderr}`);
      });
    });
  }

  const adb = (...args) => run(exe('adb.exe'), args);

  // Remember whether the adb server is ours, so quitting doesn't stop one that was already running.
  async function startAdb() {
    const running = await new Promise((resolve) => {
      const s = net.connect(5037, '127.0.0.1');
      s.on('connect', () => { s.destroy(); resolve(true); });
      s.on('error', () => resolve(false));
    });
    if (running) return;
    // Its output is ignored: the server it leaves running would otherwise hold the pipes open.
    await new Promise((resolve, reject) => {
      const p = spawn(exe('adb.exe'), ['start-server'], { stdio: 'ignore', windowsHide: true });
      p.on('error', reject);
      p.on('exit', resolve);
    });
    startedAdb = true;
  }

  const devices = async () => parseDevices(await adb('devices'));

  /** What phones announce. Just started, adb takes a moment to hear them, so an empty answer is asked again. */
  async function announced(kind, tries = 6) {
    for (let i = 0; ; i++) {
      const found = parseServices(await adb('mdns', 'services').catch(() => ''), kind);
      if (found.length || i >= tries) return found;
      await new Promise((r) => setTimeout(r, 500));
    }
  }

  /** The phone to show: one already attached, else the address typed, else one that announces itself. */
  async function findPhone(address) {
    let list = await devices();
    let refused = '';
    if (!list.some((d) => d.state === 'device')) {
      const targets = address ? [address] : await announced('connect', list.length ? 0 : 6);
      for (const t of targets) await adb('connect', t).catch(() => {});
      if (!address) refused = targets[0] || '';
      if (targets.length) list = await devices();
    }
    const ready = list.find((d) => d.state === 'device');
    if (ready) return ready.serial;
    if (list.some((d) => d.state === 'unauthorized')) {
      throw new Error('Unlock your phone and tap Allow on the USB debugging question, then press Start again.');
    }
    if (refused) throw new Error(NOT_PAIRED(refused));
    return '';
  }

  async function show(serial) {
    // Files dropped on the window go to My Briefcase, which has to exist first.
    await adb('-s', serial, 'shell', `mkdir -p '${BRIEFCASE}'`).catch(() => {});
    return new Promise((resolve) => {
      const p = spawn(exe('scrcpy.exe'), ['-s', serial, '--window-title', 'Phone', '--push-target', BRIEFCASE + '/'], { cwd: home, windowsHide: true });
      child = p;
      let log = '';
      const keep = (d) => { log = (log + d).slice(-4000); };
      p.stdout.on('data', keep);
      p.stderr.on('data', keep);
      // Still running after a few seconds: it's up.
      const up = setTimeout(() => resolve({ ok: true, message: 'Your phone is in the "Phone" window. Drop files on it to put them in My Briefcase.' }), 3000);
      const gone = (why) => {
        if (child === p) child = null;
        clearTimeout(up);
        resolve({ ok: false, message: why });
      };
      p.on('error', (e) => gone(e.message));
      p.on('exit', (code) => gone(code ? (/ERROR: (.*)/.exec(log) || [])[1] || `scrcpy stopped (code ${code}).` : ''));
    });
  }

  async function open(address) {
    if (child) return { ok: true, message: 'Your phone is already open in the "Phone" window.' };
    await install();
    progress('Looking for your phone...');
    await startAdb();
    const serial = await findPhone(address);
    if (!serial) return { ok: false, setup: true, message: NEED_SETUP };
    progress('Opening the phone window...');
    return show(serial);
  }

  async function pairWith(at, code) {
    progress('Pairing with your phone...');
    const out = await adb('pair', at, code);
    if (!/Successfully paired/i.test(out)) throw new Error('Pairing failed. Try it once more.');
    // Give the phone a moment to announce itself.
    for (let i = 0; i < 5; i++) {
      if (await findPhone('').catch(() => '')) return open('');
      await new Promise((r) => setTimeout(r, 1000));
    }
    return { ok: false, setup: true, message: 'Paired, but the phone didn\'t answer yet. Press Start.' };
  }

  // One thing at a time: a second press gets the first one's answer.
  function once(work) {
    if (!busy) {
      busy = work().catch((e) => ({ ok: false, setup: true, message: e.message })).finally(() => { busy = null; });
    }
    return busy;
  }

  return {
    /** address: the "IP address & port" from the phone's Wireless debugging screen, or ''. */
    start: (address) => once(async () => {
      const typed = String(address || '').trim();
      if (typed && !homeAddress(typed)) throw new Error('That address should look like 192.168.1.23:37000.');
      return open(homeAddress(typed));
    }),
    /** The one-time pairing: the 6 digits (and the address, if it isn't found by itself) from "Pair device with pairing code". */
    pair: (address, code) => once(async () => {
      const typed = String(address || '').trim();
      const digits = String(code || '').trim();
      if (typed && !homeAddress(typed)) throw new Error('The pairing address should look like 192.168.1.23:37000.');
      if (!/^\d{6}$/.test(digits)) throw new Error('The pairing code is 6 digits.');
      await install();
      await startAdb();
      // The phone announces the address too, as long as it shows the code.
      const found = typed ? [homeAddress(typed)] : await announced('pairing');
      if (found.length !== 1) {
        throw new Error(found.length ? 'More than one phone is waiting to pair: type the pairing address too.'
          : 'No phone is showing a pairing code. Keep that screen open on the phone, or type the pairing address too.');
      }
      return pairWith(found[0], digits);
    }),
    /** A new QR code to show: its text. It replaces the one before. */
    async qrCode() {
      const mine = qr = newQr();
      await install();
      await startAdb();
      return mine.text;
    },
    /** Waits until the QR code is scanned, then pairs and opens the phone. null when it was taken away. */
    async qrScanned() {
      const mine = qr;
      while (mine && qr === mine) {
        const at = scannedBy(await adb('mdns', 'services').catch(() => ''), mine.name);
        if (at) {
          qr = null; // good for one phone, once
          while (busy) await busy;
          return once(() => pairWith(at, mine.secret));
        }
        await new Promise((r) => setTimeout(r, 700));
      }
      return null;
    },
    qrGone() { qr = null; },
    stop() {
      qr = null;
      if (child) child.kill();
      if (startedAdb) spawn(exe('adb.exe'), ['kill-server'], { stdio: 'ignore', windowsHide: true, detached: true }).unref();
      startedAdb = false;
    },
  };
}

module.exports = { createPhoneControl, homeAddress, newQr, parseDevices, parseServices, scannedBy };
