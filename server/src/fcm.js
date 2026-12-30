// Sends a push message through Firebase Cloud Messaging.

const SCOPE = 'https://www.googleapis.com/auth/firebase.messaging';
let cached = { token: '', until: 0 };

const b64url = (bytes) =>
  btoa(String.fromCharCode(...new Uint8Array(bytes))).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
const part = (o) => b64url(new TextEncoder().encode(JSON.stringify(o)));

/** Google sometimes doesn't answer or is briefly out of order, so each request gets a second try. */
async function ask(url, options) {
  for (let last = false; ; last = true) {
    try {
      const res = await fetch(url, { ...options, signal: AbortSignal.timeout(3000) });
      if (res.status < 500 || last) return res;
    } catch (e) {
      if (last) throw e;
    }
  }
}

async function accessToken(account) {
  const now = Math.floor(Date.now() / 1000);
  if (cached.until > now + 60) return cached.token;
  const unsigned = `${part({ alg: 'RS256', typ: 'JWT' })}.${part({
    iss: account.client_email,
    scope: SCOPE,
    aud: 'https://oauth2.googleapis.com/token',
    iat: now,
    exp: now + 3600,
  })}`;
  const der = Uint8Array.from(atob(account.private_key.replace(/-----[^-]+-----|\s/g, '')), (c) => c.charCodeAt(0));
  const alg = { name: 'RSASSA-PKCS1-v1_5', hash: 'SHA-256' };
  const key = await crypto.subtle.importKey('pkcs8', der, alg, false, ['sign']);
  const signature = await crypto.subtle.sign(alg.name, key, new TextEncoder().encode(unsigned));
  const res = await ask('https://oauth2.googleapis.com/token', {
    method: 'POST',
    headers: { 'content-type': 'application/x-www-form-urlencoded' },
    body: new URLSearchParams({
      grant_type: 'urn:ietf:params:oauth:grant-type:jwt-bearer',
      assertion: `${unsigned}.${b64url(signature)}`,
    }),
  });
  if (!res.ok) throw new Error(`Google sign-in failed: ${res.status}`);
  const body = await res.json();
  cached = { token: body.access_token, until: now + body.expires_in };
  return cached.token;
}

/**
 * Returns 'sent', or 'gone' when the app was removed from that phone.
 * Undelivered after [seconds], it is dropped, so a ring can't go off hours later.
 */
export async function push(env, to, data, seconds = 60) {
  const account = JSON.parse(env.FCM_SERVICE_ACCOUNT);
  const res = await ask(`https://fcm.googleapis.com/v1/projects/${account.project_id}/messages:send`, {
    method: 'POST',
    headers: { authorization: `Bearer ${await accessToken(account)}`, 'content-type': 'application/json' },
    body: JSON.stringify({ message: { token: to, data, android: { priority: 'HIGH', ttl: `${seconds}s` } } }),
  });
  if (res.ok) return 'sent';
  if (res.status === 404) return 'gone';
  throw new Error(`Push failed: ${res.status} ${(await res.text()).slice(0, 300)}`);
}
