// Builds the Windows installer for the desktop app and publishes it for the website's
// "Download for Windows" button.
//
//   node tools/release-desktop.mjs             build, upload, redeploy the website
//   node tools/release-desktop.mjs --no-build  upload the installer already in desktop/dist
//
// The installer (~80 MB) is too big for Cloudflare Pages (25 MB per file), so it goes into the
// Cloudflare R2 bucket below, served from its public r2.dev address. The first run creates the
// bucket and switches that public address on. web/download.json then tells the website where it is.
import { execFileSync } from 'node:child_process';
import { readFileSync, statSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const ROOT = join(dirname(fileURLToPath(import.meta.url)), '..');
const BUCKET = 'windows-95-downloads';
const FILE = 'Win95-Launcher-Bridge-Setup.exe';
const win = process.platform === 'win32';

const sh = (cmd, args, opts = {}) =>
  execFileSync(cmd, args, { cwd: ROOT, encoding: 'utf8', stdio: ['ignore', 'pipe', 'inherit'], shell: win, ...opts });
const wrangler = (...args) => sh('npx', ['wrangler', ...args]);

// 1. Build
if (!process.argv.includes('--no-build')) {
  console.log('Building the installer...');
  execFileSync('npm', ['run', 'dist'], {
    cwd: join(ROOT, 'desktop'), stdio: 'inherit', shell: win,
    env: { ...process.env, CSC_IDENTITY_AUTO_DISCOVERY: 'false' },
  });
}
const exe = join(ROOT, 'desktop', 'dist', FILE);
const size = statSync(exe).size;
const version = JSON.parse(readFileSync(join(ROOT, 'desktop', 'package.json'), 'utf8')).version;

// 2. The bucket and its public address
if (!wrangler('r2', 'bucket', 'list').includes(BUCKET)) {
  console.log(`Creating R2 bucket ${BUCKET}...`);
  wrangler('r2', 'bucket', 'create', BUCKET);
}
let devUrl = (wrangler('r2', 'bucket', 'dev-url', 'get', BUCKET).match(/https:\/\/pub-[a-z0-9]+\.r2\.dev/) || [])[0];
if (!devUrl) {
  console.log('Switching on the public r2.dev address...');
  wrangler('r2', 'bucket', 'dev-url', 'enable', BUCKET, '--force');
  devUrl = (wrangler('r2', 'bucket', 'dev-url', 'get', BUCKET).match(/https:\/\/pub-[a-z0-9]+\.r2\.dev/) || [])[0];
}
if (!devUrl) throw new Error('Could not find the bucket\'s public r2.dev address.');

// 3. Upload
console.log(`Uploading ${FILE} (${Math.round(size / 1048576)} MB)...`);
// (A path relative to the repo: on Windows these commands go through the shell, which would split
// "Win95 Android Launcher" at its spaces.)
wrangler('r2', 'object', 'put', `${BUCKET}/${FILE}`, '--file', `desktop/dist/${FILE}`, '--remote',
  '--content-type', 'application/vnd.microsoft.portable-executable', '--content-disposition', 'attachment');

// 4. Tell the website, and redeploy it
const url = `${devUrl}/${FILE}`;
writeFileSync(join(ROOT, 'web', 'download.json'),
  JSON.stringify({ url, size, version, updated: new Date().toISOString().slice(0, 10) }, null, 2) + '\n');
console.log(`Installer: ${url}`);
execFileSync('node', [join('tools', 'release.mjs')], { cwd: ROOT, stdio: 'inherit', shell: win });
