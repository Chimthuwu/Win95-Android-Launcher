// One-time setup: creates the app's permanent signing key and gives it to GitHub Actions.
//
//   node tools/signing-key.mjs
//
// Writes signing/win95-release.jks and signing/keystore.properties (both git-ignored) and sets the
// repository secrets SIGNING_KEYSTORE_B64 and SIGNING_PASSWORD with the GitHub CLI. Nothing secret is
// printed. Back up the signing/ folder: if the key is lost, the next APK can't update installed copies.
import { execFileSync } from 'node:child_process';
import { randomBytes } from 'node:crypto';
import { existsSync, mkdirSync, readFileSync, readdirSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const ROOT = join(dirname(fileURLToPath(import.meta.url)), '..');
const DIR = join(ROOT, 'signing');
const STORE = join(DIR, 'win95-release.jks');
const PROPS = join(DIR, 'keystore.properties');

if (existsSync(STORE)) {
  console.error('signing/win95-release.jks already exists: not replacing it (that would break updates).');
  process.exit(1);
}

function findKeytool() {
  const exe = process.platform === 'win32' ? 'keytool.exe' : 'keytool';
  const homes = [process.env.JAVA_HOME].filter(Boolean);
  for (const base of ['C:/Program Files/Java', 'C:/Program Files/Eclipse Adoptium', 'C:/Program Files/Android/Android Studio']) {
    if (existsSync(base)) for (const d of readdirSync(base)) homes.push(join(base, d));
  }
  homes.push('C:/Program Files/Android/Android Studio/jbr');
  for (const h of homes) {
    const p = join(h, 'bin', exe);
    if (existsSync(p)) return p;
  }
  return 'keytool'; // hope it's on PATH
}

const password = randomBytes(24).toString('base64url');
mkdirSync(DIR, { recursive: true });
execFileSync(findKeytool(), [
  '-genkeypair', '-keystore', STORE, '-storetype', 'PKCS12', '-alias', 'win95',
  '-keyalg', 'RSA', '-keysize', '4096', '-validity', '36500',
  '-storepass', password, '-keypass', password, '-dname', 'CN=Win95 Launcher',
], { stdio: ['ignore', 'ignore', 'inherit'] });
writeFileSync(PROPS,
  `storeFile=signing/win95-release.jks\nstorePassword=${password}\nkeyAlias=win95\nkeyPassword=${password}\n`);
console.log('Created signing/win95-release.jks');

const gh = (name, value) => execFileSync('gh', ['secret', 'set', name], {
  cwd: ROOT, input: value, stdio: ['pipe', 'inherit', 'inherit'], shell: process.platform === 'win32',
});
gh('SIGNING_PASSWORD', password);
gh('SIGNING_KEYSTORE_B64', readFileSync(STORE).toString('base64'));
console.log('Saved the key as GitHub secrets. Back up the signing/ folder somewhere safe.');
