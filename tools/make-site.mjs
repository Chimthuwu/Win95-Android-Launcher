// Assembles the website: web/ + the APK + version.json + files.json, into a folder ready to deploy.
//
//   node tools/make-site.mjs <apk> <versionCode> <outDir>
//
// Used by the Release workflow, which then deploys it, and as a test by every build. files.json lists the editor's files
// for the 0.1.x desktop apps, which updated their editor from here; 0.2.0 on doesn't.
import { createHash } from 'node:crypto';
import { cpSync, existsSync, readFileSync, readdirSync, rmSync, statSync, writeFileSync } from 'node:fs';
import { join, relative, resolve, sep } from 'node:path';
import { dirname } from 'node:path';
import { fileURLToPath } from 'node:url';

const ROOT = join(dirname(fileURLToPath(import.meta.url)), '..');
const [apk, codeArg, outArg] = process.argv.slice(2);
if (!apk || !codeArg || !outArg) {
  console.error('usage: node tools/make-site.mjs <apk> <versionCode> <outDir>');
  process.exit(2);
}
const versionCode = Number(codeArg);
const out = resolve(outArg);
const web = join(ROOT, 'web');

if (existsSync(out)) rmSync(out, { recursive: true });
cpSync(web, out, { recursive: true });
cpSync(apk, join(out, 'win95-launcher.apk'));
// The app compares its own build number with this to offer updates (CI's run number = versionCode).
// Phones from the first build after 134 on refuse an update without sha256 and size, and check the
// download against them; older ones only read versionCode. Never publish this file without them.
const bytes = readFileSync(apk);
if (!Number.isInteger(versionCode) || versionCode <= 0 || !bytes.length) throw new Error('A version number and a real APK are needed.');
writeFileSync(join(out, 'version.json'), JSON.stringify({
  versionCode,
  versionName: `0.1.${versionCode}`,
  sha256: createHash('sha256').update(bytes).digest('hex'),
  size: bytes.length,
}) + '\n');

// Every editor file (not the APK or the link-preview picture), for the desktop app.
const files = [];
(function walk(dir) {
  for (const name of readdirSync(dir)) {
    const p = join(dir, name);
    if (statSync(p).isDirectory()) walk(p);
    else files.push(relative(web, p).split(sep).join('/'));
  }
})(web);
writeFileSync(join(out, 'files.json'),
  JSON.stringify({ versionCode, files: files.filter((f) => f !== 'og.png').sort() }, null, 2) + '\n');
console.log(`Site assembled in ${out} (version 0.1.${versionCode}, ${files.length} editor files)`);
