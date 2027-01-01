// Runs input.ps1 and feeds it the phone's input. Remembers what is held down, so a dropped
// connection never leaves a mouse button or modifier stuck.
const { spawn } = require('child_process');
const path = require('path');
const readline = require('readline');
const { commands } = require('./protocol');

// Inside an installed app the script is unpacked next to app.asar (PowerShell can't read inside it).
const SCRIPT = path.join(__dirname, 'input.ps1').replace('app.asar' + path.sep, 'app.asar.unpacked' + path.sep);

function spawnHelper(onLine) {
  const child = spawn(
    'powershell.exe',
    ['-NoProfile', '-NonInteractive', '-ExecutionPolicy', 'Bypass', '-File', SCRIPT],
    { windowsHide: true, stdio: ['pipe', 'pipe', 'pipe'] },
  );
  readline.createInterface({ input: child.stdout }).on('line', onLine);
  child.stderr.on('data', (d) => console.error('input:', String(d).trim()));
  child.stdin.on('error', () => {});
  child.on('error', (e) => console.error('input:', e.message));
  return child;
}

/** write: where command lines go; by default the PowerShell helper, started on first use. */
function createInput(write) {
  let child = null;
  const held = new Map(); // "B left" / "K 17" -> the line that releases it

  const asked = { C: [], Y: [] }; // waiting for an answer, by question

  function reply(line) {
    const m = /^([CY]) ([01])$/.exec(line);
    if (m && asked[m[1]].length) asked[m[1]].shift()(m[2] === '1');
  }

  const send = write || ((line) => {
    if (!child || child.exitCode !== null) child = spawnHelper(reply);
    child.stdin.write(line + '\n');
  });

  function run(line) {
    const [op, what, state] = line.split(' ');
    if (op === 'B' || op === 'K') {
      if (state === '1') held.set(`${op} ${what}`, `${op} ${what} 0`);
      else held.delete(`${op} ${what}`);
    }
    send(line);
  }

  function ask(question) {
    return new Promise((resolve) => {
      const waiting = asked[question[0]];
      const done = (value) => { clearTimeout(timer); resolve(value); };
      const timer = setTimeout(() => { waiting.splice(waiting.indexOf(done), 1); resolve(null); }, 3000);
      waiting.push(done);
      send(question);
    });
  }

  return {
    handle(msg, on) { commands(msg, on).forEach(run); },
    /** Is the pointer over text? true or false, or null if the helper didn't say. */
    probe: () => ask('C'),
    /** Puts the browser showing YouTube in front and full screen, on the monitor at pixel [at]; false while there's none yet. */
    showYouTube: (at) => ask(at ? `Y ${Math.round(at.x)} ${Math.round(at.y)}` : 'Y'),
    reply,
    releaseAll() { [...held.values()].forEach(run); },
    stop() {
      this.releaseAll();
      if (child) child.stdin.end();
      child = null;
    },
  };
}

module.exports = { createInput };
