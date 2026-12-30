import assert from 'node:assert/strict';
import { after, before, test } from 'node:test';
import { setTimeout as sleep } from 'node:timers/promises';
import { startServer } from './fake.js';

let mf;
let pushes = [];
let pushStatus = 200;

before(() => {
  mf = startServer((message) => {
    pushes.push(message);
    return Array.isArray(pushStatus) ? pushStatus.shift() : pushStatus;
  });
});
after(() => mf.dispose());

async function call(path, body = {}, me) {
  const res = await mf.dispatchFetch(`http://server/${path}`, {
    method: 'POST',
    headers: me ? { authorization: `Bearer ${me.link}.${me.phone}.${me.secret}` } : {},
    body: JSON.stringify(body),
  });
  return { status: res.status, ...(await res.json()) };
}

async function pair() {
  const a = await call('link', { name: 'A', push: 'push-a' });
  const b = await call('join', { name: 'B', push: 'push-b', code: a.code });
  pushes = [];
  pushStatus = 200;
  return { a, b };
}

test('two phones link with a code that works once', async () => {
  const { a, b } = await pair();
  assert.equal(b.partner.name, 'A');
  assert.equal((await call('state', {}, a)).partner.name, 'B');
  assert.equal((await call('join', { name: 'C', push: 'c', code: a.code })).status, 404);
});

test('a code can be typed in lower case with a dash', async () => {
  const a = await call('link', { name: 'A', push: 'a' });
  const typed = `${a.code.slice(0, 4)}-${a.code.slice(4)}`.toLowerCase();
  assert.equal((await call('join', { name: 'B', push: 'b', code: typed })).status, 200);
});

test('a ring reaches only the other phone, at the chosen volume', async () => {
  const { a, b } = await pair();
  const r = await call('ring', { volume: 40 }, a);
  assert.equal(r.ring.status, 'sent');
  assert.equal(pushes.length, 1);
  assert.equal(pushes[0].token, 'push-b');
  assert.deepEqual(pushes[0].data, { type: 'ring', ring: r.ring.id, volume: '40', name: 'A' });
  assert.deepEqual(pushes[0].android, { priority: 'HIGH', ttl: '120s' });

  await call('report', { ring: r.ring.id, status: 'ringing' }, b);
  assert.equal((await call('state', {}, a)).ring.status, 'ringing');
  await call('report', { ring: r.ring.id, status: 'stopped' }, b);
  assert.equal((await call('state', {}, a)).ring.status, 'stopped');
});

test('calls a phone that does not answer again, until it rings', { timeout: 20_000 }, async () => {
  const { a, b } = await pair();
  const r = await call('ring', { volume: 40 }, a);
  await sleep(5_000);
  assert.equal(pushes.length, 2);
  assert.deepEqual(pushes[1].data, pushes[0].data);
  await call('report', { ring: r.ring.id, status: 'ringing' }, b);
  const { ring } = await call('state', {}, a);
  assert.equal(ring.status, 'ringing');
  assert.ok(ring.took >= 4 && ring.took <= 7, `took ${ring.took}`);
  await sleep(5_000);
  assert.equal(pushes.length, 2);
});

test('does not call again after a stop', { timeout: 20_000 }, async () => {
  const { a } = await pair();
  await call('ring', { volume: 40 }, a);
  await call('stop', {}, a);
  await sleep(5_000);
  assert.deepEqual(pushes.map((p) => p.data.type), ['ring', 'stop']);
});

test('a hiccup at Google does not lose the ring', async () => {
  const { a } = await pair();
  pushStatus = [503, 200];
  assert.equal((await call('ring', { volume: 40 }, a)).ring.status, 'sent');
  assert.equal(pushes.length, 2);
});

test('the sender can stop the ring, and a late report does not undo it', async () => {
  const { a, b } = await pair();
  const r = await call('ring', { volume: 100 }, a);
  assert.equal((await call('stop', {}, a)).ring.status, 'stopped');
  assert.deepEqual(pushes[1].data, { type: 'stop', ring: r.ring.id });
  await call('report', { ring: r.ring.id, status: 'ringing' }, b);
  assert.equal((await call('state', {}, a)).ring.status, 'stopped');
});

test('strangers and wrong secrets are refused', async () => {
  const { a } = await pair();
  assert.equal((await call('ring', { volume: 100 })).status, 401);
  assert.equal((await call('ring', { volume: 100 }, { ...a, secret: '0'.repeat(64) })).status, 401);
  assert.equal(pushes.length, 0);
});

test('a new phone replaces the old one', async () => {
  const { a, b } = await pair();
  const { code } = await call('code', {}, a);
  const c = await call('join', { name: 'C', push: 'push-c', code }, null);
  assert.equal((await call('ring', { volume: 50 }, b)).status, 401);
  await call('ring', { volume: 50 }, a);
  assert.equal(pushes[0].token, 'push-c');
  assert.equal((await call('state', {}, c)).partner.name, 'A');
});

test('says so when the app is gone from the other phone or the push fails', async () => {
  const { a } = await pair();
  pushStatus = 404;
  assert.equal((await call('ring', { volume: 50 }, a)).ring.status, 'gone');
  pushStatus = 500;
  assert.equal((await call('ring', { volume: 50 }, a)).ring.status, 'failed');
});

test('bad volumes and too many rings are refused', async () => {
  const { a } = await pair();
  for (const volume of [0, 101, 'loud', undefined]) assert.equal((await call('ring', { volume }, a)).status, 400);
  for (let i = 0; i < 30; i++) assert.equal((await call('ring', { volume: 50 }, a)).status, 200);
  assert.equal((await call('ring', { volume: 50 }, a)).status, 429);
});

test('unlinking works from either phone', async () => {
  const { a, b } = await pair();
  await call('unlink', {}, b);
  assert.deepEqual(pushes[0].data, { type: 'unlinked' });
  assert.equal((await call('state', {}, a)).status, 401);
});
