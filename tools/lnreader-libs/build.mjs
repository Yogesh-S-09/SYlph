// Bundles entry.js into libs.js for Sylph's QuickJS plugin host, and writes NOTICE.txt beside
// it with the licence of every package that ends up in the bundle (their MIT, BSD and ISC
// licences ask for the notices to travel with the code).
import { build } from 'esbuild';
import { readFileSync, readdirSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const here = dirname(fileURLToPath(import.meta.url));
const out = join(here, '../../source/lnreader/src/main/resources/lnreader');

const result = await build({
  entryPoints: [join(here, 'entry.js')],
  bundle: true,
  format: 'iife',
  platform: 'browser',
  target: 'es2020',
  minify: true,
  legalComments: 'none',
  outfile: join(out, 'libs.js'),
  metafile: true,
});

// The packages behind the bundled files: node_modules/<name>/… or node_modules/@scope/<name>/….
const packages = new Set();
for (const input of Object.keys(result.metafile.inputs)) {
  const match = input.match(/node_modules\/((?:@[^/]+\/)?[^/]+)\//);
  if (match) packages.add(match[1]);
}

// For a package that names the ISC licence but ships no licence file (boolbase).
const isc = (holder) => `Copyright (c) ${holder}

Permission to use, copy, modify, and/or distribute this software for any purpose with or
without fee is hereby granted, provided that the above copyright notice and this permission
notice appear in all copies.

THE SOFTWARE IS PROVIDED "AS IS" AND THE AUTHOR DISCLAIMS ALL WARRANTIES WITH REGARD TO THIS
SOFTWARE INCLUDING ALL IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS. IN NO EVENT SHALL THE
AUTHOR BE LIABLE FOR ANY SPECIAL, DIRECT, INDIRECT, OR CONSEQUENTIAL DAMAGES OR ANY DAMAGES
WHATSOEVER RESULTING FROM LOSS OF USE, DATA OR PROFITS, WHETHER IN AN ACTION OF CONTRACT,
NEGLIGENCE OR OTHER TORTIOUS ACTION, ARISING OUT OF OR IN CONNECTION WITH THE USE OR PERFORMANCE
OF THIS SOFTWARE.`;

const sections = [...packages].sort().map((name) => {
  const dir = join(here, 'node_modules', name);
  const pkg = JSON.parse(readFileSync(join(dir, 'package.json'), 'utf8'));
  const file = readdirSync(dir).find((f) => /^(licen[cs]e|copying)(\.(md|txt))?$/i.test(f));
  let text;
  if (file) {
    text = readFileSync(join(dir, file), 'utf8').trim();
  } else if (pkg.license === 'ISC') {
    const author = typeof pkg.author === 'object' ? pkg.author.name : String(pkg.author ?? name).replace(/\s*<.*$/, '');
    text = isc(author);
  } else {
    throw new Error(`${name} has no licence file`);
  }
  return `${pkg.name} ${pkg.version} (${pkg.license})\n${'-'.repeat(72)}\n${text}\n`;
});

writeFileSync(
  join(out, 'NOTICE.txt'),
  'The libraries bundled in libs.js, which Sylph gives LNReader plugins, and their licences.\n\n' +
    sections.join('\n'),
);
console.log(`libs.js and NOTICE.txt written: ${packages.size} packages`);
