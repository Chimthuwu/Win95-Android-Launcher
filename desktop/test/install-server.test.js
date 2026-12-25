const test = require('node:test');
const assert = require('node:assert');
const crypto = require('crypto');
const fs = require('fs');
const os = require('os');
const path = require('path');
const { execFileSync } = require('child_process');
const server = require('../install-server');

const APK = Buffer.from('not really an apk');
const good = { versionCode: 200, sha256: crypto.createHash('sha256').update(APK).digest('hex'), size: APK.length };

/** What refresh() leaves in the folder when the website says [info] and sends [body]. */
async function refreshed(info, body) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'win95-apk-'));
  const apk = path.join(dir, 'win95-launcher.apk');
  const real = { fetch: globalThis.fetch, error: console.error, listen: require('http').Server.prototype.listen };
  globalThis.fetch = async (url) => new Response(url.endsWith('.json') ? JSON.stringify(info) : body);
  console.error = () => {};
  require('http').Server.prototype.listen = function () { return this; }; // no port needed
  try {
    server.start(apk);
    // start() keeps the first server, but always takes the new path.
    await server.refresh('https://site.example');
    return fs.readdirSync(dir).sort();
  } finally {
    globalThis.fetch = real.fetch;
    console.error = real.error;
    require('http').Server.prototype.listen = real.listen;
    fs.rmSync(dir, { recursive: true });
  }
}

test('a complete APK is kept', async () => {
  assert.deepStrictEqual(await refreshed(good, APK), ['win95-launcher.apk', 'win95-launcher.apk.version']);
});

test('anything else leaves nothing behind', async () => {
  assert.deepStrictEqual(await refreshed(good, APK.subarray(1)), []);
  assert.deepStrictEqual(await refreshed(good, Buffer.concat([APK, APK])), []);
  assert.deepStrictEqual(await refreshed(good, Buffer.from('not really an apK')), []);
  assert.deepStrictEqual(await refreshed({ versionCode: 200 }, APK), []);
});

test('the website says how to check its APK', () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'win95-site-'));
  try {
    const apk = path.join(dir, 'a.apk');
    const make = (code) => execFileSync(process.execPath,
      [path.join(__dirname, '../../tools/make-site.mjs'), apk, code, path.join(dir, 'site')], { stdio: 'pipe' });
    fs.writeFileSync(apk, APK);
    make('200');
    // versionCode and versionName are all that build 134 and older read.
    assert.deepStrictEqual(JSON.parse(fs.readFileSync(path.join(dir, 'site/version.json'), 'utf8')), { ...good, versionName: '0.1.200' });
    assert.throws(() => make('nonsense'));
    fs.writeFileSync(apk, '');
    assert.throws(() => make('201'));
  } finally {
    fs.rmSync(dir, { recursive: true });
  }
});
