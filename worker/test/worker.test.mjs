import test from 'node:test';
import assert from 'node:assert/strict';
import { handle, TTL_SECONDS, HEARTBEAT_INTERVAL_MS, MAX_BODY } from '../src/index.js';

class FakeKV {
  constructor() { this.m = new Map(); this.puts = 0; }
  async get(k) { const e = this.m.get(k); return e ? e.v : null; }
  async put(k, v, o) { this.puts++; this.m.set(k, { v, ttl: o && o.expirationTtl }); }
}

const PROOF = 'a'.repeat(64), OTHER = 'b'.repeat(64);
const req = (method, id, proof, body) => new Request('https://rv.test/v1/s/' + id, {
  method, headers: proof ? { authorization: 'Bearer ' + proof } : {}, body: body === undefined ? undefined : JSON.stringify(body)
});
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

test('KV writes only on URL change, job start/finish, and at most one heartbeat per 10 minutes', async () => {
  const e = env(), id = sid();
  await handle(req('PUT', id, PROOF, { url: 'https://a.trycloudflare.com', diag: { busy: false, job: null, n: 0 } }), e, 0);
  assert.equal(e.MSU_RV.puts, 1);

  // Within 10 minutes with same job state -> throttled (no KV write)
  const r1 = await j(await handle(req('PUT', id, PROOF, { diag: { busy: false, job: null, n: 1 } }), e, 300_000));
  assert.equal(r1.stored, false); assert.equal(e.MSU_RV.puts, 1);

  // Job starts -> written immediately
  const rStart = await j(await handle(req('PUT', id, PROOF, { diag: { busy: true, job: { id: 'j1' }, n: 2 } }), e, 305_000));
  assert.equal(rStart.stored, true); assert.equal(rStart.job_changed, true); assert.equal(e.MSU_RV.puts, 2);

  // Same job still running 9 minutes later -> throttled
  const rMid = await j(await handle(req('PUT', id, PROOF, { diag: { busy: true, job: { id: 'j1' }, n: 3 } }), e, 305_000 + 540_000));
  assert.equal(rMid.stored, false); assert.equal(e.MSU_RV.puts, 2);

  // At 10 minutes -> heartbeat written
  const tBeat = 305_000 + HEARTBEAT_INTERVAL_MS;
  const rBeat = await j(await handle(req('PUT', id, PROOF, { diag: { busy: true, job: { id: 'j1' }, n: 4 } }), e, tBeat));
  assert.equal(rBeat.stored, true); assert.equal(rBeat.job_changed, false); assert.equal(e.MSU_RV.puts, 3);

  // Job finishes -> written immediately
  const rEnd = await j(await handle(req('PUT', id, PROOF, { diag: { busy: false, job: null, n: 5 } }), e, tBeat + 15_000));
  assert.equal(rEnd.stored, true); assert.equal(rEnd.job_changed, true); assert.equal(e.MSU_RV.puts, 4);

  // URL change -> written immediately
  const rUrl = await j(await handle(req('PUT', id, PROOF, { url: 'https://b.trycloudflare.com' }), e, tBeat + 20_000));
  assert.equal(rUrl.stored, true); assert.equal(rUrl.url_changed, true); assert.equal(e.MSU_RV.puts, 5);
  const got = await j(await handle(req('GET', id, PROOF), e, tBeat + 21_000));
  assert.equal(got.url, 'https://b.trycloudflare.com'); assert.equal(got.updated_at, tBeat + 20_000);
});

test('last words (diag.final) are always stored', async () => {
  const e = env(), id = sid();
  await handle(req('PUT', id, PROOF, { url: 'https://a.trycloudflare.com', diag: { busy: true } }), e, 0);
  const r = await j(await handle(req('PUT', id, PROOF, { diag: { final: true, reason: 'sigterm' } }), e, 1000));
  assert.equal(r.stored, true);
  assert.equal((await j(await handle(req('GET', id, PROOF), e, 2000))).diag.reason, 'sigterm');
});

test('validation: size cap, bad json, bad url, http url, first PUT needs url, bad id, per-second vitals rejected', async () => {
  const e = env(), id = sid();
  const big = await handle(req('PUT', id, PROOF, { url: 'https://a.trycloudflare.com', pad: 'x'.repeat(MAX_BODY) }), e, 0);
  assert.equal(big.status, 413);
  assert.equal((await handle(req('PUT', id, PROOF, { diag: {} }), e, 0)).status, 400);
  assert.equal((await handle(req('PUT', id, PROOF, { url: 'http://a.trycloudflare.com' }), e, 0)).status, 400);
  assert.equal((await handle(req('PUT', id, PROOF, { url: 'javascript:alert(1)' }), e, 0)).status, 400);
  assert.equal((await handle(req('PUT', id, PROOF, { url: 'https://a.trycloudflare.com', diag: { vitals: [] } }), e, 0)).status, 400);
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
