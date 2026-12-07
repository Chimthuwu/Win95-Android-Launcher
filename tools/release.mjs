// Publishes the latest CI-built APK so a phone can install it by scanning a QR code.
//
//   node tools/release.mjs              download the APK, copy it for Electron, deploy web/ + APK to Pages
//   node tools/release.mjs --no-deploy  only download it and copy it for Electron (desktop/apk/)
//
// Needs the GitHub CLI (gh) signed in; deploying also needs wrangler signed in to Cloudflare.
import { execFileSync } from 'node:child_process';
import { cpSync, existsSync, mkdirSync, mkdtempSync, readdirSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const ROOT = join(dirname(fileURLToPath(import.meta.url)), '..');
const PROJECT = 'windows-95';
const APK_NAME = 'win95-launcher.apk';
const deploy = !process.argv.includes('--no-deploy');
const win = process.platform === 'win32';

const run = (cmd, args, opts = {}) =>
  execFileSync(cmd, args, { cwd: ROOT, encoding: 'utf8', stdio: ['ignore', 'pipe', 'inherit'], shell: win, ...opts });

// 1. Latest successful APK build on main.
// (Filtering with --status lags behind GitHub's run list, so pick from the newest runs ourselves.)
const runs = JSON.parse(run('gh', ['run', 'list', '--workflow', 'build.yml', '--branch', 'main',
  '--limit', '20', '--json', 'databaseId,headSha,number,status,conclusion']))
  .filter((r) => r.status === 'completed' && r.conclusion === 'success')
  .sort((a, b) => b.number - a.number);
if (!runs.length) throw new Error('No successful "Build APK" run on main yet.');
const { databaseId, headSha, number } = runs[0];
console.log(`Using build ${databaseId}, version 0.1.${number} (commit ${headSha.slice(0, 7)})`);

const tmp = mkdtempSync(join(tmpdir(), 'win95-apk-'));
run('gh', ['run', 'download', String(databaseId), '-n', 'win95-launcher-debug', '-D', tmp]);
const apk = readdirSync(tmp).find((f) => f.endsWith('.apk'));
if (!apk) throw new Error('The build artifact holds no APK.');

// 2. For the Electron app, which serves it on the local Wi-Fi.
mkdirSync(join(ROOT, 'desktop', 'apk'), { recursive: true });
cpSync(join(tmp, apk), join(ROOT, 'desktop', 'apk', APK_NAME));
console.log(`Copied to desktop/apk/${APK_NAME}`);

// 3. The web editor plus the APK, deployed to Cloudflare Pages.
if (deploy) {
  const dist = join(ROOT, 'dist');
  if (existsSync(dist)) rmSync(dist, { recursive: true });
  cpSync(join(ROOT, 'web'), dist, { recursive: true });
  cpSync(join(tmp, apk), join(dist, APK_NAME));
  // The app compares its own build number with this to offer updates (CI's run number = versionCode).
  writeFileSync(join(dist, 'version.json'), JSON.stringify({ versionCode: number, versionName: `0.1.${number}` }) + '\n');
  execFileSync('npx', ['wrangler', 'pages', 'deploy', 'dist', '--project-name', PROJECT, '--branch', 'main',
    '--commit-hash', headSha, '--commit-dirty=true'], { cwd: ROOT, stdio: 'inherit', shell: win });
  console.log(`Live at https://${PROJECT}.pages.dev/  (APK: https://${PROJECT}.pages.dev/${APK_NAME})`);
}
rmSync(tmp, { recursive: true });
