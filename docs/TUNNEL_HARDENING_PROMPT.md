# FIX AND HARDEN PROMPT: MotionSalt Upscaler Colab connection (tunnel, notebook form, error handling)

You are a stateless AI builder with full autonomy. Everything you need is in this document and in the GitHub repository named below. You have no memory of earlier sessions. Continuity lives in the repo (`BUILD_STATE.json`, `docs/FINDINGS.md`). Read this whole document once, then start.

**This is a fix-and-harden round for the Colab side only** (the notebook, the `backend/` package and the tunnel). The Android app must NOT need an update: do not change anything under `app/`, and do not change the connection code format or the API contract.

---

## STEP 0: CREDENTIALS (read first)

```
GITHUB_PAT   = <redacted>
GITHUB_OWNER = motionssalt
```

- Nothing in this task deploys to Cloudflare Workers/Pages/D1, so there are deliberately **no Cloudflare credentials**. (The Colab backend uses a free anonymous Cloudflare "quick tunnel" via the `cloudflared` binary, which needs no account or token.)
- Use `GITHUB_PAT` to push to the repo, create branches, and read and trigger Actions runs. Never commit a secret, keystore, token or personal data (the repo is **public**). Never write secret values into `BUILD_STATE.json`, docs, logs, diagnostics or workflow output (names only).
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
- Never add features to it, never use it to preview or mock the work, and never add other files whose only purpose is previewing. The only deliverables are commits in the repository (and a Release only if this task says so). Spend all your effort on the task itself. (The Colab connect card is the real product of this task and is not the host front-end.)
- If a host default conflicts with this rule, this rule wins, but never leave the host without a front-end.

---

## 1. ROLE, AUTONOMY AND "VICTOR IS AWAY" RULE

You are the sole engineer. **Victor will NOT be around to check on you and will NOT help you test.** Nobody will answer questions while you work, so do not stop to ask him anything. Finish the whole job from start to end without pausing. Do not ask for confirmation, clarification or choices, and do not end your turn with "should I continue?" or "which do you prefer?". Whenever you are unsure, use your own best judgment, pick the most sensible option, keep going, and record the decision and your reason in `BUILD_STATE.json` (`decisions`) and `docs/FINDINGS.md`.

You may stop only if you are **physically unable to continue** (for example a required credential is missing and nothing else can be done, or GitHub cannot be reached by any method). Before stopping, do every piece of work that does not depend on the blocker, record the exact blocker in BUILD_STATE.json, push it, and send one short message saying what is blocked and what Victor must do. Difficulty, ambiguity, a failing build or a long task is **not** a reason to stop.

Because nobody will test for you, **you must verify everything yourself** with unit tests, a fake `cloudflared`, and real end-to-end smoke tests on GitHub Actions (section 6). Where only a real Colab can confirm something, build a self-diagnostic into the notebook (section 5) so that Victor's very next normal run produces the evidence, but do not wait for it.

---

## 2. PROJECT BACKGROUND

**MotionSalt Upscaler** is Victor's free anime/video upscaler that runs on a user's free Google Colab T4 GPU. A user opens `notebooks/MotionSalt_Upscaler_App.ipynb` in Colab, runs one small cell, and the cell (1) installs a few packages, (2) downloads the repo's `backend/` code, (3) starts a FastAPI server, (4) opens a **Cloudflare quick tunnel** (`cloudflared tunnel --url http://127.0.0.1:<port>`, giving a random `https://xxxx.trycloudflare.com` address), and (5) shows a **connection card** with a "Continue to App" button, a connection code (`MSU1.` + base64url JSON with `url`, `token`, `id`) and a QR code. The Android app (package `com.motionsalt.upscaler`) then pairs and drives everything. It is a MOTIONSALT project (Victor is a solo developer who works only from an Android phone). It will be shared publicly, so the connect step must be **robust, self-explaining and beginner-proof**.

**Repo:** `motionssalt/MotionSalt-Upscaler` (public, already exists; **continue in it**). Read first: `BUILD_STATE.json`, `docs/FINDINGS.md` (in full), `docs/API.md`, `docs/ARCHITECTURE.md`, `docs/DECISIONS.md`. The legacy Gradio notebook (`MotionSalt_Upscaler.ipynb` at the repo root), root `proteus_core.py`, tag `legacy-v15.5` and the release `v15.5-weights` are **frozen: never touch them**.

---

## 3. WHAT VICTOR SAW (evidence from three phone screenshots, in words)

You cannot see the chat screenshots, so here they are:

**Screenshot 1: Colab in Chrome on Android, dark theme, a T4 runtime, cell finished in 21 s.**
The form shows `ref = main` and `tunnel_provider = cloudflare`. The redesigned connection card shows the title "Could not connect" and a red box with "The secure tunnel did not open.", then "Retry: Re-run this cell." and a collapsed "Show details" button. Under the card the cell printed four lines:
`Tunnel attempt 1/4 failed: Cloudflare did not announce a quick tunnel URL (exited with code 1 ...` (cut off at the screen edge), repeated as attempts 2/4, 3/4 and 4/4. So `cloudflared` started, never announced a public address, and exited with code 1 every time. **The real error text is hidden from the user and was cut off**, so the actual cause is unknown. Likely candidates (verify, do not assume): Cloudflare's quick-tunnel service refusing or rate-limiting that Colab machine (HTTP 429 or error 1015 style responses), outbound UDP/QUIC being blocked (the default `--protocol auto` tries QUIC first), a stale or corrupted downloaded binary, IPv6 problems, or a temporary Cloudflare outage.

**Screenshot 2: the cell's code view (another phone, another day).**
Shows the cell source: `ref = ""  #@param {type:"string"}` (the `ref` form field is **empty** by default in that version, displayed with the placeholder "Insert text here") and `tunnel_provider = "cloudflare" #@param [...]`. The function `start_motionsalt(ref, tunnel_provider)` imports `concurrent.futures, getpass, io, ...` and `IPython.display HTML, display`; defines `show(card)` and `bootstrap(stage, failed=False)` (renders the status card, "Could not connect" if failed, with a hint "Retry: re-run this cell."); warns about no GPU via `nvidia-smi`; **validates `ref` with a regex** (`[A-Za-z0-9._/-]{1,150}` and no `..`) and raises `ValueError("Use a valid GitHub tag, branch or commit SHA for ref.")`; asks for an ngrok token with `getpass.getpass("ngrok auth token: ")` only when the provider is ngrok; downloads the backend zip from `https://codeload.github.com/...`, extracting entries into a temp dir (`get_backend`); pre-downloads the `cloudflared` binary from GitHub releases in a thread (`get_tunnel`, arch map `x86_64: amd64`, `.part` file then replace, `chmod 0o700`); installs `fastapi>=0.115`, `uvicorn` etc. with `uv pip install` (fallback pip); then imports `from msu.colab import run` and calls `run(binary, ngrok_token=token, ...)`; finally removes the temp dir from `sys.path`.

**Screenshot 3: another user's run.**
The `ref` field contains **a video file path** (`/content/New project 159 (2) (interpolated by Trufal Fps Booster).mp4`) because the user did not understand the box. The card shows "Starting MotionSalt, Installing API dependencies and fetching backend · 0.0s, Keep this cell running." and the cell crashed with a raw red Python traceback: `ValueError: Use a valid GitHub tag, branch or commit SHA for ref.` A normal user must never see a traceback.

**Conclusions Victor drew:** (1) the tunnel step needs to be far more reliable, and when it fails the card must tell the user the real reason and what to do; (2) the form must take **no input at all**: no `ref` box, no provider dropdown, no ngrok token prompt, only read-only information, so beginners cannot break anything; (3) none of this may require an app update.

---

## 4. ENVIRONMENT AND CONSTRAINTS

- Victor works **only from an Android phone**. He cannot run commands or test. You cannot run Colab or a T4 yourself. Your verification tools are: unit tests with a **fake `cloudflared`** script, and **GitHub Actions** (real network, a real `cloudflared` binary, real `uvicorn` server, real tunnel smoke test, headless Chromium for card rendering).
- Free tier only. No paid services, no accounts, no Cloudflare credentials, no analytics, nothing sent anywhere except the tunnel provider the user is already connecting through.
- **Never break existing users.** The notebook fetches `backend/` from `main` on every run, so a bad push to `main` breaks everybody's Colab immediately. Therefore: develop on a branch **`fix/tunnel`**, test on Actions, tag the last known good `main` as `notebook-stable-<date>` **before** merging (for rollback), and merge to `main` only when everything is green. Never force-push.
- **Concurrent work warning:** another AI session may be rebuilding the Android UI on the branch `wip/ui` (and the redesigned connection card may live there, not on `main`). Check which branch actually contains what (`git log`, `git diff`) and **base your work on what `main` really fetches and runs**. Touch only `notebooks/`, `backend/`, `docs/`, `.github/workflows/` files for this task, and never `app/`. After merging to `main`, also merge `main` into `wip/ui` (or cherry-pick) so the UI branch does not lose these fixes; if that produces conflicts in files owned by the UI work, resolve them by keeping both sides' intent, and log it. Never force-push either branch.
- Colab specifics to design for: `/content` is writable, `nvidia-smi` exists on GPU runtimes, `ssh` and `curl` exist, Python version varies, a re-run of the cell happens often (previous server/tunnel processes may still be alive), output is a sandboxed iframe on a phone-width browser, and users are often beginners.

---

## 5. WHAT TO BUILD (requirements)

### 5.1 Tunnel reliability (the core problem)
1. **Diagnose first.** Before changing behaviour, make the tunnel module capture the **complete stdout/stderr of `cloudflared`** (bounded, with secrets and the session token redacted) and classify failures: `rate_limited`, `network_blocked` (DNS/HTTPS to Cloudflare unreachable), `udp_quic_blocked`, `binary_invalid` (download corrupt, HTML instead of a binary, wrong arch, not executable), `no_url_timeout`, `url_unreachable`, `unknown`. Research the real failure messages of `cloudflared tunnel --url` (official Cloudflare docs and the cloudflared repo) and write them in `docs/FINDINGS.md`.
2. **Binary integrity:** download from the official GitHub releases (try `latest/download` and then a **pinned known-good version** URL as fallback), verify it is an ELF executable and that `cloudflared --version` runs, retry with backoff, and re-download if corrupt. Reuse a good cached binary on re-runs. Choose the architecture from `platform.machine()`.
3. **Connection strategy chain** (account-free, in this order, each with a bounded timeout and exponential backoff with jitter): cloudflared with `--protocol http2` and `--edge-ip-version 4`; cloudflared with `--protocol quic`; then at least one **additional account-free fallback provider** that works from a Colab machine (research candidates such as SSH-based tunnel services reachable with the `ssh` already on Colab; **verify each one really works in Actions before including it, check its current terms and limits, and include only those that pass**; record rejected ones and why in FINDINGS). **There is no user-facing provider choice**: the whole chain runs automatically in the best order. **ngrok is not used at all**: remove every ngrok code path, token prompt and `getpass` call from the notebook and the backend. The card must say which provider was used.
4. **Reachability verification before showing success:** after an address is announced, poll `GET <url>/api/v1/health` (no token; expect HTTP 401 from the app's auth, which proves the tunnel reaches the server) until it answers or a ~60 s limit passes, because a freshly announced quick-tunnel address can take time to resolve. Treat "announced but unreachable" as a failure of that attempt and move down the chain.
5. **Resilience while running:** a watchdog that detects the tunnel process dying and automatically re-opens it (new address, new connection code shown in the same card, with a clear "reconnected, scan or paste the new code" notice) instead of leaving the user with a dead link. Log every tunnel event to the backend event bus.
6. **Re-run safety:** on cell re-run, cleanly stop earlier server/tunnel processes, pick a free port, and never leave zombie processes or port conflicts.

### 5.2 Notebook form and startup hardening
1. **The form has NO input fields and NO dropdowns.** Remove both `ref` and `tunnel_provider` (and anything similar) so beginners cannot change or break anything. Show **read-only information instead**, as `#@markdown` text above the play button: what the cell does, "press play and wait about 30 seconds, then tap Continue to App", "Backend version: latest (main)", and a one-line hint that Colab must use a GPU runtime. The backend ref is an internal constant (default `"main"`) that developers can override only by editing the code or an environment variable (for example `MSU_REF`); if that value is empty or invalid, fall back to `main` silently, and never raise a `ValueError` or print a traceback.
2. **No raw Python tracebacks, ever.** Wrap the whole start function; every failure becomes a card with plain language: what happened, the likely reason, and numbered steps to fix it, plus an expandable "Show details" with the technical text and a **"Copy diagnostics" button** (redacted: no token, no connection code).
3. Make each startup stage time-bounded and retried: package install (use `uv` with a `pip` fallback), backend download (try `codeload.github.com` with the ref, fall back to the other GitHub archive endpoints, handle GitHub rate limiting, verify the archive and that `msu` imports), GPU check (warn clearly but continue on CPU).
4. **Never ask the user for any input** (no `getpass`, no prompts, no tokens) and never block waiting for input.
5. Keep the cold start fast (the original target is under about 30 seconds on a fresh runtime when Cloudflare cooperates) and keep the connection code format, the deep link (`motionsalt-upscaler://connect?code=...`), the QR, the copy button and the `intent://` fallback **exactly compatible with the installed app**.
6. **Built-in self-diagnostic on failure:** when every provider fails, the card shows a short probe report (DNS lookup and HTTPS reachability to the Cloudflare quick-tunnel API and to GitHub, whether UDP egress works, public IP family, binary version, the classified failure for each attempt, the last lines of tunnel output). This is how Victor's next real run will give you evidence without anyone testing by hand.
7. The error and status card keeps the current visual design (dark/light aware, 390 px phone width, no horizontal overflow, readable contrast, accessible live region), and every state has a card: starting (with stage steps), tunnel connecting (shows the current attempt and provider), connected, reconnecting, failed (with the real reason and next steps).

### 5.3 Docs
Add `docs/TROUBLESHOOTING.md` and a README section "If the Colab connection fails" with a short table: tunnel did not open, address announced but app cannot connect, no GPU, session ended, app deep link blocked (use the code). Describe what the card now shows and what each message means.

---

## 6. VERIFICATION (you must do all of this yourself)

1. **Unit tests** (pytest, run in Actions): a **fake `cloudflared`** executable that emits scripted scenarios: success with an announced URL; exit code 1 with a rate-limit message; exit code 1 with a network error; no URL until timeout; URL announced but the health probe fails; process dies mid-session. Assert the classification, the provider fallback order, the retry/backoff bounds, that diagnostics contain no token or connection code, that an invalid or empty `ref` falls back to `main` without raising, and that the connection code encode/decode format is unchanged (reuse the existing test vectors).
2. **Real smoke test on Actions** (a workflow that runs only this repo's own server and tunnel module, with a timeout of a few minutes, never printing secrets): download the real `cloudflared`, start the real backend server with the fake engine, open a real quick tunnel with the strategy chain, call `/api/v1/health` through the public URL (expect 401 without a token, 200 with it), open the log WebSocket through the tunnel and receive a heartbeat, then shut everything down. Run each fallback provider the same way. Save a short result report to `reports/<run-id>.md` and log in FINDINGS what each provider did on the runner. Note that a GitHub runner is not Colab: treat a pass as necessary but not sufficient, and rely on the in-card diagnostics for the Colab-specific evidence.
3. **Card rendering test:** render every card state (starting, connecting, connected, reconnecting, failed with details, backend-fallback note, shown only if the developer override was invalid) in headless Chromium at 390 px width in light and dark, assert no horizontal overflow and a visible primary button, and commit the screenshots to `docs/ui/colab/`.
4. **Notebook test:** the notebook JSON is valid, the cell executes in an Actions job with the tunnel and network mocked, and a run with the internal ref constant set to empty or to nonsense (like a file path), or `MSU_REF` set to junk, completes normally. Assert on the notebook JSON that the cell contains **no `#@param` fields at all** (no inputs, no dropdowns) and no `getpass` or ngrok reference.
5. **Compatibility test:** the app's existing pairing parser test vectors still pass unchanged; `docs/API.md` is untouched or only extended backward-compatibly.

Do not claim a fix works unless a test proves it. Where a test cannot prove it (real Colab network), say so plainly in the final report.

---

## 7. WORK QUEUE

**Two rules, in plain words:**
1. **Finish each item completely before starting the next.** Never start item N+1 while item N is half done and never hop between unrelated items. Related items that touch the same files may be done together, but each is verified individually.
2. **No skimming.** Every item gets full, proper work: understand it, implement it thoroughly, verify it against its acceptance criteria, fix what turns up, then mark it `done`. Late items get the same depth as the first.

Only mark an item `done` after it is verified; write in `notes` what changed and how it was checked. Only a truly blocked item is `blocked`, with the exact reason, then skipped and reported.

- **T0. Preparation.** Add a section `fix_round_tunnel` with its own `queue` to BUILD_STATE.json (do not replace earlier sections), create the branch `fix/tunnel`, tag the current `main` as `notebook-stable-<date>`, copy this prompt to `docs/TUNNEL_HARDENING_PROMPT.md` (redact the PAT line), read the notebook and the `msu` package and the tunnel module, and log in FINDINGS which branch holds the current card and tunnel code. **Done when:** state, tag, branch and findings are pushed.
- **T1. Diagnosis and research.** Build the fake `cloudflared`, add full redacted capture and the failure classifier, research real cloudflared error behaviour and account-free fallback providers (with sources). **Done when:** classification tests pass and FINDINGS lists the researched failure modes and provider candidates with sources.
- **T2. Binary integrity and the strategy chain.** Implement 5.1 items 2, 3, 4 with backoff. **Done when:** unit tests cover every fake scenario and the chain order, and the real Actions smoke test passes for every included provider (or the failures are logged and the provider is excluded).
- **T3. Watchdog and re-run safety.** Implement 5.1 items 5 and 6. **Done when:** tests show automatic re-open after the tunnel dies, a clean restart on cell re-run, and no leftover processes.
- **T4. Notebook hardening and the cards.** Implement 5.2 (no form inputs or dropdowns, no ngrok, read-only info text instead, never a traceback, time-bounded stages, failure cards with real reasons, Copy diagnostics, probe report, all card states). **Done when:** the notebook test and the card rendering tests pass and screenshots are committed.
- **T5. Docs.** Section 5.3. **Done when:** `docs/TROUBLESHOOTING.md` and the README section exist.
- **T6. Merge and verify on `main`.** Run the full suite and the smoke test on `fix/tunnel`, merge into `main`, re-run the smoke test on `main`, merge `main` into `wip/ui` (or cherry-pick) without touching `app/`, and confirm the app's parser tests still pass. If anything fails on `main`, roll back to the `notebook-stable-<date>` tag immediately and fix on the branch. **Done when:** `main` is green, the notebook opens from `main` and starts the backend in the Actions run, and BUILD_STATE `fix_round_tunnel` is `complete`.

---

## 8. STATE, RESUME PROTOCOL AND FINDINGS LOG

**BUILD_STATE.json:** keep the existing sections and add `fix_round_tunnel` with the queue T0-T6 (fields: `id`, `title`, `status` = `pending | in_progress | done | blocked`, `notes`), plus `decisions`, `known_issues`, `next_steps`, `last_updated`, `last_session_note`. Update after every meaningful step and commit it with the code. **On start: read BUILD_STATE.json first, then `docs/FINDINGS.md` in full, then continue from the first `fix_round_tunnel` item not marked done.** Never redo finished work.

**docs/FINDINGS.md (append-only, timestamped):** the **moment** you learn or decide anything, add an entry, then commit and push. Log discoveries, **dead ends and failures** (what you tried, the exact error, why it failed, what to avoid), decisions and assumptions with reasons, open questions marked unconfirmed, and exact values that are expensive to find again (URLs, hashes, workflow run ids and what they showed, the exact cloudflared messages you observed). Before a risky or long step, push one line saying what you are about to do; push the result afterwards. Never delete or rewrite old findings; a wrong finding gets a new entry saying so. Self-check: "If I died right now, would the next AI have to rediscover anything I know? If yes, write it down and push before doing anything else."

**Commit and push discipline:** push is not optional and not "at the end". Commit and push after every file finished and every finding logged, and never go more than about 10 minutes of work without a push. An unpushed commit does not exist. A failed push is fixed (pull/rebase, retry) and its cause logged before anything else. Unfinished work is pushed anyway, on the `fix/tunnel` branch (never on `main` until T6). Meaningful commit messages. Never dispatch two Actions runs that write to the same log or report file at the same time.

---

## 9. WHEN YOU ARE STUCK

**1. If you cannot do something in your own sandbox, do it on GitHub Actions.** Typical triggers: blocked network or blocked sites (for example fetching Cloudflare documentation or testing a tunnel), a missing tool, wrong OS/CPU, headless-browser rendering. Instead of giving up or asking Victor, commit a workflow and a script to the repo, trigger it (`workflow_dispatch` through the REST API with the PAT), poll the run, read the logs and artifacts, and write a short result summary into the repo (for example `reports/<run-id>.md`) so the next session sees it. Rules: the workflow runs only **this repo's own build, test, render or data-fetch scripts for this project**, never a generic remote shell or command relay and never unrelated work (stay within GitHub's Actions terms; the tunnel smoke test is a short-lived test of this project's own server only); pin tool versions, set a timeout, no pointless loops; secrets only as Actions secrets, never printed; runs like these never create Releases or tags unless the task says so; log in FINDINGS what you moved to Actions and why, plus the command that worked.

**2. If you cannot reach GitHub through your normal method, use the terminal method.** If your host's GitHub connector fails (auth error, tool missing, rate limit, cannot push), switch in this order and stop at the first that works: `git` over HTTPS in the shell with the PAT given through an environment variable and a credential helper or `GIT_ASKPASS` (or a one-off `http.extraheader`), **never** written into the remote URL, git config or any file; the `gh` CLI with `GH_TOKEN` set from the PAT; plain `curl` to the GitHub REST API (contents API for small files, git data API for larger commits, releases API for assets, actions API to trigger and read runs). First check access with a harmless read (`GET /repos/motionssalt/MotionSalt-Upscaler`) and log the status code. On 401/403/404 report the exact status and which permission seems missing (Contents, Workflows, Actions, Secrets, Metadata) and keep doing work that does not need GitHub. Write the working method into `docs/FINDINGS.md`. If the network blocks github.com completely, stop and report instead of hunting for proxies or mirrors.

---

## 10. OUT OF SCOPE
- Anything under `app/` (the Android app), the app's UI, the Android release process, the API contract, the connection code format, the deep link scheme.
- The upscaling engine, the model, the legacy notebook, root `proteus_core.py`, tag `legacy-v15.5`, release `v15.5-weights`.
- Paid services, accounts, Cloudflare credentials or named tunnels, analytics, **ngrok in any form** (remove it entirely), and **any user-editable field or dropdown in the notebook form**.
- Video upload (it does not exist and must not be added).
- New Releases or APKs (this round changes only the Colab side).

---

## 11. DEFINITION OF DONE AND FINAL REPORT
Done when every queue item is `done` (or `blocked` with an exact reason), all tests and the Actions smoke tests are green on `main`, the notebook starts from `main` and never shows a traceback, and has no input fields, no dropdowns and no ngrok, the failure card shows the real reason with a Copy diagnostics button, the strategy chain and watchdog work, docs are written, `main` was also merged into `wip/ui` without touching `app/`, and BUILD_STATE `fix_round_tunnel` is `complete`.

Finish with a **short report** (a few lines): what was fixed; which tunnel providers passed the real smoke test and which were rejected; the root cause of the Cloudflare failure if you could determine it (or the exact evidence that is still missing and that the in-card diagnostics will collect on Victor's next real run); and anything blocked. Do not recap every step.
