// Decodes a Play Integrity token with Google, authenticated as a service account.

const SCOPE = 'https://www.googleapis.com/auth/playintegrity';
const TOKEN_URL = 'https://oauth2.googleapis.com/token';

export function base64url(bytes) {
  return btoa(String.fromCharCode(...new Uint8Array(bytes)))
    .replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}

const utf8 = (s) => new TextEncoder().encode(s);

async function accessToken(account) {
  const pem = account.private_key.replace(/-----[^-]+-----|\s/g, '');
  const key = await crypto.subtle.importKey(
    'pkcs8', Uint8Array.from(atob(pem), (c) => c.charCodeAt(0)),
    { name: 'RSASSA-PKCS1-v1_5', hash: 'SHA-256' }, false, ['sign'],
  );
  const now = Math.floor(Date.now() / 1000);
  const unsigned = [
    { alg: 'RS256', typ: 'JWT' },
    { iss: account.client_email, scope: SCOPE, aud: TOKEN_URL, iat: now, exp: now + 600 },
  ].map((part) => base64url(utf8(JSON.stringify(part)))).join('.');
  const signature = await crypto.subtle.sign('RSASSA-PKCS1-v1_5', key, utf8(unsigned));
  const res = await fetch(TOKEN_URL, {
    method: 'POST',
    body: new URLSearchParams({
      grant_type: 'urn:ietf:params:oauth:grant-type:jwt-bearer',
      assertion: `${unsigned}.${base64url(signature)}`,
    }),
  });
  if (!res.ok) throw new Error(`token exchange ${res.status}`);
  return (await res.json()).access_token;
}

/** The verdict payload, or null if Google rejects the token. Throws if Google cannot be asked. */
export async function decode(packageName, token, env) {
  const auth = await accessToken(JSON.parse(env.SERVICE_ACCOUNT));
  const res = await fetch(
    `https://playintegrity.googleapis.com/v1/${packageName}:decodeIntegrityToken`,
    {
      method: 'POST',
      headers: { authorization: `Bearer ${auth}`, 'content-type': 'application/json' },
      body: JSON.stringify({ integrity_token: token }),
    },
  );
  if (res.status === 400) return null;
  if (!res.ok) throw new Error(`decode ${res.status}`);
  return (await res.json()).tokenPayloadExternal ?? null;
}
