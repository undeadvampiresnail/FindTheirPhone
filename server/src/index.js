// Passes a ring from one phone to the other. There are no accounts: linking
// gives each phone a random secret, and only that link's two phones can use it.
import { DurableObject } from 'cloudflare:workers';
import { push } from './fcm.js';

const CODE_MS = 10 * 60_000;
const RING_MS = 2 * 60_000;
// A sleeping phone can miss a push, so the ring is sent again until it answers. Seconds after the ring.
const AGAIN = [4, 9, 16, 25, 40, 60, 80, 100];
const RINGS_PER_HOUR = 30;
const LETTERS = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789'; // No I, O, 0 or 1.

class Problem extends Error {
  constructor(status, message) {
    super(message);
    this.status = status;
  }
}

const random = (n) => [...crypto.getRandomValues(new Uint8Array(n))];
const hex = (bytes) => bytes.map((b) => b.toString(16).padStart(2, '0')).join('');
const newCode = () => random(8).map((b) => LETTERS[b % 32]).join('');
const hash = async (s) => hex([...new Uint8Array(await crypto.subtle.digest('SHA-256', new TextEncoder().encode(s)))]);
const about = (p) => ({ id: p.id, name: p.name, seen: p.seen });
const text = (v, max, what) => {
  if (typeof v !== 'string' || !v.trim() || v.length > max) throw new Problem(400, `Missing or too long: ${what}`);
  return v.trim();
};

export default {
  async fetch(request, env) {
    try {
      const path = new URL(request.url).pathname.slice(1);
      if (request.method !== 'POST') throw new Problem(404, 'Not found');
      if (Number(request.headers.get('content-length') ?? 0) > 10_000) throw new Problem(413, 'Too big');
      const body = await request.json().catch(() => { throw new Problem(400, 'Not JSON'); });
      return Response.json(await route(path, body, request, env));
    } catch (e) {
      if (!(e instanceof Problem)) console.error(e.message);
      return Response.json({ error: e instanceof Problem ? e.message : 'The server had a problem. Try again.' }, { status: e.status ?? 500 });
    }
  },
};

async function route(path, body, request, env) {
  const at = (name) => env.LINKS.get(env.LINKS.idFromName(name));
  const ask = async (answer) => {
    const r = await answer;
    if (r.error) throw new Problem(r.status, r.error);
    return r;
  };
  const offerCode = async (link, phone) => {
    const code = newCode();
    await at(`code:${code}`).keepCode({ link, phone });
    return { code, minutes: CODE_MS / 60_000 };
  };

  if (path === 'link') {
    const link = hex(random(16));
    const me = await ask(at(`link:${link}`).start(text(body.name, 40, 'name'), text(body.push, 1000, 'push')));
    return { link, ...me, ...(await offerCode(link, me.phone)) };
  }
  if (path === 'join') {
    const name = text(body.name, 40, 'name');
    const token = text(body.push, 1000, 'push');
    const code = text(body.code, 20, 'code').toUpperCase().replace(/[^A-Z0-9]/g, '');
    const found = await at(`code:${code}`).useCode();
    if (!found) throw new Problem(404, 'That code is wrong or has expired. Ask for a new one.');
    return { link: found.link, ...(await ask(at(`link:${found.link}`).join(found.phone, name, token))) };
  }

  const [, link, phone, secret] = /^Bearer ([0-9a-f]{32})\.([0-9a-f]{16})\.([0-9a-f]{64})$/.exec(request.headers.get('authorization') ?? '') ?? [];
  if (!link) throw new Problem(401, 'This phone is not linked.');
  const stub = at(`link:${link}`);
  if (path === 'code') {
    await ask(stub.act(phone, secret, 'state', {}));
    return offerCode(link, phone);
  }
  if (!['state', 'ring', 'stop', 'report', 'unlink'].includes(path)) throw new Problem(404, 'Not found');
  return ask(stub.act(phone, secret, path, body));
}

/** One per link, holding its two phones. Also used, by another name, to hold one code. */
export class Link extends DurableObject {
  async keepCode(value) {
    await this.ctx.storage.put('code', { ...value, until: Date.now() + CODE_MS });
    await this.ctx.storage.setAlarm(Date.now() + CODE_MS);
  }

  async useCode() {
    const c = await this.ctx.storage.get('code');
    await this.ctx.storage.deleteAll();
    return c && c.until > Date.now() ? c : null;
  }

  async alarm() {
    if (await this.ctx.storage.get('code')) return this.ctx.storage.deleteAll();
    const ring = await this.ctx.storage.get('ring');
    if (ring?.status !== 'sent') return;
    const phones = (await this.ctx.storage.get('phones')) ?? [];
    const from = phones.find((p) => p.id === ring.from);
    const partner = phones.find((p) => p !== from);
    if (!from || !partner) return;
    await this.#callAgain(ring);
    if ((await this.#ringPush(ring, from, partner)) === 'gone') await this.#set(ring.id, 'gone');
  }

  async #callAgain(ring) {
    const next = AGAIN.map((s) => ring.at + s * 1000).find((t) => t > Date.now() + 1000);
    if (next) await this.ctx.storage.setAlarm(next);
  }

  /** The same ring each time, so a phone that gets it twice rings once. */
  #ringPush(ring, from, partner) {
    const left = Math.max(1, Math.ceil((ring.at + RING_MS - Date.now()) / 1000));
    return this.#push(partner, { type: 'ring', ring: ring.id, volume: String(ring.volume), name: from.name }, left);
  }

  async start(name, token) {
    return this.#add([], name, token);
  }

  /** The new phone takes the place of any phone the one that made the code was linked to. */
  async join(maker, name, token) {
    const phones = (await this.ctx.storage.get('phones')) ?? [];
    const keep = phones.find((p) => p.id === maker);
    if (!keep) return { status: 404, error: 'That code is wrong or has expired. Ask for a new one.' };
    await this.ctx.storage.delete('ring');
    return this.#add([keep], name, token);
  }

  async #add(others, name, token) {
    const secret = hex(random(32));
    const me = { id: hex(random(8)), secret: await hash(secret), name, push: token, seen: Date.now() };
    await this.ctx.storage.put('phones', [...others, me]);
    return { phone: me.id, secret, partner: others[0] ? about(others[0]) : null };
  }

  async act(id, secret, what, body) {
    const phones = (await this.ctx.storage.get('phones')) ?? [];
    const me = phones.find((p) => p.id === id);
    if (!me || me.secret !== (await hash(secret))) return { status: 401, error: 'This phone is no longer linked.' };
    const partner = phones.find((p) => p !== me);
    me.seen = Date.now();
    if (typeof body.push === 'string' && body.push && body.push.length <= 1000) me.push = body.push;
    await this.ctx.storage.put('phones', phones);
    let ring = await this.ctx.storage.get('ring');
    if (ring && (ring.rangAt ?? ring.at) + RING_MS + 30_000 < Date.now() && ['sent', 'ringing'].includes(ring.status)) {
      ring = { ...ring, status: ring.status === 'sent' ? 'unreachable' : 'ended' };
      await this.ctx.storage.put('ring', ring);
    }

    if (what === 'ring') {
      if (!partner) return { status: 409, error: 'Link another phone first.' };
      const volume = Math.round(Number(body.volume));
      if (!(volume >= 1 && volume <= 100)) return { status: 400, error: 'Pick a volume from 1 to 100.' };
      const recent = ((await this.ctx.storage.get('recent')) ?? []).filter((t) => t > Date.now() - 3_600_000);
      if (recent.length >= RINGS_PER_HOUR) return { status: 429, error: 'That is a lot of rings. Wait a while and try again.' };
      await this.ctx.storage.put('recent', [...recent, Date.now()]);
      ring = { id: hex(random(8)), from: me.id, volume, at: Date.now(), status: 'sent' };
      await this.ctx.storage.put('ring', ring);
      const sent = await this.#ringPush(ring, me, partner);
      if (sent !== 'sent') ring = await this.#set(ring.id, sent);
      // The phone may have answered already, which the next look at the state shows.
      else await this.#callAgain(ring);
    } else if (what === 'stop' && ring?.from === me.id && ['sent', 'ringing'].includes(ring.status)) {
      const id = ring.id;
      ring = await this.#set(id, 'stopped');
      if (partner) await this.#push(partner, { type: 'stop', ring: id });
    } else if (what === 'report') {
      const known = ['ringing', 'stopped', 'ended', 'failed'].includes(body.status);
      if (!known || ring?.id !== body.ring || ring.from === me.id) return { status: 400, error: 'Unknown ring.' };
      if (['sent', 'ringing', 'unreachable'].includes(ring.status)) ring = await this.#set(ring.id, body.status);
    } else if (what === 'unlink') {
      await this.ctx.storage.deleteAll();
      if (partner) await this.#push(partner, { type: 'unlinked' });
      return { partner: null, ring: null };
    }
    return {
      partner: partner ? about(partner) : null,
      ring: ring?.from === me.id ? { id: ring.id, status: ring.status, ...(ring.rangAt && { took: Math.round((ring.rangAt - ring.at) / 1000) }) } : null,
    };
  }

  /** Read again before writing: the other phone may have reported while a push was on its way. */
  async #set(id, status) {
    const ring = await this.ctx.storage.get('ring');
    if (ring?.id !== id) return ring;
    const next = { ...ring, status };
    if (status === 'ringing') next.rangAt ??= Date.now();
    await this.ctx.storage.put('ring', next);
    return next;
  }

  async #push(phone, data, seconds) {
    try {
      return await push(this.env, phone.push, data, seconds);
    } catch (e) {
      console.error(e.message);
      return 'failed';
    }
  }
}
