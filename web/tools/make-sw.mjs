// Fills in sw.js's file list and version for a built site:
//   node web/tools/make-sw.mjs <site folder>
// Lists the folder's own files (not its subfolders, which hold the spike pages),
// and derives the version from their contents, so any change makes a new cache.
import { createHash } from 'node:crypto';
import { readdirSync, readFileSync, statSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';

const dir = process.argv[2];
if (!dir) { console.error('usage: make-sw.mjs <site folder>'); process.exit(2); }
const files = readdirSync(dir)
  .filter((f) => statSync(join(dir, f)).isFile() && f !== 'sw.js' && !f.endsWith('.map') && !f.startsWith('.'))
  .sort();
const hash = createHash('sha256');
for (const f of files) hash.update(f).update(readFileSync(join(dir, f)));
const version = hash.digest('hex').slice(0, 12);
const sw = join(dir, 'sw.js');
let text = readFileSync(sw, 'utf8');
const before = text;
text = text.replace(/^const VERSION = .*$/m, `const VERSION = '${version}';`)
  .replace(/^const FILES = .*$/m, `const FILES = ${JSON.stringify(files)};`);
if (text === before) { console.error('sw.js has no VERSION/FILES lines to fill in'); process.exit(1); }
writeFileSync(sw, text);
const bytes = files.reduce((n, f) => n + statSync(join(dir, f)).size, 0);
console.log(`sw.js: version ${version}, ${files.length} files, ${(bytes / 1e6).toFixed(1)} MB`);
