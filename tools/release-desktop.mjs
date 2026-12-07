// Builds the Windows installer for the desktop app and publishes it for the website's
// "Download for Windows" button.
//
//   node tools/release-desktop.mjs             build, publish, redeploy the website
//   node tools/release-desktop.mjs --no-build  publish the installer already in desktop/dist
//
// The installer goes to a GitHub release in the public downloads-only repo below (the source repo is
// private, so its releases can't be downloaded by others). The release tag is the desktop app's
// version from desktop/package.json: bump it there before publishing a new one. An existing release
// with the same tag gets its file replaced. The site links to ".../releases/latest/download/<file>",
// which always means the newest release.
import { execFileSync } from 'node:child_process';
import { readFileSync, statSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const ROOT = join(dirname(fileURLToPath(import.meta.url)), '..');
const REPO = 'Chimthuwu/Win95-Launcher-Releases';
// A copy also goes into the (private) source repo's releases, tagged desktop-vX.Y.Z.
const SOURCE_REPO = 'Chimthuwu/Win95-Android-Launcher';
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
const tag = `v${version}`;

// 2. Publish to GitHub Releases
const NOTES = "The PC app for Win95 Launcher: edit your phone's desktop and theme, open apps on the phone, and send files " +
  'between your PC and phone over Wi-Fi.\n\nWindows may say "Windows protected your PC" the first time, because ' +
  'the installer is not code-signed: click **More info → Run anyway**.';
function publish(repo, tag) {
  let exists = true;
  try { gh('release', 'view', tag, '--repo', repo); } catch { exists = false; }
  console.log(`${repo}: ${exists ? 'replacing the installer in' : 'creating'} release ${tag} (${Math.round(size / 1048576)} MB)...`);
  if (exists) gh('release', 'upload', tag, exe, '--repo', repo, '--clobber');
  else gh('release', 'create', tag, exe, '--repo', repo, '--title', `Win95 Launcher Bridge ${version}`, '--notes', NOTES);
}
publish(REPO, tag);
publish(SOURCE_REPO, `desktop-${tag}`);

// 3. Tell the website, and redeploy it
const url = `https://github.com/${REPO}/releases/latest/download/${FILE}`;
writeFileSync(join(ROOT, 'web', 'download.json'),
  JSON.stringify({ url, size, version, updated: new Date().toISOString().slice(0, 10) }, null, 2) + '\n');
console.log(`Installer: ${url}`);
execFileSync(process.execPath, [join(ROOT, 'tools', 'release.mjs')], { cwd: ROOT, stdio: 'inherit' });
