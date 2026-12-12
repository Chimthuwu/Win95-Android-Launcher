// Builds the Windows installer for the desktop app and publishes it for the website's
// "Download for Windows" button.
//
//   node tools/release-desktop.mjs             build, publish, redeploy the website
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

// 2. Publish to GitHub Releases
const NOTES = "The PC app for Win95 Launcher: edit your phone's desktop and theme, send files between your PC and phone, " +
  'and control this PC from your phone (on the same Wi-Fi).\n\nWindows may say "Windows protected your PC" the first time, because ' +
  'the installer is not code-signed: click **More info → Run anyway**.';
function publish(repo, tag) {
  let exists = true;
  try { gh('release', 'view', tag, '--repo', repo); } catch { exists = false; }
  console.log(`${repo}: ${exists ? 'replacing the installer in' : 'creating'} release ${tag} (${Math.round(size / 1048576)} MB)...`);
  if (exists) gh('release', 'upload', tag, exe, '--repo', repo, '--clobber');
  else gh('release', 'create', tag, exe, '--repo', repo, '--title', `Win95 Launcher Bridge ${version}`, '--notes', NOTES);
}
publish(REPO, tag);

// 3. Tell the website, and redeploy it
const url = `https://github.com/${REPO}/releases/download/${tag}/${FILE}`;
writeFileSync(join(ROOT, 'web', 'download.json'),
  JSON.stringify({ url, size, version, updated: new Date().toISOString().slice(0, 10) }, null, 2) + '\n');
console.log(`Installer: ${url}`);
execFileSync(process.execPath, [join(ROOT, 'tools', 'release.mjs')], { cwd: ROOT, stdio: 'inherit' });
