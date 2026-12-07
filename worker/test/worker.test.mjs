import test from 'node:test';
import assert from 'node:assert/strict';
import { handle, TTL_SECONDS, DIAG_INTERVAL_BUSY_MS, DIAG_INTERVAL_IDLE_MS, MAX_BODY } from '../src/index.js';

class FakeKV {
  constructor() { this.m = new Map(); this.puts = 0; }
  async get(k) { const e = this.m.get(k); return e ? e.v : null; }
  async put(k, v, o) { this.puts++; this.m.set(k, { v, ttl: o && o.expirationTtl }); }
}
const PROOF = 'a'.repeat(64), OTHER = 'b'.repeat(64);
const req = (method, id, proof, body) => new Request('https://rv.test/v1/s/' + id, {
  method, headers: proof ? { authorization: 'Bearer ' + proof } : {}, body: body === undefined ? undefined : JSON.stringify(body) });
const env = () => ({ MSU_RV: new FakeKV() });
let n = 0; const sid = () => 'sess' + (++n) + 'abcdef';
const j = async (r) => r.json();

test('first PUT registers hash only, never the proof', async () => {
  const e = env(), id = sid();
  const r = await handle(req('PUT', id, PROOF, { url: 'https://a.trycloudflare.com', diag: { busy: false } }), e, 1000);
  assert.equal(r.status, 200);
  const stored = e.MSU_RV.m.get('s:' + id);
  assert.equal(stored.ttl, TTL_SECONDS);
  assert.ok(!stored.v.includes(PROOF));
  assert.match(JSON.parse(stored.v).h, /^[0-9a-f]{64}$/);
});

test('GET needs the same proof; wrong or missing proof reveals nothing', async () => {
  const e = env(), id = sid();
  await handle(req('PUT', id, PROOF, { url: 'https://a.trycloudflare.com' }), e, 1000);
  const ok = await handle(req('GET', id, PROOF), e, 2000);
  const body = await j(ok);
  assert.equal(ok.status, 200); assert.equal(body.url, 'https://a.trycloudflare.com');
  const bad = await handle(req('GET', id, OTHER), e, 2000);
  const none = await handle(req('GET', id), e, 2000);
  const unknown = await handle(req('GET', 'unknownid123', PROOF), e, 2000);
  for (const r of [bad, none, unknown]) { assert.equal(r.status, 403); assert.deepEqual(await j(r), { error: 'forbidden' }); }
});

test('later PUT with another proof is 403 and changes nothing', async () => {
  const e = env(), id = sid();
  await handle(req('PUT', id, PROOF, { url: 'https://a.trycloudflare.com' }), e, 1000);
  const r = await handle(req('PUT', id, OTHER, { url: 'https://evil.example.com' }), e, 2000);
  assert.equal(r.status, 403);
  assert.equal((await j(await handle(req('GET', id, PROOF), e, 3000))).url, 'https://a.trycloudflare.com');
});

test('URL change is written immediately; diag at most every 60 s busy / 120 s idle', async () => {
  const e = env(), id = sid();
  await handle(req('PUT', id, PROOF, { url: 'https://a.trycloudflare.com', diag: { busy: true, n: 0 } }), e, 0);
  assert.equal(e.MSU_RV.puts, 1);
  const r1 = await j(await handle(req('PUT', id, PROOF, { diag: { busy: true, n: 1 } }), e, 25_000));
  assert.equal(r1.stored, false); assert.equal(e.MSU_RV.puts, 1);
  const r2 = await j(await handle(req('PUT', id, PROOF, { diag: { busy: true, n: 2 } }), e, DIAG_INTERVAL_BUSY_MS + 1));
  assert.equal(r2.stored, true); assert.equal(e.MSU_RV.puts, 2);
  const t0 = DIAG_INTERVAL_BUSY_MS + 1;
  const r3 = await j(await handle(req('PUT', id, PROOF, { diag: { busy: false, n: 3 } }), e, t0 + 61_000));
  assert.equal(r3.stored, false);                       // idle waits 120 s
  const r4 = await j(await handle(req('PUT', id, PROOF, { diag: { busy: false, n: 4 } }), e, t0 + DIAG_INTERVAL_IDLE_MS + 1));
  assert.equal(r4.stored, true);
  const r5 = await j(await handle(req('PUT', id, PROOF, { url: 'https://b.trycloudflare.com' }), e, t0 + DIAG_INTERVAL_IDLE_MS + 2));
  assert.equal(r5.stored, true); assert.equal(r5.url_changed, true);
  const got = await j(await handle(req('GET', id, PROOF), e, t0 + DIAG_INTERVAL_IDLE_MS + 3));
  assert.equal(got.url, 'https://b.trycloudflare.com'); assert.equal(got.updated_at, t0 + DIAG_INTERVAL_IDLE_MS + 2);
});

test('last words (diag.final) are always stored', async () => {
  const e = env(), id = sid();
  await handle(req('PUT', id, PROOF, { url: 'https://a.trycloudflare.com', diag: { busy: true } }), e, 0);
  const r = await j(await handle(req('PUT', id, PROOF, { diag: { final: true, reason: 'sigterm' } }), e, 1000));
  assert.equal(r.stored, true);
  assert.equal((await j(await handle(req('GET', id, PROOF), e, 2000))).diag.reason, 'sigterm');
});

test('validation: size cap, bad json, bad url, http url, first PUT needs url, bad id', async () => {
  const e = env(), id = sid();
  const big = await handle(req('PUT', id, PROOF, { url: 'https://a.trycloudflare.com', pad: 'x'.repeat(MAX_BODY) }), e, 0);
  assert.equal(big.status, 413);
  assert.equal((await handle(req('PUT', id, PROOF, { diag: {} }), e, 0)).status, 400);
  assert.equal((await handle(req('PUT', id, PROOF, { url: 'http://a.trycloudflare.com' }), e, 0)).status, 400);
  assert.equal((await handle(req('PUT', id, PROOF, { url: 'javascript:alert(1)' }), e, 0)).status, 400);
  assert.equal((await handle(req('PUT', 'a', PROOF, { url: 'https://a.trycloudflare.com' }), e, 0)).status, 403);
  const r = new Request('https://rv.test/v1/s/' + id, { method: 'PUT', headers: { authorization: 'Bearer ' + PROOF }, body: '{nope' });
  assert.equal((await handle(r, e, 0)).status, 400);
});

test('token_proof in the body must match the bearer hash', async () => {
  const e = env(), id = sid();
  const r = await handle(req('PUT', id, PROOF, { url: 'https://a.trycloudflare.com', token_proof: 'deadbeef' }), e, 0);
  assert.equal(r.status, 403);
});

test('per-id rate limit', async () => {
  const e = env(), id = sid();
  await handle(req('PUT', id, PROOF, { url: 'https://a.trycloudflare.com' }), e, 5_000_000);
  let last;
  for (let i = 0; i < 12; i++) last = await handle(req('GET', id, PROOF), e, 5_000_001 + i);
  assert.equal(last.status, 429);
});

test('unknown routes and methods', async () => {
  const e = env(), id = sid();
  assert.equal((await handle(new Request('https://rv.test/nope'), e, 0)).status, 404);
  assert.equal((await handle(new Request('https://rv.test/v1/s/' + id, { method: 'DELETE', headers: { authorization: 'Bearer ' + PROOF } }), e, 0)).status, 405);
  assert.equal((await handle(new Request('https://rv.test/v1/health'), e, 0)).status, 200);
});
