// Builds the Windows installer for the desktop app and publishes it for the website's
// "Download for Windows" button.
//
//   node tools/release-desktop.mjs             build, publish, update web/ for the next release
//   node tools/release-desktop.mjs --no-build  publish the installer already in desktop/dist
//
// The installer goes to a GitHub release of this repo, tagged desktop-vX.Y.Z from the version in
// desktop/package.json: bump it there before publishing a new one. An existing release with the same
// tag gets its file replaced. The site links straight to that release's file.
import { execFileSync } from 'node:child_process';
import { readFileSync, statSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const ROOT = join(dirname(fileURLToPath(import.meta.url)), '..');
const REPO = 'Chimthuwu/Win95-Android-Launcher';
const FILE = 'Win95-Launcher-Bridge-Setup.exe';
const win = process.platform === 'win32';

// Arguments go straight to the program (no shell), so paths with spaces are safe.
const gh = (...args) => execFileSync('gh', args, { cwd: ROOT, encoding: 'utf8', stdio: ['ignore', 'pipe', 'inherit'] });

// 1. Build
if (!process.argv.includes('--no-build')) {
  console.log('Building the installer...');
  execFileSync(win ? 'npm.cmd' : 'npm', ['run', 'dist'], {
    cwd: join(ROOT, 'desktop'), stdio: 'inherit', shell: win,
    env: { ...process.env, CSC_IDENTITY_AUTO_DISCOVERY: 'false' },
  });
}
const exe = join(ROOT, 'desktop', 'dist', FILE);
const size = statSync(exe).size;
const version = JSON.parse(readFileSync(join(ROOT, 'desktop', 'package.json'), 'utf8')).version;
const tag = `desktop-v${version}`;
const base = `https://github.com/${REPO}/releases/download/${tag}/`;
const url = base + FILE;

// What installed apps read to update themselves (desktop/update.js): electron-builder's own list,
// pointing at the file on GitHub.
const manifest = readFileSync(join(ROOT, 'desktop', 'dist', 'latest.yml'), 'utf8');
if (!manifest.includes(`version: ${version}\n`)) throw new Error('desktop/dist is not version ' + version + ': build again');

// 2. Publish to GitHub Releases
const NOTES = "The PC app for Win95 Launcher: edit your phone's desktop and theme, send files between your PC and phone, " +
  'control this PC from your phone, and keep a folder in sync both ways: **My Briefcase** (`Documents/My Briefcase` on ' +
  'the PC and on the phone — the PC side gets a **My Suitcase** shortcut on your desktop) copies changes automatically, ' +
  'even with the app closed to the tray or started at sign-in. ' +
  'Connect by scanning the QR code, and the app updates itself from then on.\n\n' +
  'Windows may say "Windows protected your PC" the first time, because the installer is not code-signed: click **More info → Run anyway**.';
const assets = [exe, exe + '.blockmap']; // the blockmap lets an update download only what changed
function publish(repo, tag) {
  let exists = true;
  try { gh('release', 'view', tag, '--repo', repo); } catch { exists = false; }
  console.log(`${repo}: ${exists ? 'replacing the installer in' : 'creating'} release ${tag} (${Math.round(size / 1048576)} MB)...`);
  if (exists) gh('release', 'upload', tag, ...assets, '--repo', repo, '--clobber');
  else gh('release', 'create', tag, ...assets, '--repo', repo, '--title', `Win95 Launcher Bridge ${version}`, '--notes', NOTES);
}
publish(REPO, tag);

// 3. Tell the website. It goes live with the next release, which takes web/ from the released commit.
writeFileSync(join(ROOT, 'web', 'latest.yml'), manifest.replaceAll(`url: ${FILE}`, `url: ${url}`).replace(`path: ${FILE}`, `path: ${url}`));
writeFileSync(join(ROOT, 'web', 'download.json'),
  JSON.stringify({ url, size, version, updated: new Date().toISOString().slice(0, 10) }, null, 2) + '\n');
console.log(`Installer: ${url}`);
console.log('Not on the website yet: commit and push web/latest.yml and web/download.json, wait for the "Build APK" run,\n' +
  'then: node tools/release.mjs --publish 0.1.<its number>');
