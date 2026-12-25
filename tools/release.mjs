// Fetches the latest CI-built APK, and starts a release.
//
//   node tools/release.mjs                    copy the newest APK from main to desktop/apk/ (publishes nothing)
//   node tools/release.mjs --publish 0.1.135  put that build on the website, and so on every phone
//
// Publishing is done by .github/workflows/release.yml, which checks the build first; this only starts
// it. Needs the GitHub CLI (gh) signed in.
import { execFileSync } from 'node:child_process';
import { cpSync, mkdirSync, mkdtempSync, readdirSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const ROOT = join(dirname(fileURLToPath(import.meta.url)), '..');
const APK_NAME = 'win95-launcher.apk';
// Arguments go straight to the program (no shell).
const gh = (...args) => execFileSync('gh', args, { cwd: ROOT, encoding: 'utf8', stdio: ['ignore', 'pipe', 'inherit'] });

const args = process.argv.slice(2);
if (args.length) {
  if (args.length !== 2 || args[0] !== '--publish' || !/^0\.1\.[1-9]\d*$/.test(args[1])) {
    console.error('usage: node tools/release.mjs [--publish 0.1.<build number>]');
    process.exit(2);
  }
  gh('workflow', 'run', 'release.yml', '--ref', 'main', '-f', `version=${args[1]}`, '-f', 'confirm=publish');
  console.log(`Started the release of ${args[1]}. Follow it with: gh run list --workflow release.yml`);
  process.exit(0);
}

// Latest successful APK build on main.
// (Filtering with --status lags behind GitHub's run list, so pick from the newest runs ourselves.)
const runs = JSON.parse(gh('run', 'list', '--workflow', 'build.yml', '--branch', 'main',
  '--limit', '20', '--json', 'databaseId,headSha,number,status,conclusion'))
  .filter((r) => r.status === 'completed' && r.conclusion === 'success')
  .sort((a, b) => b.number - a.number);
if (!runs.length) throw new Error('No successful "Build APK" run on main yet.');
const { databaseId, headSha, number } = runs[0];
console.log(`Using build ${databaseId}, version 0.1.${number} (commit ${headSha.slice(0, 7)})`);

const tmp = mkdtempSync(join(tmpdir(), 'win95-apk-'));
try {
  gh('run', 'download', String(databaseId), '-n', 'win95-launcher', '-D', tmp);
  const apks = readdirSync(tmp).filter((f) => f.endsWith('.apk'));
  if (apks.length !== 1) throw new Error(`Expected exactly one APK in the artifact, found ${apks.length}.`);
  // For the Electron app, which serves it on the local Wi-Fi.
  mkdirSync(join(ROOT, 'desktop', 'apk'), { recursive: true });
  cpSync(join(tmp, apks[0]), join(ROOT, 'desktop', 'apk', APK_NAME));
  console.log(`Copied to desktop/apk/${APK_NAME}. Nothing was published.`);
} finally {
  rmSync(tmp, { recursive: true });
}
