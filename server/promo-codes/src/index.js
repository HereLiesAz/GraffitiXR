// POST /claim {"app": caller package, "device": id, "token": Play Integrity token}
// -> {"code", "url"}: one promo code for the other app.
import { REWARD } from './apps.js';
import { base64url, decode as googleDecode } from './integrity.js';

const MAX_TOKEN_AGE_MS = 5 * 60 * 1000;

const json = (status, body) =>
  new Response(JSON.stringify(body), { status, headers: { 'content-type': 'application/json' } });

const sha256 = (s) => crypto.subtle.digest('SHA-256', new TextEncoder().encode(s));

/** True only for this app's Play build, bought or installed through Play, on a real device. */
export function eligible(verdict, app, requestHash, now) {
  const request = verdict?.requestDetails;
  return Boolean(
    request &&
    request.requestPackageName === app &&
    request.requestHash === requestHash &&
    Math.abs(now - Number(request.timestampMillis)) <= MAX_TOKEN_AGE_MS &&
    verdict.appIntegrity?.appRecognitionVerdict === 'PLAY_RECOGNIZED' &&
    verdict.appIntegrity?.packageName === app &&
    verdict.accountDetails?.appLicensingVerdict === 'LICENSED' &&
    verdict.deviceIntegrity?.deviceRecognitionVerdict?.includes('MEETS_DEVICE_INTEGRITY'),
  );
}

const held = (db, target, claimant) =>
  db.prepare('SELECT code FROM codes WHERE app = ? AND claimant = ?').bind(target, claimant).first();

/** The claimant's code, assigning one if they have none. Null when none are left. */
async function claim(db, target, claimant, now) {
  const mine = await held(db, target, claimant);
  if (mine) return mine.code;
  try {
    const row = await db.prepare(
      `UPDATE codes SET claimant = ?, claimed_at = ?
       WHERE code = (SELECT code FROM codes
                     WHERE app = ? AND claimant IS NULL AND expires > ?
                     ORDER BY expires LIMIT 1)
       RETURNING code`,
    ).bind(claimant, now, target, now).first();
    // Nothing left to take, but a concurrent request from this claimant may have taken the last one.
    return row?.code ?? (await held(db, target, claimant))?.code ?? null;
  } catch (error) {
    // A concurrent request from the same claimant won the unique index.
    const theirs = await held(db, target, claimant);
    if (theirs) return theirs.code;
    throw error;
  }
}

export async function handle(request, env, { decode = googleDecode, now = Date.now() } = {}) {
  const { pathname } = new URL(request.url);
  if (pathname !== '/claim') return json(404, { error: 'not_found' });
  if (request.method !== 'POST') return json(405, { error: 'method' });

  const body = await request.json().catch(() => null);
  const { app, device, token } = body ?? {};
  const valid = typeof app === 'string' && Object.hasOwn(REWARD, app) &&
    typeof device === 'string' && device.length > 0 && device.length <= 128 &&
    typeof token === 'string' && token.length > 0 && token.length <= 16384;
  if (!valid) return json(400, { error: 'bad_request' });

  let verdict;
  try {
    verdict = await decode(app, token, env);
  } catch (error) {
    console.error(error.message);
    return json(502, { error: 'unavailable' });
  }
  if (!eligible(verdict, app, base64url(await sha256(device)), now)) {
    return json(403, { error: 'not_eligible' });
  }

  const code = await claim(env.DB, REWARD[app], base64url(await sha256(`${app}:${device}`)), now);
  if (!code) return json(410, { error: 'none_left' });
  return json(200, { code, url: `https://play.google.com/redeem?code=${code}` });
}

export default { fetch: (request, env) => handle(request, env) };
