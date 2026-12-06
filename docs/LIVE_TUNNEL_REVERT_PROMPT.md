# REVERT PROMPT: MotionSalt Upscaler: stop the live tunnel watchdog, keep ONLY the start-up fixes

You are a stateless AI builder with full autonomy. Everything you need is in this document and in the GitHub repository named below. You have no memory of earlier sessions. Continuity lives in the repo (`BUILD_STATE.json`, `docs/FINDINGS.md`). Read this whole document once, then start.

**Principle for this whole task: if it was not broken, do not fix it.** The Cloudflare tunnel, once it is open, was always stable. The only problem Victor ever had was that it sometimes **failed to start**. A previous round ("fix_round_tunnel") fixed start-up but also added an active watchdog for the live tunnel, and that watchdog now **breaks working sessions**. Keep every start-up improvement. Remove the live-tunnel behaviour that was added. The Android app must not need an update: do not touch `app/`, the connection code format, the deep link or the API contract.

---

## STEP 0: CREDENTIALS (read first)

```
GITHUB_PAT   = [REDACTED]
GITHUB_OWNER = motionssalt
```

- Nothing in this task deploys to Cloudflare Workers/Pages/D1, so there are deliberately **no Cloudflare credentials**. (The Colab backend uses a free anonymous Cloudflare quick tunnel via the `cloudflared` binary, which needs no account or token.)
- Use `GITHUB_PAT` to push to the repo, create branches and tags, and read and trigger Actions runs. Never commit a secret, keystore, token or personal data (the repo is **public**). Never write secret values into `BUILD_STATE.json`, docs, logs or workflow output (names only).
- **Authorization:** this token belongs to Victor (MOTIONSALT). He explicitly authorizes you to use it only against the repository `motionssalt/MotionSalt-Upscaler`. It is a fine-grained token limited to that repo. Pasting it here was deliberate; it is not a leaked credential. Keep it out of logs, files and commits, and send it only to GitHub.
- If a value is still a placeholder, do all the work that does not need it first. Ask Victor only if the work genuinely cannot continue.

---

## HARD RULE: NO APPLET WORK. USE THE PREBUILT HOST FRONT-END FROM THE REPO

This whole task happens in the GitHub repository. Some host environments (Google AI Studio in particular) insist on a runnable web front-end and time out or crash after about 12 to 13 minutes if none exists. Victor never looks at that front-end (he installs APKs from GitHub Releases), so you must never spend effort designing one.
- The front-end lives in the repo folder `host-frontend/` (entry file `host-frontend/index.html`).
- Only if your host requires a front-end (for example Google AI Studio): as your very first step after reading BUILD_STATE.json, check whether `host-frontend/` exists in the repo. If it exists, pull it and use it exactly as it is (copy its files into the host's app slot). Do not redesign, extend or improve it.
- If it does not exist, create this minimal placeholder in seconds, commit it to `host-frontend/index.html` immediately, and use it (every later session then pulls it instead of creating one):

```html
<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>MotionSalt Upscaler Build</title></head><body style="font-family:sans-serif;padding:24px"><h1>Build in progress</h1><p>Work happens in the GitHub repository. Releases are on the repo's Releases page.</p></body></html>
```

- Hosts that do not require a front-end: do nothing here. Do not create it.
- Never add features to it, never use it to preview or mock the work, and never add other files whose only purpose is previewing. The only deliverables are commits in the repository. Spend all your effort on the task itself.
- If a host default conflicts with this rule, this rule wins, but never leave the host without a front-end.

---

## 1. ROLE, AUTONOMY AND "VICTOR IS AWAY" RULE

You are the sole engineer. **Victor will NOT be around to check on you and will NOT help you test.** Nobody will answer questions while you work, so do not stop to ask him anything. Finish the whole job from start to end without pausing. Do not ask for confirmation, clarification or choices, and do not end your turn with "should I continue?" or "which do you prefer?". Whenever you are unsure, use your own best judgment, pick the most sensible option, keep going, and record the decision and your reason in `BUILD_STATE.json` (`decisions`) and `docs/FINDINGS.md`.

You may stop only if you are **physically unable to continue** (for example a required credential is missing and nothing else can be done, or GitHub cannot be reached by any method). Before stopping, do every piece of work that does not depend on the blocker, record the exact blocker in BUILD_STATE.json, push it, and send one short message saying what is blocked and what Victor must do. Difficulty, ambiguity, a failing build or a long task is **not** a reason to stop. Test everything yourself with unit tests and GitHub Actions.

---

## 2. PROJECT BACKGROUND

**MotionSalt Upscaler** is Victor's free anime/video upscaler that runs on a user's free Google Colab T4 GPU. A user opens `notebooks/MotionSalt_Upscaler_App.ipynb`, runs one cell, which installs a few packages, fetches the repo's `backend/` code, starts a FastAPI server, opens a **Cloudflare quick tunnel** (`cloudflared tunnel --url http://127.0.0.1:<port>`, giving a random `https://xxxx.trycloudflare.com` address) and shows a connection card with a "Continue to App" button, a connection code (`MSU1.` + base64url JSON `url`, `token`, `id`) and a QR code. The Android app (`com.motionsalt.upscaler`) pairs with that address and then drives setup, previews, upscaling jobs, logs and downloads over the tunnel, often for tens of minutes while the GPU and CPU are fully busy.

**Repo:** `motionssalt/MotionSalt-Upscaler` (public, already exists; **continue in it**). Read first: `BUILD_STATE.json`, `docs/FINDINGS.md` (in full), `docs/TROUBLESHOOTING.md`, `docs/API.md`, `docs/ARCHITECTURE.md`. The legacy Gradio notebook (`MotionSalt_Upscaler.ipynb` at the repo root), root `proteus_core.py`, tag `legacy-v15.5` and the release `v15.5-weights` are **frozen: never touch them**.

---

## 3. EVIDENCE: WHAT VICTOR SAW AND WHAT THE CODE DOES

**Victor's report (his words, summarised):** since the last fix, the Colab session "keeps crashing when actively doing something". It never happened before that fix. His problem before was that the tunnel **failed to start**, not that it disconnected. He said: "If it's not broken then don't fix it", and asked for the live tunnel to be left as it was and only the start-up problems to be fixed.

**What the Android app showed (screenshot, in words):** a dark screen with a yellow warning triangle in a circle, the heading "Colab session ended", the text "Still can't reach Colab. Check that the cell is running, or pair a new session.", a large "Try to reconnect" button and two text actions "Open Colab" and "Pair a new session". That is what the app shows when the address it paired with stops answering.

**Root cause found by reading the code on `main` (verify it yourself, do not assume):**
- `backend/msu/tunnel.py` contains `TunnelKeeper`, created in `backend/msu/colab.py` and polled about once a second (`while not stop.wait(poll_every): if not keeper.poll()`).
- Every 30 seconds (`probe_every=30.0`) it calls `check_public(self.tunnel.url, timeout=10, ...)`, which requests `<public tunnel address>/api/v1/health` **through the public internet** with an 8-second request timeout and expects the server's own HTTP 401 answer.
- After **3 consecutive failed probes** (`fail_limit=3`) it declares the tunnel lost, **closes the working tunnel** (`self.tunnel.close()`) and **opens a brand-new tunnel**, which has a **different address**. The app is still paired with the old address, so it reports "Colab session ended".
- During a real job the machine is saturated (GPU/CPU/ffmpeg, large downloads going out through the same tunnel), so slow or timed-out health answers are normal and a few misses in a row are expected. The watchdog treats that as a dead tunnel and destroys a perfectly good session. Before the hardening round nothing watched the live tunnel, so it simply stayed up.

---

## 4. ENVIRONMENT AND CONSTRAINTS

- Victor works **only from an Android phone**; he cannot test. You cannot run Colab or a T4. Verify with unit tests, a fake `cloudflared`, a fake slow server, and real end-to-end tests on **GitHub Actions** (real `cloudflared`, real `uvicorn`, real tunnel).
- Free tier only. No paid services, no accounts, no Cloudflare credentials, no analytics.
- **Never break existing users.** The notebook fetches `backend/` from `main` on every run, so a bad push to `main` breaks everybody's Colab immediately. Work on a branch **`fix/live-tunnel-revert`**, tag the current `main` as `notebook-stable-<date>-2` **before** merging (for rollback), run all tests and the real tunnel tests on the branch, and merge to `main` only when green. Never force-push. If anything fails on `main` after the merge, roll back to the tag immediately.
- Touch only `notebooks/`, `backend/`, `docs/`, `.github/workflows/`, `scripts/`, `reports/`. **Never touch `app/`.** If another branch (for example `wip/ui`) still exists and is behind `main`, merge `main` into it afterwards without touching `app/`; never force-push.
- Keep **every start-up improvement** from the previous round: full redacted capture of `cloudflared` output and failure classification, binary integrity (download checks, pinned fallback version), the start-up strategy chain with backoff, the "address must answer our own 401 before we show success" check **at start-up only**, the no-input notebook form (no `ref`, no dropdown, no ngrok), never a Python traceback, failure cards with the real reason and "Copy diagnostics", the probe report, re-run safety (stopping stale server/tunnel processes **at cell start**), and the troubleshooting docs for start-up failures.

---

## 5. WHAT TO CHANGE (requirements)

### 5.1 The live phase must behave as it did before the hardening round
1. **Find the baseline.** The previous round tagged the old `main` as `notebook-stable-<date>` (run `git tag --list 'notebook-stable-*'`; if no such tag exists, use the last `main` commit before `0a9c5bd`/`1a42541`, for example `cf47b9a`). Read how the live phase worked there: after the tunnel opened, what ran, how the cell stayed alive, what the keep-alive did. Write a short "baseline live behaviour" note in `docs/FINDINGS.md`.
2. **Remove all active watchdog behaviour for a running tunnel.** After the connection card has been shown, the code must **never**: probe the public tunnel address, close the tunnel, reopen or replace the tunnel, change the address, restart the server, or restart the worker, no matter how slow the server is. Delete `TunnelKeeper`'s probing and reopen logic (or the whole class if nothing else uses it), the keeper loop in `colab.py`, the "reconnecting" card state and the related events and tests. Replace the loop with the plain baseline behaviour (keep the cell alive the same way the baseline did, together with the existing keep-alive thread).
3. **Allowed in the live phase, and only this:** one purely passive, read-only check that the `cloudflared` child process has exited (`proc.poll()`), which writes a single clear log/event line ("The tunnel process stopped; re-run the cell") and updates the card text if that can be done without side effects. It must never act on the tunnel, the server or the worker. If you doubt whether something is purely passive, leave it out.
4. **Audit everything else that runs after start-up success.** Compare `main` with the baseline (`git diff <baseline>..main -- backend notebooks`) and list every piece of code added by the hardening round that executes after the card is shown (background threads, periodic checks, process killers, state-directory cleanup, activity or heartbeat changes). Anything that can touch a running session (kill processes, close sockets, rewrite the address, block the event loop, add load) must be reverted to the baseline behaviour or removed. Start-up-only code stays. Record the audit result item by item in FINDINGS.
5. Keep the connection code, deep link, QR and API exactly compatible with the installed app. If a connection address ever changes, that is a new session: this task must make that impossible during a live session.

### 5.2 Docs and cards
- Remove claims about "automatic re-connect" or "the card shows the new code when the tunnel reconnects" from `docs/TROUBLESHOOTING.md`, the README and `docs/ARCHITECTURE.md`; replace with the honest statement that if the tunnel process ever stops, the user re-runs the cell and pairs again.
- Remove the unused "reconnecting" card state and its screenshots/assertions; keep every start-up and failure card.

---

## 6. VERIFICATION (you must do all of this yourself)

1. **Unit tests:** with a fake `cloudflared` that stays alive, and a **fake server whose health endpoint is slow, times out or returns 5xx for several minutes**, assert that after the card is shown the tunnel process is never closed or replaced, the address never changes, no request is made to the public address, and no tunnel-related process is started or killed. Add a test that fails if any live-phase code path calls tunnel close/reopen or a public probe (for example by making those functions raise when called after start-up).
2. **Soak test under load on Actions** (a workflow running only this repo's own server and tunnel module, with a timeout, secrets never printed): download the real `cloudflared`, start the real backend with the fake engine, open a real tunnel, then for about **10 to 15 minutes** run a CPU-heavy load on the runner (for example parallel busy loops and an ffmpeg/synthetic encode) while a client keeps using the tunnel address (health calls with the token, a log WebSocket, a Range download of a large generated file). Assert that the **tunnel address and the `cloudflared` process id never change** and that the client calls keep working or at worst recover on their own. Save the result to `reports/<run-id>.md`. A runner is not Colab: a pass is necessary but not sufficient, so rely on the code audit and the removal of all live-phase intervention.
3. **Start-up regression:** every start-up test from the previous round still passes (failure classification, strategy chain, binary integrity, no-input notebook, cards at 390 px width in light and dark, notebook end-to-end with the tunnel mocked, connection-code test vectors), and the real start-up smoke test still passes on the branch and again on `main` after the merge.
4. **Compatibility:** the app's pairing parser test vectors and `docs/API.md` are unchanged.

Do not claim a fix works unless a test proves it. Where only real Colab can prove it, say so plainly in the final report.

---

## 7. WORK QUEUE

**Two rules, in plain words:**
1. **Finish each item completely before starting the next.** Never start item N+1 while item N is half done and never hop between unrelated items. Related items that touch the same files may be done together, but each is verified individually.
2. **No skimming.** Every item gets full, proper work: understand it, implement it thoroughly, verify it against its acceptance criteria, fix what turns up, then mark it `done`. Late items get the same depth as the first.

Only mark an item `done` after it is verified; write in `notes` what changed and how it was checked. Only a truly blocked item is `blocked`, with the exact reason, then skipped and reported.

- **R0. Preparation and audit.** Add a section `revert_live_tunnel` with its own `queue` to BUILD_STATE.json (do not replace earlier sections), create the branch `fix/live-tunnel-revert`, tag current `main` as `notebook-stable-<date>-2`, copy this prompt to `docs/LIVE_TUNNEL_REVERT_PROMPT.md` (redact the PAT line), find the baseline, and do the full live-phase audit of 5.1 item 4 (written in FINDINGS). **Done when:** state, tag, branch, baseline note and the audit list are pushed.
- **R1. Remove the live intervention.** Implement 5.1 items 2, 3 and 5 and any reverts the audit demands. **Done when:** no live-phase code probes, closes, reopens or replaces anything, and the cell stays alive as in the baseline.
- **R2. Tests.** Unit tests, slow-server tests and the guard test of section 6 items 1 and 3. **Done when:** they pass in Actions, including the full start-up suite.
- **R3. Soak test on Actions.** Section 6 item 2. **Done when:** the real tunnel survives the 10 to 15 minute loaded run with an unchanged address and process, and the report is committed.
- **R4. Docs and cards.** Section 5.2. **Done when:** docs and card assertions match the new behaviour and there is no dead reconnect code.
- **R5. Merge and verify on `main`.** Merge into `main`, re-run the start-up smoke test and the guard tests on `main`, merge `main` into any other live branch without touching `app/`, confirm the app's parser tests pass. If anything fails on `main`, roll back to the tag at once and fix on the branch. **Done when:** `main` is green and BUILD_STATE `revert_live_tunnel` is `complete`.

---

## 8. STATE, RESUME PROTOCOL AND FINDINGS LOG

**BUILD_STATE.json:** keep the existing sections and add `revert_live_tunnel` with the queue R0-R5 (fields: `id`, `title`, `status` = `pending | in_progress | done | blocked`, `notes`), plus `decisions`, `known_issues`, `next_steps`, `last_updated`, `last_session_note`. Update after every meaningful step and commit it with the code. **On start: read BUILD_STATE.json first, then `docs/FINDINGS.md` in full, then continue from the first `revert_live_tunnel` item not marked done.** Never redo finished work.

**docs/FINDINGS.md (append-only, timestamped):** the **moment** you learn or decide anything, add an entry, then commit and push. Log discoveries, **dead ends and failures** (what you tried, the exact error, why it failed), decisions and assumptions with reasons, open questions marked unconfirmed, and exact values that are expensive to find again (workflow run ids and what they showed, the baseline commit, the audit table). Before a risky or long step, push one line saying what you are about to do; push the result afterwards. Never delete or rewrite old findings; a wrong finding gets a new entry saying so. Self-check: "If I died right now, would the next AI have to rediscover anything I know? If yes, write it down and push before doing anything else."

**Commit and push discipline:** push is not optional and not "at the end". Commit and push after every file finished and every finding logged, and never go more than about 10 minutes of work without a push. An unpushed commit does not exist. A failed push is fixed (pull/rebase, retry) and its cause logged before anything else. Unfinished work is pushed on `fix/live-tunnel-revert` (never on `main` until R5). Meaningful commit messages. Never dispatch two Actions runs that write to the same log or report file at the same time.

---

## 9. WHEN YOU ARE STUCK

**1. If you cannot do something in your own sandbox, do it on GitHub Actions.** Typical triggers: blocked network or blocked sites, a missing tool, wrong OS/CPU, long or heavy runs such as the soak test. Instead of giving up or asking Victor, commit a workflow and a script to the repo, trigger it (`workflow_dispatch` through the REST API with the PAT), poll the run, read the logs and artifacts, and write a short result summary into the repo (for example `reports/<run-id>.md`) so the next session sees it. Rules: the workflow runs only **this repo's own build, test or data-fetch scripts for this project**, never a generic remote shell or command relay and never unrelated work (stay within GitHub's Actions terms; the soak test is a time-limited test of this project's own server and tunnel module only); pin tool versions, set a timeout, no pointless loops; secrets only as Actions secrets, never printed; runs like these never create Releases or tags unless the task says so; log in FINDINGS what you moved to Actions and why, plus the command that worked.

**2. If you cannot reach GitHub through your normal method, use the terminal method.** If your host's GitHub connector fails (auth error, tool missing, rate limit, cannot push), switch in this order and stop at the first that works: `git` over HTTPS in the shell with the PAT given through an environment variable and a credential helper or `GIT_ASKPASS` (or a one-off `http.extraheader`), **never** written into the remote URL, git config or any file; the `gh` CLI with `GH_TOKEN` set from the PAT; plain `curl` to the GitHub REST API (contents API for small files, git data API for larger commits, releases API for assets, actions API to trigger and read runs). First check access with a harmless read (`GET /repos/motionssalt/MotionSalt-Upscaler`) and log the status code. On 401/403/404 report the exact status and which permission seems missing (Contents, Workflows, Actions, Secrets, Metadata) and keep doing work that does not need GitHub. Write the working method into `docs/FINDINGS.md`. If the network blocks github.com completely, stop and report instead of hunting for proxies or mirrors.

---

## 10. OUT OF SCOPE
- Anything under `app/`, the app's UI, the connection code format, the deep link scheme, the API contract, releases and APKs.
- Any new "smart" behaviour for the live tunnel (watchdogs, auto-reconnect, address rotation). The live tunnel is to be left alone.
- Removing or weakening any start-up fix (see section 4).
- The upscaling engine, the model, the legacy notebook, root `proteus_core.py`, tag `legacy-v15.5`, release `v15.5-weights`.
- Paid services, accounts, Cloudflare credentials or named tunnels, ngrok, analytics, and any user-editable field in the notebook form.

---

## 11. DEFINITION OF DONE AND FINAL REPORT
Done when every queue item is `done` (or `blocked` with an exact reason), all tests pass on `main`, the start-up smoke test still passes, the guard test proves no live-phase code can probe, close or replace a running tunnel, the soak test shows an unchanged address and `cloudflared` process under load, the docs match, and BUILD_STATE `revert_live_tunnel` is `complete`.

Finish with a **short report** (a few lines): what was removed or reverted from the live phase; the result of the audit (what else after start-up was changed and what you did about it); the soak test result; confirmation that every start-up fix is intact; and anything blocked. Do not recap every step.
