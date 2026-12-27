// Checks the running server with two made-up phones, and that Google accepts its push key.
import { push } from './src/fcm.js';

const call = async (path, body, me) => {
  const res = await fetch(`${process.env.SERVER_URL}/${path}`, {
    method: 'POST',
    headers: { 'content-type': 'application/json', ...(me && { authorization: `Bearer ${me.link}.${me.phone}.${me.secret}` }) },
    body: JSON.stringify(body),
  });
  if (!res.ok) throw new Error(`${path}: ${res.status} ${(await res.text()).slice(0, 200)}`);
  return res.json();
};
const expect = (ok, what) => {
  if (!ok) throw new Error(`Not as expected: ${what}`);
  console.log(`ok: ${what}`);
};

// A new server address can take a few minutes to answer.
let one;
for (let tries = 1; !one; tries++) {
  try {
    one = await call('link', { name: 'Check 1', push: 'not-a-phone' });
  } catch (e) {
    if (tries === 12) throw e;
    console.log(`Not answering yet: ${e.message}`);
    await new Promise((r) => setTimeout(r, 15_000));
  }
}
const two = await call('join', { name: 'Check 2', push: 'not-a-phone', code: one.code });
expect(two.partner?.name === 'Check 1', 'the second phone joins with the code');
expect((await call('state', {}, one)).partner?.name === 'Check 2', 'the first phone sees the second');
expect((await call('ring', { volume: 50 }, one)).ring.status === 'failed', 'a ring to a made-up phone is reported as failed');
await call('unlink', {}, one);
await call('state', {}, two).then(() => expect(false, 'unlinking ends the link'), (e) => expect(/401/.test(e.message), 'unlinking ends the link'));

const answer = await push(process.env, 'not-a-phone', { type: 'check' }).catch((e) => e.message);
expect(/^Push failed: 400/.test(answer) && /registration token/.test(answer), 'Google accepts the push key and refuses only the made-up phone');
