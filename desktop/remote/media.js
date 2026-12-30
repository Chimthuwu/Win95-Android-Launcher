// Runs media.ps1: what is playing on this PC, each program's volume and the audio devices, for the
// phone's remote pad.
// It only runs while a phone has the pad open, and is asked once a second.
const { spawn } = require('child_process');
const path = require('path');
const readline = require('readline');
const { appOf } = require('./protocol');

const SCRIPT = path.join(__dirname, 'media.ps1').replace('app.asar' + path.sep, 'app.asar.unpacked' + path.sep);

function spawnHelper(onLine) {
  const child = spawn(
    'powershell.exe',
    ['-NoProfile', '-NonInteractive', '-ExecutionPolicy', 'Bypass', '-File', SCRIPT],
    { windowsHide: true, stdio: ['pipe', 'pipe', 'pipe'] },
  );
  readline.createInterface({ input: child.stdout }).on('line', onLine);
  child.stderr.on('data', (d) => console.error('media:', String(d).trim()));
  child.stdin.on('error', () => {});
  child.on('error', (e) => console.error('media:', e.message));
  return child;
}

/** The helper's "NP {...}" line -> what the phone is told, or null. */
function parse(line) {
  if (!line.startsWith('NP ')) return null;
  try {
    const { sessions = [], current = null, apps = [], devices = [], device = null } = JSON.parse(line.slice(3));
    return { sessions, current, apps, app: appOf(current, apps), devices, device };
  } catch {
    return null;
  }
}

/** write: where command lines go; by default the PowerShell helper, started on first use. */
function createMedia(write, every = 1000) {
  let child = null;
  let timer = null;
  let listener = () => {};

  const reply = (line) => {
    const info = parse(line);
    if (info && timer) listener(info);
  };

  const send = write || ((line) => {
    if (!child || child.exitCode !== null) child = spawnHelper(reply);
    child.stdin.write(line + '\n');
  });

  return {
    onInfo(fn) { listener = fn; },
    reply,
    send(line) {
      send(line);
      if (timer) send('Q'); // show the result at once
    },
    watch() {
      if (!timer) timer = setInterval(() => send('Q'), every);
      send('Q');
    },
    stop() {
      clearInterval(timer);
      timer = null;
      if (child) child.stdin.end();
      child = null;
    },
  };
}

module.exports = { createMedia, parse };
