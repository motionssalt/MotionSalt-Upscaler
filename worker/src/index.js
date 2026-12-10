// MotionSalt rendezvous Worker.
// Stores, per session id: sha256 of the caller's proof (never the token), the current public
// address, the time of the last heartbeat and a small diagnostics snapshot. 24 h TTL.
// Free-tier KV budget (1,000 writes/day across all users): write only on first registration,
// address change, job start/finish, last words, and at most one heartbeat per 10 minutes.
// Never store per-second vitals here; those live on the phone.

export const TTL_SECONDS = 86400;
export const MAX_BODY = 8192;
export const HEARTBEAT_INTERVAL_MS = 600_000;   // at most 1 periodic KV write per 10 minutes
export const DIAG_INTERVAL_BUSY_MS = HEARTBEAT_INTERVAL_MS;
export const DIAG_INTERVAL_IDLE_MS = HEARTBEAT_INTERVAL_MS;
export const RATE_WINDOW_MS = 10_000;
export const RATE_MAX = 8;

const ID_RE = /^[A-Za-z0-9_-]{6,64}$/;
const URL_RE = /^https:\/\/[A-Za-z0-9.-]+(:\d+)?(\/[^\s]*)?$/;
const rate = new Map(); // per isolate, best effort

const JSON_HEADERS = { 'content-type': 'application/json', 'cache-control': 'no-store' };
const json = (obj, status = 200) => new Response(JSON.stringify(obj), { status, headers: JSON_HEADERS });
const forbidden = () => json({ error: 'forbidden' }, 403);

async function sha256Hex(text) {
  const buf = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(text));
  return [...new Uint8Array(buf)].map((b) => b.toString(16).padStart(2, '0')).join('');
}

function timingSafeEqual(a, b) {
  if (a.length !== b.length) return false;
  let r = 0;
  for (let i = 0; i < a.length; i++) r |= a.charCodeAt(i) ^ b.charCodeAt(i);
  return r === 0;
}

function limited(id, now) {
  const hits = (rate.get(id) || []).filter((t) => now - t < RATE_WINDOW_MS);
  hits.push(now);
  rate.set(id, hits);
  if (rate.size > 2000) for (const k of rate.keys()) { rate.delete(k); if (rate.size < 1000) break; }
  return hits.length > RATE_MAX;
}

function bearer(request) {
  const h = request.headers.get('authorization') || '';
  const m = /^Bearer ([A-Za-z0-9_-]{16,200})$/.exec(h);
  return m ? m[1] : null;
}

function cleanDiag(d) {
  if (d === undefined || d === null) return undefined;
  if (typeof d !== 'object' || Array.isArray(d)) return null;
  if ('vitals' in d || 'samples' in d) return null; // per-second vitals belong on the phone, never KV
  const s = JSON.stringify(d);
  return s.length > 6000 ? null : d;
}

function jobChangedBetween(prevDiag, nextDiag) {
  if (nextDiag === undefined) return false;
  const prevId = prevDiag && prevDiag.job ? prevDiag.job.id || null : null;
  const nextId = nextDiag && nextDiag.job ? nextDiag.job.id || null : null;
  const prevBusy = Boolean(prevDiag && prevDiag.busy);
  const nextBusy = Boolean(nextDiag && nextDiag.busy);
  return prevId !== nextId || prevBusy !== nextBusy;
}

export async function handle(request, env, now = Date.now()) {
  const url = new URL(request.url);
  const m = /^\/v1\/s\/([^/]+)$/.exec(url.pathname);
  if (url.pathname === '/' || url.pathname === '/v1/health') return json({ ok: true, service: 'msu-rendezvous' });
  if (!m) return json({ error: 'not_found' }, 404);

  const id = m[1];
  if (!ID_RE.test(id)) return forbidden();
  const proof = bearer(request);
  if (!proof) return forbidden();
  if (request.method !== 'PUT' && request.method !== 'GET') return json({ error: 'method_not_allowed' }, 405);
  if (limited(id, now)) return json({ error: 'rate_limited' }, 429);

  const key = 's:' + id;
  const hash = await sha256Hex(proof);
  const raw = await env.MSU_RV.get(key);
  const rec = raw ? JSON.parse(raw) : null;

  if (request.method === 'GET') {
    if (!rec || !timingSafeEqual(rec.h, hash)) return forbidden();
    return json({ url: rec.url, updated_at: rec.updated_at, last_heartbeat_at: rec.hb_at, diag: rec.diag ?? null, server_time: now });
  }

  // PUT
  const text = await request.text();
  if (text.length > MAX_BODY) return json({ error: 'too_large' }, 413);
  let body;
  try { body = JSON.parse(text || '{}'); } catch { return json({ error: 'bad_json' }, 400); }
  if (!body || typeof body !== 'object' || Array.isArray(body)) return json({ error: 'bad_json' }, 400);
  if (rec && !timingSafeEqual(rec.h, hash)) return forbidden();
  if (body.token_proof !== undefined && body.token_proof !== hash) return forbidden();

  const diag = cleanDiag(body.diag);
  if (diag === null) return json({ error: 'bad_diag' }, 400);
  const newUrl = body.url === undefined ? undefined : String(body.url).replace(/\/+$/, '');
  if (newUrl !== undefined && !URL_RE.test(newUrl)) return json({ error: 'bad_url' }, 400);

  if (!rec) {
    if (!newUrl) return json({ error: 'url_required' }, 400);
    const fresh = { h: hash, url: newUrl, updated_at: now, hb_at: now, diag: diag ?? null, diag_at: now };
    await env.MSU_RV.put(key, JSON.stringify(fresh), { expirationTtl: TTL_SECONDS });
    return json({ ok: true, stored: true, first: true });
  }

  const urlChanged = newUrl !== undefined && newUrl !== rec.url;
  const jobChanged = jobChangedBetween(rec.diag, diag);
  const due = now - (rec.diag_at || 0) >= HEARTBEAT_INTERVAL_MS;
  const last = diag && diag.final === true;   // last words are always stored
  if (!urlChanged && !jobChanged && !due && !last) return json({ ok: true, stored: false });

  const next = { ...rec };
  if (urlChanged) { next.url = newUrl; next.updated_at = now; }
  next.hb_at = now;
  if (diag !== undefined) { next.diag = diag; next.diag_at = now; }
  await env.MSU_RV.put(key, JSON.stringify(next), { expirationTtl: TTL_SECONDS });
  return json({ ok: true, stored: true, url_changed: urlChanged, job_changed: jobChanged });
}

export default {
  async fetch(request, env) {
    try { return await handle(request, env); } catch { return json({ error: 'internal' }, 500); }
  },
};
