// Run with: node --test   (Node 22.5+ with node:sqlite)
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { DatabaseSync } from 'node:sqlite';
import { handle } from '../src/index.js';
import { toSql } from '../load-codes.mjs';

const GXR = 'com.hereliesaz.graffitixr';
const STENCIL = 'com.hereliesaz.stencil_artist';
const NOW = Date.parse('2027-01-02T00:00:00Z');

/** The real schema and SQL behind the two D1 calls the server makes. */
function database(...loads) {
  const db = new DatabaseSync(':memory:');
  db.exec(readFileSync(new URL('../schema.sql', import.meta.url), 'utf8'));
  for (const [app, end, codes] of loads) db.exec(toSql(app, end, codes.join('\n')));
  return {
    prepare: (sql) => ({
      bind: (...args) => ({ first: async () => db.prepare(sql).get(...args) ?? null }),
    }),
  };
}

const verdict = (app, device, change = () => {}) => {
  const v = {
    requestDetails: {
      requestPackageName: app,
      requestHash: createHash('sha256').update(device).digest('base64url'),
      timestampMillis: String(NOW),
    },
    appIntegrity: { appRecognitionVerdict: 'PLAY_RECOGNIZED', packageName: app },
    accountDetails: { appLicensingVerdict: 'LICENSED' },
    deviceIntegrity: { deviceRecognitionVerdict: ['MEETS_DEVICE_INTEGRITY'] },
  };
  change(v);
  return v;
};

async function claim(DB, { app = GXR, device = 'phone-1', change, decode } = {}) {
  const request = new Request('https://x.test/claim', {
    method: 'POST', body: JSON.stringify({ app, device, token: 't' }),
  });
  const res = await handle(request, { DB }, {
    now: NOW, decode: decode ?? (async () => verdict(app, device, change)),
  });
  return { status: res.status, ...(await res.json()) };
}

test('a buyer gets a code for the other app, and the same one again', async () => {
  const DB = database([STENCIL, '2027-03-01', ['STENCILCODE01', 'STENCILCODE02']]);
  const first = await claim(DB);
  assert.equal(first.status, 200);
  assert.equal(first.url, `https://play.google.com/redeem?code=${first.code}`);
  assert.equal((await claim(DB)).code, first.code);
  assert.notEqual((await claim(DB, { device: 'phone-2' })).code, first.code);
  assert.equal((await claim(DB, { device: 'phone-3' })).status, 410);
});

test('codes go only to the app they were loaded for, and not after they expire', async () => {
  const DB = database(
    [GXR, '2027-03-01', ['GRAFFITICODE1']],
    [STENCIL, '2027-01-01', ['STENCILCODE01']],
  );
  assert.equal((await claim(DB, { app: GXR })).status, 410);
  assert.equal((await claim(DB, { app: STENCIL })).code, 'GRAFFITICODE1');
});

test('anything but a licensed Play build on a real device is refused', async () => {
  const DB = database([STENCIL, '2027-03-01', ['STENCILCODE01']]);
  const changes = [
    (v) => { v.accountDetails.appLicensingVerdict = 'UNLICENSED'; },
    (v) => { v.appIntegrity.appRecognitionVerdict = 'UNRECOGNIZED_VERSION'; },
    (v) => { v.deviceIntegrity.deviceRecognitionVerdict = []; },
    (v) => { v.requestDetails.requestHash = 'another-device'; },
    (v) => { v.requestDetails.requestPackageName = STENCIL; },
    (v) => { v.requestDetails.timestampMillis = String(NOW - 600_000); },
  ];
  for (const change of changes) assert.equal((await claim(DB, { change })).status, 403);
  assert.equal((await claim(DB, { decode: async () => null })).status, 403);
  assert.equal((await claim(DB, { decode: async () => { throw new Error('down'); } })).status, 502);
  assert.equal((await claim(DB, { app: 'constructor' })).status, 400);
  assert.equal((await claim(DB)).status, 200, 'no refusal used up the code');
});

test('the loader skips headers and rejects unknown packages', () => {
  const sql = toSql(GXR, '2027-03-01', 'Promotion code\n"ABCDEFGHIJ1234"\n\n');
  assert.equal(sql.trim().split('\n').length, 1);
  assert.throws(() => toSql('x', '2027-03-01', 'ABCDEFGHIJ1234'));
});

test('a claim that loses the last code to its own twin still gets it', async () => {
  const DB = database([STENCIL, '2027-03-01', ['STENCILCODE01']]);
  await claim(DB);
  // The second request looked before the first had written.
  let looked = false;
  const stale = {
    prepare: (sql) => {
      if (!looked && sql.startsWith('SELECT code FROM codes WHERE app')) {
        looked = true;
        return { bind: () => ({ first: async () => null }) };
      }
      return DB.prepare(sql);
    },
  };
  assert.equal((await claim(stale)).code, 'STENCILCODE01');
});
