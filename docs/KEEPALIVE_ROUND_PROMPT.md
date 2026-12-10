# FIX ROUND: MotionSalt Upscaler: keep the Colab session alive, one-second diagnostics on the phone, completion notifications, preview slider fix, connection-health indicator

You are a stateless AI builder with full autonomy. Everything you need is here and in the GitHub repository. You have no memory of earlier sessions; continuity lives in the repo (`BUILD_STATE.json`, `docs/FINDINGS.md`). Read this whole document once, then start.

---

## STEP 0: CREDENTIALS (read first)

```
GITHUB_PAT = [REDACTED]
CLOUDFLARE_API_TOKEN  = [REDACTED]
CLOUDFLARE_ACCOUNT_ID = 
[REDACTED]
```

- Use GITHUB_PAT for the repo `motionssalt/MotionSalt-Upscaler` only (push, branches, tags, releases, Actions). The Cloudflare values are used only if you must change and redeploy the existing `msu-rendezvous` Worker; if nothing in the Worker changes, do not deploy.
- Store secrets only as GitHub Actions secrets (names: `CLOUDFLARE_API_TOKEN`, `CLOUDFLARE_ACCOUNT_ID`, plus the existing signing secrets). The repo is **public**: never commit a secret, keystore, token or personal data, and never write secret values into BUILD_STATE.json, docs, logs or workflow output (names only).
- Victor owns these tokens and explicitly authorizes this use; pasting them here was deliberate. Send them only to GitHub and Cloudflare.
- If a value is still a placeholder, do all work that does not need it first. Ask Victor only if the work genuinely cannot continue.

---

## HARD RULE: NO APPLET WORK. USE THE PREBUILT HOST FRONT-END FROM THE REPO

This whole task happens in the GitHub repository. Some host environments (Google AI Studio in particular) insist on a runnable web front-end and time out or crash after about 12 to 13 minutes if none exists. Victor never looks at that front-end (he installs APKs from GitHub Releases), so you must never spend effort designing one.
- The front-end lives in the repo folder `host-frontend/` (entry file `host-frontend/index.html`).
- Only if your host requires a front-end (for example Google AI Studio): as your very first step after reading BUILD_STATE.json, check whether `host-frontend/` exists. If it exists, pull it and use it exactly as it is. Do not redesign, extend or improve it.
- If it does not exist, create this minimal placeholder in seconds, commit it to `host-frontend/index.html` immediately, and use it:

```html
<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>MotionSalt Upscaler Build</title></head><body style="font-family:sans-serif;padding:24px"><h1>Build in progress</h1><p>Work happens in the GitHub repository. Releases are on the repo's Releases page.</p></body></html>
```

- Hosts that do not require a front-end: do nothing here. Never add features to it, never use it to preview the work. The only deliverables are repo commits and GitHub Releases. If a host default conflicts with this rule, this rule wins, but never leave the host without a front-end.

---

## 1. ROLE, AUTONOMY AND "VICTOR IS AWAY" RULE

You are the sole engineer. **Victor will NOT be around and will NOT help you test.** Never stop to ask him anything, never ask for confirmation or choices, never end your turn with "should I continue?". When unsure, use your best judgment, pick the most sensible option, keep going, and record the decision and reason in `BUILD_STATE.json` (`decisions`) and `docs/FINDINGS.md`. You may stop only if **physically unable to continue** (for example GitHub is unreachable by every method). Before stopping, finish all work not depending on the blocker, record the exact blocker, push, and send one short message. Difficulty, ambiguity or a failing build is not a reason to stop. Test everything yourself with unit tests, JVM UI tests and GitHub Actions.

---

## 2. PROJECT BACKGROUND

**MotionSalt Upscaler** is Victor's free anime/video upscaler (brand MOTIONSALT), also used by other people. Users open `notebooks/MotionSalt_Upscaler_App.ipynb` in free Google Colab (T4) and run one cell. It starts a FastAPI backend (`backend/msu`), opens a Cloudflare quick tunnel and shows a connection card (code `MSU1.` + base64url JSON, deep link `motionsalt-upscaler://connect?code=...`, QR). The Android app (`com.motionsalt.upscaler`) pairs and then drives setup, previews, upscale jobs, logs and downloads over the tunnel.

**Repo:** `motionssalt/MotionSalt-Upscaler` (public, exists; continue in it). Read first: `BUILD_STATE.json` (all sections, including any `tunnel_survival` section), `docs/FINDINGS.md` in full, `docs/API.md`, `docs/ARCHITECTURE.md`, `docs/TROUBLESHOOTING.md`, and any earlier prompt copies in `docs/`. Legacy Gradio notebook, root `proteus_core.py`, tag `legacy-v15.5` and release `v15.5-weights` are **frozen, never touch**.

---

## 3. EVIDENCE: WHAT VICTOR TESTED AND WHAT IT PROVES

History: the quick tunnel itself was stable once open. A live watchdog that probed and replaced the tunnel broke sessions and was removed. Sessions kept dying afterwards.

Victor then tested on his phone (Chrome, Colab free tier) and found the pattern:
1. **Run 1:** he started the notebook, setup finished fine (ffmpeg, weights, engine check), then he did nothing and left the Colab tab in the background. About 15 minutes after start the session was gone. The last diagnostics snapshot (uptime 909 s) showed a perfectly healthy idle machine: busy=false, RAM 1.2 of 13 GB, GPU 0 of 15 GB, load 0.19, tunnel alive via Cloudflare HTTP/2 with 0 restarts, oom=false, no exception. No goodbye was recorded, which fits a hard kill or the runtime being reclaimed.
2. **Run 2:** a real upscale job started, and the session disconnected during the job (Colab tab not in the foreground).
3. **Run 3:** he kept the **Colab tab open and in the foreground**. Setup finished, it sat idle for many minutes without dropping, and the **upscale job completed successfully**.

**What this means (read carefully; Victor rejected the simple reading):**
- Victor's firm requirement: **the session must stay alive with the browser closed or backgrounded, while idle and while heavy work runs.** The whole point of the app is that users do NOT keep a Colab tab open. Do NOT solve this by telling users to keep the tab open, and do not put "keep the tab open" advice in the notebook, app or docs as the fix.
- **An earlier version of this project did survive with the browser closed**, including during setup and jobs (the original quick-tunnel notebook, before the start-up hardening round and later additions). So something in the current notebook/backend regressed this. Finding that regression is the core task.
- Victor's own observation: failures happen when something heavy runs (setup, jobs) and also when idle. His theory: heavy work starves whatever keeps the session alive, so the fix is a **higher-priority keep-alive that runs no matter how heavy the work is.** Run 3 (job finished with the tab open) shows heavy load alone does not always kill it, so also investigate the other leading suspects below. Treat all as hypotheses to test, not facts.
- Leading suspects to check, in this order:
  1. **Is the notebook cell still executing?** If the cell returns after showing the card (server in a background thread), Colab sees an idle kernel with no browser and can reclaim the runtime. The old version probably blocked the cell in a long-running loop. Compare with the baseline (`git tag --list 'notebook-stable-*'`, and the notebook before the hardening round) and make the cell stay in the "executing" state for the whole life of the server, doing light periodic work.
  2. **Resource starvation of the kernel** (free Colab has about 2 vCPUs and ~12 GB RAM): heavy setup (TensorRT/ONNX engine work, pip, large downloads) and ffmpeg/engine workers can saturate CPU/RAM and make the kernel unresponsive to Colab's own checks. Keep the kernel process light and responsive: run heavy work in child processes at lower priority (`nice`/`ionice`), cap thread counts to leave a core free, and keep memory bounded.
  3. **What changed since the old version** that touches output or the kernel: new threads, output volume, process priorities, signal handlers, vitals/heartbeat code, anything that blocks or floods the kernel's output channel. Diff and list every candidate.
  4. A genuine Colab-side limit (usage limit, 12 h cap, runtime recycled) cannot be fixed; the app must report it honestly.
- The failing runs gave no useful record: Run 1's last snapshot was healthy and idle, and a hard kill leaves no last words. That is why one-second diagnostics (K2) matter.

**Decisions Victor made for this round:**
- First try the **cheap, in-notebook and in-backend measures** (K1 and K2). If they prove insufficient, a later separate task may embed his own light browser ("Everbrowse") as a last resort. **Do NOT build or research the embedded browser in this task.**
- No faked user activity (no auto-clicking, hidden audio or similar imitation of a person); Google restricts that and it can get users blocked. Genuine kernel work (a running cell, real periodic output) is fine.

---

## 4. ENVIRONMENT AND CONSTRAINTS

- Victor works only from an Android phone and cannot test during your work. You cannot run Colab, a T4 or a phone. Verify with unit tests, a fake `cloudflared`, a fake backend, JVM UI/gesture tests and real runs on **GitHub Actions** (real `cloudflared`, real `uvicorn`, Android build and tests). State plainly in the final report what only a real Colab or phone can prove.
- Free tier only; no accounts or credentials on the users' side.
- The notebook fetches `backend/` from `main` on every run, so a bad push to `main` breaks everybody. Work on branch **`fix/keepalive-round`**, tag current `main` as `notebook-stable-<date>-4` before merging, merge only when green, never force-push, roll back to the tag if `main` fails.
- **Compatibility:** old app versions must keep working with the new notebook, and the new app with an older notebook (new fields optional). Do not change the connection code format or deep link scheme; extend only with optional fields.
- **Never** add any watchdog that probes, closes or replaces a running tunnel. Keep the existing guard test that fails if live code does that.
- Android standing rules: unique increasing `versionCode`/`versionName` (shown in About), unique release tag per build, never overwrite or delete earlier releases or assets, one stable release keystore from Actions secrets (never regenerate), same `applicationId`, universal APK plus per-ABI APKs on the release, downloads as described in K6 (MediaStore default folder, SAF only as an optional chosen folder), Material Symbols icons, no emoji in the UI, edge-to-edge with correct insets, dark theme as default if already so. Inspect and log the signing certificate fingerprint of the new release against the previous one.
- **No general UI refinement or polish.** Only the functional UI changes listed below. Anything beyond is out of scope; if you notice other issues, log them in FINDINGS for a later task.

---

## 5. WHAT TO BUILD (work queue items K1 to K7)

### K1. Keep the session alive with the browser closed (top priority)
Goal: after the connection card is shown, the Colab session stays alive **with no browser attached**, while idle, during setup and during heavy jobs.
1. **Find the regression.** Diff the current notebook and backend against the last version that survived with the browser closed (the `notebook-stable-*` tags and earlier commits, and the original quick-tunnel notebook). Write the findings (what the old cell did after start-up, what the new one does) into FINDINGS before changing anything.
2. **Keep the cell executing.** The notebook cell must stay in the executing state for the whole life of the server, blocked in a light loop that does genuine, cheap work (for example sleeping a second at a time, checking `proc.poll()` of the tunnel process only, and refreshing one status line). It must never touch, probe, close or replace a live tunnel, server or worker. It must handle interrupt and stop cleanly.
3. **Real periodic output.** Update a single status line in place (display handle) about every 20 to 30 seconds (uptime, idle/busy, tunnel alive) so the kernel produces genuine output; keep total cell output bounded. Research what Colab counts as activity and log it.
4. **Priority and isolation under heavy load.** Make sure a saturated machine cannot starve the kernel and the keep-alive: run heavy setup and job work in child processes with lowered priority (`nice`, `ionice`), cap thread counts (for example leave at least one core free on a 2-vCPU runtime), keep the kernel process itself light and responsive, and bound memory. If a keep-alive thread could be starved, run the keep-alive loop so it cannot be (a separate lightweight process whose output reaches the cell, or the executing cell itself doing the loop at normal priority while heavy children are niced). Choose by testing, log the result.
5. **Prove it on Actions.** In a Docker container limited like free Colab (`--cpus=2 --memory=12g`), run a real ipykernel executing the notebook's keep-alive loop while all cores and memory are heavily loaded by a setup-like and job-like workload (pip install, engine-build stand-in, ffmpeg encode, large download served through the real tunnel). Assert that the kernel stays responsive (execute-request/echo and heartbeat latency stay under a stated threshold), the status line keeps updating at its target interval, and the tunnel process and address never change. Compare before/after the fix to show the regression and the cure. Save to `reports/<run-id>.md`. State plainly in the final report what only a real Colab can prove.
6. **Do not** tell users to keep a tab open, and do not add auto-clicking, hidden audio or simulated input.
7. The connection card may show an optional "Keep screen awake" switch (Screen Wake Lock, off by default, hidden if unsupported) and a neutral status line; no "keep the tab open" warnings.

### K2. One-second diagnostics, stored on the phone (the real black box)
Victor wants to always know exactly what happened just before a drop. The earlier remote snapshots were too coarse (one per 20 to 60 seconds) and a hard kill leaves no last words.
- The backend samples cheap vitals **every second**, even when idle: time, uptime, job id/stage/progress, system RAM used/total, GPU memory used/total, disk free, load, `cloudflared` alive and restart count, heartbeat age, last exception, and the last few redacted log lines. Negligible CPU; never blocks or touches the tunnel/server/worker.
- Publish it as a tiny `vitals` event on the **existing event stream** (seq replay exists; keep each event a few hundred bytes; make sure idle streams do not bloat memory or the replay buffer).
- The **app stores the incoming 1 s vitals in a ring buffer on the phone** (last ~15 minutes, persisted so it survives the app being killed). When the session is lost, the last second before the silence is already on the phone. The "Copy diagnostics" action copies a redacted report built from this buffer (never the token or connection code).
- **Verdict on loss** (single tested function, plain language): healthy idle or healthy busy vitals followed by silence means "Colab stopped responding while healthy (Colab may have ended the session or it became unresponsive)", with an "Open Colab" button to restart it; RAM or GPU near the limit before silence means "Colab probably ran out of memory"; `cloudflared` exit means "The tunnel stopped; re-run the cell"; otherwise "No signal since HH:MM:SS". Show the verdict on the existing "Colab session ended" state, together with "Try to reconnect", "Open Colab", "Pair a new session" and "Copy diagnostics".
- **Worker (if the existing rendezvous Worker/KV from the earlier round is present):** audit how often it is written. Free-tier Workers KV allows only about 1,000 writes per day for the whole account across all users, so write only on address change, job start/finish, last words, and at most one heartbeat per 10 minutes; never per-second data. If the current code writes more often, fix it and redeploy. Document the free-tier math in FINDINGS. If no Worker exists in the repo, skip this and note it.

### K3. Notifications for the important moments
Today the phone only notifies on disconnect. Add real alerts, using a separate high-importance channel from the ongoing progress notification (which stays as is):
- **Setup finished** ("Setup complete. Ready to upscale.").
- **Upscale finished** (name of the job, tap opens the result screen, with a short "Download" action if feasible).
- **Upscale failed** (short reason, tap opens the log).
- **Session lost** (the verdict text from K2, tap opens the ended screen).
- Optional but cheap: **session recovered** (after an automatic reconnect).
Requirements: works while the app is in the background via the existing foreground service; Android 13+ notification permission handled; no duplicate alerts for the same event after reconnect or event replay (store the last notified event id); sound/vibration per channel settings the user can change in system settings; each notification deep-links to the correct screen. Tests: unit tests for the "should notify" logic including replay dedupe, and JVM tests for channels and intents.

### K4. Preview slider fix
Symptom: in the Topaz-style before/after preview, when the user zooms in, the comparison divider (the slider line and its handle) moves around with the content instead of staying in place. Expected: the divider and handle stay **fixed on the screen** (like a window); only the two images zoom and pan underneath it; the "before" image shows on one side of the line and the "after" on the other at all zoom levels; the user drags the divider itself only to change the split position. Pinch and pan must still feel smooth, zoom must be clamped, and double-tap/reset behaviour must not break. Find the root cause (the divider position is probably being transformed by the zoom matrix), fix it, add a gesture regression test that zooms and pans and asserts the divider's screen position is unchanged and the clipping boundary of the two images matches it. Describe the change in FINDINGS with the root cause.

### K5. Connection-health indicator (top right)
Add a small indicator in the top bar on every screen where a session exists:
- Three states: **live** (updates arriving normally), **slow** (replies or updates delayed), **no signal** (nothing received for a threshold), derived only from the app's own live stream and request timings (including the 1 s vitals), **without adding any extra requests to the Colab**. Use generous thresholds (heavy jobs make slowness normal) and hysteresis to avoid flicker.
- Tapping it opens a compact panel: state, seconds since last update, current round-trip time, connection provider (for example Cloudflare), session uptime, and a "Reconnect" action when in no-signal. Add an accessible label and non-colour cue (icon shape or text) so it does not rely on colour alone.
- Respect existing theme, spacing and edge-to-edge insets. Tests: unit tests for the state classifier with thresholds and hysteresis, and a JVM UI test for the three states and the panel.

### K6. Download saving and storage permission (small fix)
Symptom: when a finished output is downloaded to the phone, the app reports it has no access to storage, so the file cannot be saved. Victor wants the app to always check storage access up front and save finished outputs into a **dedicated folder** in the phone's storage so he can find them.
- Find the root cause of the current failure (missing permission, a path the OS blocks under scoped storage, a folder grant that was lost, or wrong API level handling) and log it in FINDINGS.
- Default behaviour: save into a dedicated public folder named **`MotionSalt Upscaler`** (under Movies or Downloads, whichever works reliably) using the **MediaStore** API on Android 10+ (no broad permission needed, files visible in gallery/file managers), and request the legacy write permission only on Android 9 and below. Keep the Storage Access Framework folder picker as an optional "Change save folder" setting with a remembered grant; if a saved grant becomes invalid, fall back to the default folder and tell the user instead of failing. Do not request all-files access.
- **Permission check up front:** the app checks storage readiness (and notifications, battery-optimization exemption) at first launch and again before the first download, with a short plain explanation and a one-tap fix action; a failed or denied permission shows a clear message with a "Fix" button that opens the right system screen, never a silent failure.
- Downloads must show progress, survive the app going to the background, verify the file size or hash when the backend provides one, handle low free space with a clear message, and on success notify (using the K3 channel) with a tap action that opens the saved file or folder.
- Tests: unit tests for the save-location selection per API level and the fallback logic, and a JVM/instrumented-style test of the permission state machine; verify that overwriting or duplicate names are handled (unique names).

### K7. Docs, tests, release
- Update `docs/TROUBLESHOOTING.md` (how the keep-alive works and how the cell stays running, how to read the verdicts, what Colab limits remain: the ~12 hour cap and daily GPU usage limits cannot be removed), `docs/ARCHITECTURE.md`, `docs/API.md` (the `vitals` event), and the README.
- All unit, UI, gesture and start-up regression tests pass on Actions, including the notebook smoke test with the real `cloudflared`, and the CPU-saturation heartbeat test from K1.
- Publish a **new** app release (unique tag and version, universal plus per-ABI APKs); earlier releases untouched; certificate fingerprint unchanged; compatibility with old notebook and old app verified by tests.
- Merge to `main` only after everything is green; re-run the smoke test on `main`; roll back to the tag if anything fails.

---

## 6. WORK QUEUE

**Two rules:** (1) Finish each item completely before starting the next; related items touching the same files may be done together, each verified individually. (2) No skimming: every item gets full work and verification against its acceptance criteria before it is marked `done`; late items get the same depth as the first. Mark `done` only after verification and write in `notes` what changed and how it was checked. Only a truly blocked item (missing credential, external service down) is `blocked`, with the exact reason, then skipped and reported.

- **K0. Preparation.** Add section `keepalive_round` with its queue to BUILD_STATE.json (do not replace earlier sections), create branch `fix/keepalive-round`, tag `main` as `notebook-stable-<date>-4`, copy this prompt to `docs/KEEPALIVE_ROUND_PROMPT.md` with the credential lines redacted, and read the code and docs. Done when pushed.
- **K1. Notebook keep-alive heartbeat.** Done when the heartbeat survives a CPU-saturation test on Actions with its interval near target and the output stays bounded.
- **K2. One-second diagnostics on the phone and the verdict.** Done when 1 s vitals flow over the event stream at negligible cost, the phone ring buffer persists, redaction tests pass, and the verdict function has tests for every case.
- **K3. Notifications.** Done when all events notify exactly once with working deep links and tests pass.
- **K4. Preview slider fix.** Done when the gesture regression test passes.
- **K5. Connection-health indicator.** Done when state and UI tests pass.
- **K6. Download saving and storage permission.** Done when the root cause is logged, saving to the dedicated folder works through MediaStore (and legacy path on old Android), the permission check and fallback logic tests pass.
- **K7. Docs, tests, release and merge.** Done when `main` is green, the release is published, the fingerprint is unchanged and BUILD_STATE `keepalive_round` is `complete`.

---

## 7. STATE, RESUME PROTOCOL AND FINDINGS LOG

**BUILD_STATE.json:** keep existing sections and add `keepalive_round` with queue K0-K7 (fields `id`, `title`, `status` = `pending | in_progress | done | blocked`, `notes`), plus `decisions`, `known_issues`, `next_steps`, `deployment` (release tag, Worker URL if any; secret NAMES only), `last_updated`, `last_session_note`. Update after every meaningful step and commit it with the code. **On start: read BUILD_STATE.json, then `docs/FINDINGS.md` in full, then continue from the first `keepalive_round` item not done.** Never redo finished work.

**docs/FINDINGS.md (append-only, timestamped):** the moment you learn or decide anything, add an entry, commit and push. Log discoveries, dead ends (what, exact error, why), decisions with reasons, unconfirmed questions, and expensive values (run ids and what they showed). Push one line of intent before risky or long steps. Never delete old findings. Self-check: "If I died right now, would the next AI have to rediscover anything? If yes, write it down and push first."

**Commit and push discipline:** push is not optional: after every file finished and every finding logged, never more than about 10 minutes of work without a push. An unpushed commit does not exist. Fix failed pushes first. Unfinished work goes on `fix/keepalive-round`, never on `main` before K7. Meaningful commit messages. Never run two Actions runs that write the same report at once.

---

## 8. WHEN YOU ARE STUCK

**1. If you cannot do something in your sandbox, do it on GitHub Actions** (blocked network, missing tool, wrong OS, long or heavy runs, Android builds, CPU-saturation tests, real tunnels). Commit a workflow and script, trigger it with `workflow_dispatch` through the REST API using the PAT, poll, read logs and artifacts, and write a summary into `reports/<run-id>.md`. Rules: only this project's own build, test and deploy scripts, never a generic remote shell or unrelated work; pin versions, set timeouts; secrets only as Actions secrets, never printed; no releases or tags unless the task says so; log in FINDINGS what you moved and the command that worked.

**2. If you cannot reach GitHub by your normal method, use the terminal method**, stopping at the first that works: `git` over HTTPS with the PAT via environment variable and `GIT_ASKPASS` or a one-off `http.extraheader` (never in the remote URL, config or any file); `gh` CLI with `GH_TOKEN`; plain `curl` to the REST API. First check with `GET /repos/motionssalt/MotionSalt-Upscaler` and log the status. On 401/403/404 report the exact status and the missing permission. Record the working method in FINDINGS. If github.com is blocked entirely, stop and report instead of hunting for proxies.

---

## 9. OUT OF SCOPE
- The embedded browser (Everbrowse) and any research for it; it is a possible later task if this round is not enough.
- Faked user activity of any kind; any watchdog that probes, closes or replaces a running tunnel.
- General UI refinement or redesign beyond K3 to K6; paid services, accounts, Cloudflare named tunnels, analytics.
- The engine, model, legacy notebook, root `proteus_core.py`, tag `legacy-v15.5`, release `v15.5-weights`; changing the signing key or `applicationId`.

---

## 10. DEFINITION OF DONE AND FINAL REPORT
Done when every item is `done` (or `blocked` with exact reason), all tests pass on `main`, the new release is published with an unchanged signing fingerprint, compatibility holds both ways, and BUILD_STATE `keepalive_round` is `complete`.

Finish with a **short report**: what was built per item, the root cause of the slider bug, how the heartbeat behaved under CPU saturation, what could not be proven without a real Colab or phone, and anything blocked. Do not recap every step.
