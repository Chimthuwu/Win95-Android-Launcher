// Wake-on-LAN, the PC's part: the phone can only wake this PC if it knows the network cards'
// hardware (MAC) addresses, so they are handed over at pairing. The phone sends the wake-up itself.
const { execFile } = require('child_process');
const os = require('os');

/** Text holding MAC addresses in any of the usual spellings -> ["AA:BB:CC:DD:EE:FF", ...]. */
function macsIn(text) {
  const found = (String(text).match(/\b[0-9a-f]{2}([:-][0-9a-f]{2}){5}\b/gi) || [])
    .map((m) => m.toUpperCase().replace(/-/g, ':'))
    .filter((m) => m !== '00:00:00:00:00:00');
  return [...new Set(found)].slice(0, 6);
}

/** Every real network card, including a cable that isn't plugged in right now. */
function readMacs() {
  const listed = () => macsIn(Object.values(os.networkInterfaces()).flat().filter((a) => !a.internal).map((a) => a.mac).join(' '));
  if (process.platform !== 'win32') return Promise.resolve(listed());
  return new Promise((resolve) => {
    execFile('powershell.exe', ['-NoProfile', '-NonInteractive', '-Command', '(Get-NetAdapter -Physical).MacAddress'],
      { windowsHide: true, timeout: 8000 }, (failed, out) => {
        const macs = failed ? [] : macsIn(out);
        resolve(macs.length ? macs : listed());
      });
  });
}

module.exports = { macsIn, readMacs };
