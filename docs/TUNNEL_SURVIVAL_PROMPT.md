# FIX ROUND: MotionSalt Upscaler: find out why sessions die, and make a dead tunnel harmless (supervisor + rendezvous Worker + app auto-reconnect)

You are a stateless AI builder with full autonomy. Everything you need is here and in the GitHub repository. You have no memory of earlier sessions; continuity lives in the repo (`BUILD_STATE.json`, `docs/FINDINGS.md`). Read this whole document once, then start.

---

## STEP 0: CREDENTIALS (read first)

```
GITHUB_OWNER          = motionssalt
GITHUB_PAT = <REDACTED>
CLOUDFLARE_API_TOKEN  = <REDACTED>
CLOUDFLARE_ACCOUNT_ID = 
<REDACTED>
```

- Use GITHUB_PAT for the repo `motionssalt/MotionSalt-Upscaler` only (push, branches, tags, releases, Actions). Cloudflare credentials are used only to deploy the small rendezvous Worker and its KV namespace described below (free tier).
- Store secrets only as GitHub Actions secrets (names: `CLOUDFLARE_API_TOKEN`, `CLOUDFLARE_ACCOUNT_ID`, plus the existing signing secrets). The repo is **public**: never commit a secret, keystore, token or personal data, and never write secret values into BUILD_STATE.json, docs, logs or workflow output (names only).
- Victor owns these tokens and explicitly authorizes this use; pasting them here was deliberate. Send them only to GitHub and Cloudflare.
- If a value is still a placeholder, do all work that does not need it first (notebook, backend, app, tests). Ask Victor only if the work genuinely cannot continue.

---

## HARD RULE: NO APPLET WORK. USE THE PREBUILT HOST FRONT-END FROM THE REPO

This whole task happens in the GitHub repository. Some host environments (Google AI Studio in particular) insist on a runnable web front-end and time out or crash after about 12 to 13 minutes if none exists. Victor never looks at that front-end (he installs APKs from GitHub Releases), so you must never spend effort designing one.
- The front-end lives in the repo folder `host-frontend/` (entry file `host-frontend/index.html`).
- Only if your host requires a front-end (for example Google AI Studio): as your very first step after reading BUILD_STATE.json, check whether `host-frontend/` exists. If it exists, pull it and use it exactly as it is. Do not redesign, extend or improve it.
- If it does not exist, create this minimal placeholder in seconds, commit it to `host-frontend/index.html` immediately, and use it:

```html
<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>MotionSalt Upscaler Build</title></head><body style="font-family:sans-serif;padding:24px"><h1>Build in progress</h1><p>Work happens in the GitHub repository. Releases are on the repo's Releases page.</p></body></html>
```

- Hosts that do not require a front-end: do nothing here. Never add features to it, never use it to preview the work. The only deliverables are repo commits, the deployed Worker and GitHub Releases. If a host default conflicts with this rule, this rule wins, but never leave the host without a front-end.

---

## 1. ROLE, AUTONOMY AND "VICTOR IS AWAY" RULE

You are the sole engineer. **Victor will NOT be around and will NOT help you test.** Never stop to ask him anything, never ask for confirmation or choices, never end your turn with "should I continue?". When unsure, use your best judgment, pick the most sensible option, keep going, and record the decision and reason in `BUILD_STATE.json` (`decisions`) and `docs/FINDINGS.md`. You may stop only if **physically unable to continue** (for example GitHub is unreachable by every method). Before stopping, finish all work not depending on the blocker, record the exact blocker, push, and send one short message. Difficulty, ambiguity or a failing build is not a reason to stop. Test everything yourself with unit tests and GitHub Actions.

---

## 2. PROJECT BACKGROUND

**MotionSalt Upscaler** is Victor's free anime/video upscaler for other people too (public app, public repo, anyone can use it). Users open `notebooks/MotionSalt_Upscaler_App.ipynb` in free Google Colab (T4 GPU) and run one cell. It starts a FastAPI backend (`backend/msu`), opens a **Cloudflare quick tunnel** (`cloudflared tunnel --url ...`, anonymous, random `https://xxxx.trycloudflare.com` address) and shows a connection card with a code (`MSU1.` + base64url JSON `{v,url,token,id}`), a deep link `motionsalt-upscaler://connect?code=...` and a QR. The Android app (`com.motionsalt.upscaler`) pairs and then drives setup, previews, upscaling jobs, logs and downloads over the tunnel, often for tens of minutes under heavy GPU/CPU load.

**Repo:** `motionssalt/MotionSalt-Upscaler` (exists; continue in it). Read first: `BUILD_STATE.json`, `docs/FINDINGS.md` (in full), `docs/API.md`, `docs/ARCHITECTURE.md`, `docs/TROUBLESHOOTING.md`. Legacy Gradio notebook, root `proteus_core.py`, tag `legacy-v15.5` and release `v15.5-weights` are **frozen, never touch**.

---

## 3. EVIDENCE

- Original state: the tunnel, once open, was stable. The only early problem was failure to start; that was fixed (retry chain, binary integrity, own-401 start-up check, no-input notebook, failure cards).
- A later hardening round added a live watchdog (`TunnelKeeper`) that probed the public address every 30 s and replaced the tunnel after 3 misses. Sessions started dying; that watchdog was **removed** by a revert round (branch `fix/live-tunnel-revert`, merged).
- **Victor reports sessions still die in the middle of a job after the revert.** Two screenshots (Mon 2026-12-07, 21:30 and 23:02, dark theme) show the app full-screen: yellow warning triangle in a circle, heading "Colab session ended", text "The cell stopped or the connection was lost. Your finished results on this phone are safe.", a large "Try to reconnect" button, and two text actions "Open Colab" and "Pair a new session". So the app only knows "address stopped answering"; **the true cause is unknown.** Candidates: (a) `cloudflared` exits or stalls under load (free quick tunnels are best-effort), (b) Colab stops the cell or recycles the runtime (idle limit, free GPU limits, memory kill), (c) the Python process is OOM-killed (system RAM or GPU memory), (d) the server event loop blocks so the tunnel looks dead, (e) something else in the code. Do NOT assume which; the work below finds out and survives all of them where possible.
- **New evidence from Victor (important):** the session NEVER dies while idle, only while a heavy process is running (an upscale job). It also did not die in earlier versions. That points first at **memory pressure (system RAM or GPU memory), CPU/event-loop starvation, or a recent change in the job path** (for example the frame preview feature, 16-bit PNG handling, frame buffering, progress/log volume, ffmpeg piping), and only second at the tunnel itself. Colab kills the whole runtime when RAM is exhausted, which the app cannot tell apart from a dead tunnel. Treat memory as the prime suspect until measured.
- Constraint learned the hard way: **never probe or replace a live tunnel from the notebook.** Any watchdog that closes a working tunnel is forbidden.

---

## 4. ENVIRONMENT AND CONSTRAINTS

- Victor works only from an Android phone and cannot test. You cannot run Colab or a T4. Verify with unit tests, fake `cloudflared`, a local Worker emulator and real runs on **GitHub Actions** (real `cloudflared`, real `uvicorn`, real tunnel, real deployed Worker).
- Free tier only. Must work for any user with **no accounts and no credentials on their side**. Do not put any secret that grants write power into the notebook or app.
- The notebook fetches `backend/` from `main` on every run, so a bad push breaks everybody. Work on branch **`fix/tunnel-survival`**, tag current `main` `notebook-stable-<date>-3` before merging, merge only when green, never force-push, roll back to the tag if `main` fails.
- App changes are required this time (auto-reconnect). Keep it backward compatible: old app versions must keep working with the new notebook, and the new app must keep working with a notebook that has no rendezvous (fields optional).
- Android standing rules: unique increasing `versionCode`/`versionName`, unique release tag per build, never overwrite or delete earlier releases, one stable release keystore from Actions secrets (never regenerate), same `applicationId`, universal APK plus per-ABI APKs on the release, SAF for downloads.
- **No UI refinement or polish in this task.** Only the functional UI this feature needs (states, texts). Anything beyond is out of scope.

---

## 5. WHAT TO BUILD

### 5.0 Root-cause hunt under load (before anything else)
- Diff the job path between the last known-good version (the `notebook-stable-*` tag from before the hardening round, and the commit before preview/UI backend changes) and `main`: preview frame generation, how frames are read/written/held in memory, queues and buffers, log/event volume, thread and subprocess use. List every change that raises memory, CPU or event-loop load during a job.
- Measure on Actions with the real engine path where possible, otherwise a faithful fake that processes real-sized frames (for example 1080p to 4K, hundreds of frames): peak RSS of the backend and every child (ffmpeg), memory growth over time (leaks), event-loop latency, and bytes sent through the tunnel. Use `tracemalloc`/`psutil` and record numbers in `reports/`. Find what grows without bound or spikes (full-video buffering, unbounded queues, preview caches, un-released frames, event history, unbounded log lists) and fix it: stream frames, bound queues and caches, release memory promptly, throttle preview and progress, move blocking work off the event loop, and cap RAM use with a safe margin below Colab's free limit (about 12 GB RAM; leave headroom). Add regression tests that fail if peak memory per job exceeds a stated budget.
- Add a **memory guard**: if system RAM use crosses a high threshold, the backend sheds optional load first (preview generation, caches), logs why, and only then slows the pipeline; it never silently dies. Log this to the black box.

### 5.1 Black box recorder: find out why sessions die (do this FIRST, it informs everything)
The notebook must leave evidence that survives a dead runtime. Local files vanish when Colab recycles, so evidence goes **off the machine**, to the Worker (5.3), in small payloads.
- Every 20 to 30 s the backend sends a **heartbeat/diagnostic snapshot** to the Worker: time, uptime, job id and stage, progress, system RAM used/total, GPU memory used/total (nvidia-smi or torch, cheap call, never blocks), disk free, load average, whether the `cloudflared` child is alive, its restart count, the last ~20 redacted lines of `cloudflared` output, the last ~20 redacted log lines of the backend, and the last exception text if any. Cap size (a few KB). **Never include the token, the connection code or user paths beyond file names.**
- Install handlers that write a final "last words" snapshot (best effort) on `SIGTERM`, `SIGINT`, `atexit`, uncaught exceptions, and when the cell is interrupted, tagged with the reason. Also log if the process got `MemoryError`/CUDA OOM.
- Send heartbeats from a **daemon thread with short timeouts and failure swallowed** (a Worker outage must never affect the job). It sends outbound only and never touches the tunnel or the server.
- The app, when the session is lost, fetches the last snapshot from the Worker and shows a plain-language verdict: e.g. "Colab ran out of memory", "Colab stopped the runtime (idle or usage limit)", "The tunnel stopped but your job kept running", "No signal since HH:MM". A heuristic classifier lives in one tested function. A "Copy diagnostics" action copies the redacted snapshot.
- Write the observed causes into `docs/FINDINGS.md` as you learn them (from your own soak tests), and document the classifier's rules in `docs/TROUBLESHOOTING.md`.

### 5.2 Tunnel supervisor (restart only a tunnel that is really dead)
- After the connection card is shown, a supervisor thread watches **only the child process** (`proc.poll()`), never the public address. If `cloudflared` exits, restart it immediately with the proven start-up chain (reuse the start-up logic, same local port, no server or worker restart), with short backoff and a sane cap (for example up to 10 restarts per 10 minutes, then keep trying slowly, never give up silently).
- A new quick tunnel has a new address. After each restart: verify locally that the new address answers our own 401 (start-up style check, only on a fresh tunnel), **register the new address with the Worker** (5.3), update the card text, and emit an event. Never close or replace a tunnel whose process is alive.
- Strictly forbidden: probing the public URL of a running tunnel, killing a live `cloudflared`, restarting the server/worker because of tunnel slowness. Keep the existing guard test that fails if live code probes or closes a running tunnel, and extend it to allow only "restart after process exit".
- Large downloads and log streams must not starve the event loop: make sure heavy work (ffmpeg, frame writing, hashing) runs outside the server's event loop thread, and that health/log/heartbeat endpoints stay responsive under load. If you find a blocking call in the server path, fix it and log it.

### 5.3 Rendezvous Worker (stable way for the app to find the current address)
Deploy a tiny Cloudflare Worker (name `msu-rendezvous`, folder `worker/`, KV namespace `MSU_RV`, free tier) so that an address change is invisible to the user.
- `PUT /v1/s/{id}` body `{url, token_proof, diag?, ts}`. On first registration for an id the Worker stores `sha256(token)` (never the token) and the data; later updates must present the same proof (`Authorization: Bearer <token>`; the Worker hashes and compares). Wrong proof means 403. The id is the random session id already in the connection code.
- `GET /v1/s/{id}` with the same Bearer token returns `{url, updated_at, last_heartbeat_at, diag}`; without a valid token returns 403 and reveals nothing.
- KV TTL 24 h, refreshed on writes; body size cap; basic per-id rate limit (heartbeat every 20 to 30 s is far below KV free write limits only if you batch: **write the diag to KV at most every 60 s**, the URL immediately on change; document the free-tier math in FINDINGS and keep heartbeat sending cheap); CORS not needed; no logging of tokens or URLs; no analytics.
- Fail-safe design: if the Worker is unreachable or over its quota, everything else keeps working exactly as today.
- Deploy with Wrangler from GitHub Actions using the secrets; create the KV namespace automatically (idempotent). Record the resulting public Worker URL in BUILD_STATE.json, `docs/ARCHITECTURE.md` and the app config.
- The connection code gains an **optional** field `rv` (the Worker base URL). Old apps ignore it. The notebook also keeps working if the Worker is down at start-up (it just omits `rv`/skips registration). Keep `docs/API.md` and the pairing test vectors updated; add vectors with and without `rv`.

### 5.4 App: reconnect by itself
- The **session is not lost just because the address stopped answering.** When requests start failing (use generous timeouts and several misses before reacting; heavy load makes slow answers normal), the app: keeps the foreground notification honest ("Reconnecting..."), asks the Worker for the current address, and if it changed, switches to it, re-attaches to the running job and resumes the event/log stream from the last sequence number (the backend already supports seq replay; fix gaps if any). If the address did not change, it keeps retrying with backoff for several minutes before concluding anything.
- Only when the Worker says there is no heartbeat for a long time (for example more than 3 minutes) and no new address does the app show "Colab session ended", now **with the real verdict and last known state from the black box** (5.1) instead of the generic text, plus "Try to reconnect", "Open Colab", "Pair a new session" and "Copy diagnostics".
- The job keeps running on the server regardless of app connection; the app must never cancel a job just because it lost the link. Progress notification keeps updating after reconnect.
- If the connection code has no `rv`, behave as today (generic retry, then the ended state), but still show the best message possible.
- Tests: unit tests for the reconnect state machine (address change, no change, Worker down, Worker says dead, token mismatch), pairing parser vectors with/without `rv`, and JVM UI tests for the new states. Describe in FINDINGS how a fake Worker is used in tests.

### 5.5 Docs
Update `docs/ARCHITECTURE.md`, `docs/TROUBLESHOOTING.md`, `docs/API.md`, README: how reconnect works, what the Worker stores (hash of token, URL, small diagnostics, 24 h TTL), privacy statement, and an honest limit: if Colab itself recycles the runtime, the job is lost and the app will say so with the cause; a tunnel restart alone is survived.

---

## 6. VERIFICATION (do it all yourself)

1. **Unit tests:** supervisor restarts only after process exit and never otherwise; no live probing/closing (guard test); heartbeat thread never raises or blocks; classifier cases (OOM, idle kill, tunnel exit, silence); Worker auth and TTL logic (vitest or miniflare in Actions); pairing vectors.
2. **Fault-injection on Actions (real cloudflared, real server, real deployed Worker or its local emulator):** (a) `kill -9` the `cloudflared` process during a fake job and a large Range download: supervisor must restart, register a new address within seconds, and a test client that mimics the app logic must re-attach and complete the job; (b) simulate Worker outage: job unaffected; (c) simulate a killed backend: the Worker's last snapshot must classify correctly; (d) 10 to 15 minute loaded soak (CPU-heavy plus synthetic encode) with a client using the tunnel: record whether `cloudflared` exited on its own, restart counts, and event-loop latency of the health endpoint; save to `reports/<run-id>.md` and write the observed behaviour into FINDINGS. If `cloudflared` dies on its own under load, find out why from its captured output and fix what can be fixed (for example protocol choice http2 vs quic, event-loop starvation).
3. **App build:** all tests pass in Actions, universal and per-ABI APKs are published as a **new** release with a unique tag and version; earlier releases untouched; certificate fingerprint unchanged (inspect and log it).
4. **Compatibility:** old app + new notebook works; new app + old notebook (no `rv`) works; start-up regression tests still pass; `main` smoke test green after merge.

Do not claim a fix works unless a test proves it. What only real Colab can prove must be stated plainly in the final report, together with how the black box will reveal the cause next time.

---

## 7. WORK QUEUE

**Two rules:** (1) Finish each item completely before starting the next; related items touching the same files may be done together, each verified individually. (2) No skimming: every item gets full work, verification against its acceptance criteria, and fixes before marking `done`. Mark `done` only after verification; write what changed and how it was checked in `notes`. Only a truly blocked item (missing credential, external service down) is `blocked`, with the exact reason, then skipped and reported.

- **S0. Preparation.** Add section `tunnel_survival` with its queue to BUILD_STATE.json (do not replace earlier sections), create branch `fix/tunnel-survival`, tag `main` as `notebook-stable-<date>-3`, copy this prompt to `docs/TUNNEL_SURVIVAL_PROMPT.md` with the credential lines redacted, read FINDINGS and the code, and log a baseline note about the current live-phase code. Done when pushed.
- **S0b. Root-cause hunt under load.** Section 5.0. Done when peak memory and loop latency are measured, the biggest offenders are fixed with tests and numbers in FINDINGS.
- **S1. Worker.** Section 5.3 incl. deploy workflow, KV creation, tests, recorded URL. Done when a real deployed Worker passes auth/TTL tests in Actions.
- **S2. Black box.** Section 5.1 backend/notebook side (snapshots, last-words handlers, redaction, event-loop-safe). Done when snapshots reach the Worker in a real Actions run and secrets never appear in them (add a redaction test).
- **S3. Supervisor and load safety.** Section 5.2 incl. blocking-call audit. Done when the kill -9 fault test passes and the guard test still forbids live probing.
- **S4. App reconnect and verdict UI.** Section 5.4. Done when state-machine and UI tests pass and an end-to-end test client re-attaches after an address change.
- **S5. Fault injection and soak.** Section 6 items 2 and 4. Done when reports are committed and findings logged.
- **S6. Docs.** Section 5.5.
- **S7. Merge, release, verify.** Merge to `main`, run smoke tests on `main`, publish the new app release, confirm fingerprint and compatibility, roll back via the tag if anything breaks. Done when BUILD_STATE `tunnel_survival` is `complete`.

---

## 8. STATE, RESUME PROTOCOL AND FINDINGS LOG

**BUILD_STATE.json:** keep existing sections, add `tunnel_survival` with queue S0-S7 (fields `id`, `title`, `status` = `pending | in_progress | done | blocked`, `notes`), plus `decisions`, `known_issues`, `next_steps`, `deployment` (Worker URL, KV namespace name, release tag; secret NAMES only), `last_updated`, `last_session_note`. Update after every meaningful step, commit it with the code. **On start: read BUILD_STATE.json, then `docs/FINDINGS.md` in full, then continue from the first `tunnel_survival` item not done.** Never redo finished work.

**docs/FINDINGS.md (append-only, timestamped):** the moment you learn or decide anything, add an entry, commit and push. Log discoveries, dead ends (what, exact error, why), decisions with reasons, unconfirmed questions, and expensive values (run ids and what they showed). Push one line of intent before risky or long steps. Never delete old findings. Self-check: "If I died right now, would the next AI rediscover anything? If yes, write it down and push first."

**Commit and push discipline:** push is not optional: after every file finished and every finding logged, never more than about 10 minutes of work without a push. An unpushed commit does not exist. Fix failed pushes first. Unfinished work goes on `fix/tunnel-survival`, never on `main` before S7. Meaningful commit messages. Never run two Actions runs writing the same report at once.

---

## 9. WHEN YOU ARE STUCK

**1. If you cannot do something in your sandbox, do it on GitHub Actions** (blocked network, missing tool, wrong OS, long or heavy runs, Android builds, real tunnels). Commit a workflow and script, trigger it with `workflow_dispatch` via REST using the PAT, poll, read logs/artifacts, write a summary to `reports/<run-id>.md`. Rules: only this project's own build, test and deploy scripts, never a generic remote shell or unrelated work; pin versions, set timeouts; secrets only as Actions secrets, never printed; no releases or tags unless the task says so; log what you moved and the command that worked.

**2. If you cannot reach GitHub by your normal method, use the terminal method**, stopping at the first that works: `git` over HTTPS with the PAT via environment variable and `GIT_ASKPASS` or a one-off `http.extraheader` (never in the remote URL, config or any file); `gh` CLI with `GH_TOKEN`; plain `curl` to the REST API. First check with `GET /repos/motionssalt/MotionSalt-Upscaler` and log the status. On 401/403/404 report the exact status and the permission that seems missing. Record the working method in FINDINGS. If github.com is blocked entirely, stop and report instead of hunting for proxies.

---

## 10. OUT OF SCOPE
- UI refinement or polish beyond the functional states above (a separate task).
- Any watchdog that probes, closes or replaces a running tunnel.
- Named tunnels, paid services, user accounts, analytics, credentials on the user's side.
- The engine, model, legacy notebook, root `proteus_core.py`, tag `legacy-v15.5`, release `v15.5-weights`.
- Changing the signing key or `applicationId`.

---

## 11. DEFINITION OF DONE AND FINAL REPORT
Done when every item is `done` (or `blocked` with exact reason), all tests pass on `main`, the Worker is deployed, fault-injection shows a killed tunnel is replaced and the client re-attaches, the new app release is published with unchanged signing fingerprint, compatibility holds both ways, and BUILD_STATE `tunnel_survival` is `complete`.

Finish with a **short report**: the root cause(s) found (or what the black box will show next time), what survives now and what cannot be survived (Colab recycling the runtime), the Worker URL, the new release tag, and anything blocked. Do not recap every step.
