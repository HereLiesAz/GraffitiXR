// Turns a Play Console code download into SQL.
//   node load-codes.mjs <package the codes unlock> <end date YYYY-MM-DD> <codes.csv> > codes.sql
import { readFileSync } from 'node:fs';
import { pathToFileURL } from 'node:url';
import { REWARD } from './src/apps.js';

export function toSql(app, endDate, csv) {
  if (!Object.hasOwn(REWARD, app)) throw new Error(`unknown package: ${app}`);
  // Start of the end date (UTC): stop handing codes out before Play stops taking them.
  const expires = Date.parse(`${endDate}T00:00:00Z`);
  if (Number.isNaN(expires)) throw new Error(`bad date: ${endDate}`);
  const codes = csv.split(/\r?\n/)
    .map((line) => line.split(',')[0].replace(/"/g, '').trim())
    .filter((code) => /^[A-Z0-9]{10,40}$/i.test(code));
  if (!codes.length) throw new Error('no codes found');
  return codes
    .map((code) => `INSERT OR IGNORE INTO codes (code, app, expires) VALUES ('${code}', '${app}', ${expires});`)
    .join('\n') + '\n';
}

if (import.meta.url === pathToFileURL(process.argv[1] ?? '').href) {
  const [app, endDate, file] = process.argv.slice(2);
  process.stdout.write(toSql(app, endDate, readFileSync(file, 'utf8')));
}
