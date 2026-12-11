# FIX ROUND 6: MotionSalt Upscaler: file picker in the embedded Colab browser, new logo in the Colab notebook, per-step timing display

You are a stateless AI builder with full autonomy. Everything you need is here and in the GitHub repository. You have no memory of earlier sessions; continuity lives in the repo (`BUILD_STATE.json`, `docs/FINDINGS.md`). Read this whole document once, then start.

---

## STEP 0: CREDENTIALS (read first)

```
GITHUB_PAT   = [REDACTED]
GITHUB_OWNER = motionssalt
```

- Nothing in this task deploys to Cloudflare, so there are deliberately **no Cloudflare credentials**. (The Colab backend uses a free anonymous Cloudflare quick tunnel through the `cloudflared` binary, which needs no account.)
- Use `GITHUB_PAT` for `motionssalt/MotionSalt-Upscaler` only (push, branches, tags, releases, Actions). The repo is **public**: never commit a secret, keystore, token, cookie or personal data, and never write secret values into BUILD_STATE.json, docs, logs or workflow output (names only). Store secrets only as GitHub Actions secrets.
- Victor owns this token and explicitly authorizes this use; pasting it here was deliberate. Send it only to GitHub.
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

You are the sole engineer. **Victor will NOT be around and will NOT help you test.** Never stop to ask him anything, never ask for confirmation or choices, never end your turn with "should I continue?". When unsure, use your best judgment, pick the most sensible option, keep going, and record the decision and reason in `BUILD_STATE.json` (`decisions`) and `docs/FINDINGS.md`. You may stop only if **physically unable to continue** (for example GitHub is unreachable by every method). Before stopping, finish all work not depending on the blocker, record the exact blocker, push, and send one short message. Difficulty, ambiguity or a failing build is not a reason to stop. Test everything yourself with unit tests, JVM tests, emulator tests and GitHub Actions.

**How this prompt is written:** items state the **goal, the symptom and what counts as done**, not the method. Research the correct, current way (Android WebView/embedded-engine file chooser behaviour, how Colab's upload entry points work), choose the method yourself, test it, and record what you chose and why in FINDINGS. Say plainly in the final report what can only be verified on a real phone with real Colab.

---

## 2. PROJECT BACKGROUND

**MotionSalt Upscaler** is Victor's free anime/video upscaler (brand MOTIONSALT), also used by other people. Users run `notebooks/MotionSalt_Upscaler_App.ipynb` in free Google Colab (T4). It starts a FastAPI backend (`backend/msu`) and a Cloudflare quick tunnel and shows a connection card. The Android app (`com.motionsalt.upscaler`) pairs and drives setup, previews, jobs, logs and downloads.

The app contains **"Colab Host"**: an embedded, Colab-only browser (derived from Victor's Everbrowse app) that keeps the real Colab tab alive in the background, with multiple saved Google accounts in isolated profiles. It reads the connection code from the notebook page and pairs automatically. For files above the tunnel's request-size limit (about 100 MB), the app tells users to upload the video **inside the Colab browser** (Colab's own file panel or a notebook upload), after which the app can list and select it from a dedicated folder on the Colab machine.

**Repo:** `motionssalt/MotionSalt-Upscaler` (public, exists; continue in it). Read first: `BUILD_STATE.json` (all sections, including `colab_host` and `fix_round_5`), `docs/FINDINGS.md` in full, `docs/API.md`, `docs/ARCHITECTURE.md`, `docs/TROUBLESHOOTING.md`, earlier prompt copies in `docs/`, and `branding/` (new logo sources and vector files from the icon work). Everything built earlier is finished; build on it and do not redo it. The legacy Gradio notebook, root `proteus_core.py`, tag `legacy-v15.5` and release `v15.5-weights` are **frozen, never touch**.

---

## 3. WHAT TO FIX (items G1 to G4)

### G1. The file picker does not open when uploading inside the Colab browser
**Symptom (Victor's testing):** in Colab Host, when he taps an upload control in the Colab page (to upload a video into Colab), **nothing happens: the phone's file picker never opens**, so he cannot upload. This breaks the plan for videos above the tunnel limit, which must be uploaded inside the Colab browser.
**Goal:** every upload entry point of the Colab page works inside the embedded browser: the Files side panel upload, a notebook cell's upload button (for example `files.upload()` style widgets), drag-free "choose file" inputs, with **multiple selection** where Colab allows it, and with **large videos (several GB)** handled without loading the whole file into memory or crashing the app.
- Research how the current embedded engine handles web file inputs and any other web file-picking APIs the Colab page may use (including newer picker APIs that some engines do not support), find the **root cause** of the dead tap, and fix it properly for every Android version the app supports. Handle cancel, permission and revoked-URI cases without leaving the page stuck, and make sure the file chooser still works after the app has been in the background with the browser view hidden and shown again.
- Keep the privacy rules of Colab Host (no reading of cookies; the selected file is only handed to the page the user chose it for; the allow-list stays in force).
- Make the whole chain usable: after an upload in the Colab page, the video must appear in the folder that the app's "pick from Colab files" list reads (see `docs/API.md`/FINDINGS from the uploads work). If the page's default upload location is different from that folder, find a robust, user-friendly way (for example clear on-screen guidance in the app, or the backend also listing the default upload location), implement it, and test it.
**Done when:** an emulator test in Actions with a local fake page (an `<input type=file multiple>`, an input with `accept="video/*"`, and any other pattern the real Colab page uses that you can reproduce) shows the picker opening and the chosen file(s) arriving in the page, including a file of at least 1 GB without memory growth beyond a stated bound; cancel and background/foreground tests pass; the root cause is written in FINDINGS. FINDINGS must state clearly what only a real Colab run can confirm.

### G2. Update the logo in the Colab notebook
**Symptom:** the Colab notebook still shows the **old logo**. In the screenshot of the running notebook the connection card header shows a small old "M" mark next to the heading "MOTIONSALT UPSCALER".
**Goal:** every place in the Colab experience that shows the logo uses the **new M mark** (the stylized M with a big diagonal slash and small squares at its top right; sources and clean vector files are in `branding/`, produced in the previous round; if a clean vector is missing, rebuild it from `branding/icon-main.png`, and the metallic blue-glow image is the main brand artwork). That includes the connection card header, the failure/start-up cards, any header or badge in the notebook's first cell or markdown, and the README's "Open in Colab" area if it shows the old logo. Search the notebook, `backend/` (the card renderer) and docs for old logo assets and inline images.
- The logo must be crisp at any size, look right on **both light and dark Colab themes**, and be embedded so it works **without any external request** (inline vector or small embedded asset), so the card renders even when the network is restricted.
- Keep the notebook's size and start-up time essentially unchanged, and do not change the card layout beyond what the logo needs.
- Do not redraw or restyle the logo; stay faithful to the supplied artwork.
**Done when:** rendered screenshots of the cards (start-up, connected, failure) in light and dark themes at phone width (about 390 px) are committed under `reports/` showing the new logo, a test fails if the old logo asset or its identifiers remain anywhere in the notebook or backend, and the notebook still passes the existing end-to-end tests.

### G3. Step timings in the start-up card all show the same value (noticed in Victor's screenshot)
**Symptom:** while the notebook was opening the tunnel, the card listed the steps "Install API dependencies", "Fetch backend", "Start server" and "Open secure tunnel" and **every row showed the identical time "4.2s"** (three "Done · 4.2s" rows and a "Running · 4.2s" row at the same moment). Each completed step should show its own duration and the running step should show its own live elapsed time.
**Goal:** per-step durations are correct (measured per step, monotonic clock), the running row ticks, and values are formatted consistently. Find the root cause (probably a shared elapsed value) and fix it with a regression test. If other cards or the app's setup timeline reuse the same logic, check them too.
**Done when:** a unit test with a fake clock proves distinct per-step values and a live-updating running row, and the card screenshot shows plausible different times.

### G4. Docs, tests, release
- Update `docs/TROUBLESHOOTING.md` (upload in the Colab browser, what to do if the picker still does not open) and `docs/ARCHITECTURE.md` as needed.
- All unit, JVM, emulator and start-up regression tests pass in Actions, including the real-tunnel smoke test.
- Publish a **new** app release (unique increasing `versionCode`/`versionName` shown in About, unique tag, universal plus per-ABI APKs), never overwriting or deleting earlier releases; the signing certificate fingerprint must be unchanged (inspect and log it); same `applicationId`.
- The notebook and backend are fetched from `main` by every user: work on a branch, tag current `main` as `notebook-stable-<date>-6` and `app-stable-<date>-6` before merging, merge only when everything is green, never force-push, roll back to the tags if `main` fails. Verify compatibility both ways (new app with old notebook, old app with new notebook).

---

## 4. ENVIRONMENT AND CONSTRAINTS

- Victor works only from an Android phone and cannot test during your work. You cannot run a phone, a real Google sign-in or real Colab. Verify with unit tests, fixtures, fake pages, emulator tests and Actions runs.
- Free tier only. No paid services, no analytics.
- Never add any watchdog that probes, closes or replaces a running tunnel (the existing guard test must keep passing).
- Android standing rules: one stable release keystore from Actions secrets (never regenerate), same `applicationId`, Material Symbols icons, no emoji in the UI, edge-to-edge with correct insets, existing theme.
- **No general UI refinement or polish** beyond the items above. Log other issues in FINDINGS for a later task.

---

## 5. WORK QUEUE

**Two rules:** (1) Finish each item completely before starting the next; related items touching the same files may be done together, each verified individually. (2) No skimming: every item gets full work and verification against its acceptance criteria before it is marked `done`; late items get the same depth as the first. Mark `done` only after verification and write in `notes` what changed and how it was checked. Only a truly blocked item (missing credential, external service down) is `blocked`, with the exact reason, then skipped and reported.

- **G0. Preparation.** Add section `fix_round_6` with its queue to BUILD_STATE.json (do not replace earlier sections), create branch `fix/round-6`, tag `main` as described, copy this prompt to `docs/FIX_ROUND_6_PROMPT.md` with the credential lines redacted, read the code and docs. Done when pushed.
- **G1.** File picker. **G2.** Colab logo. **G3.** Step timings. **G4.** Docs, tests, release, merge and verification on `main`.
Done criteria are under each item. BUILD_STATE `fix_round_6` is `complete` only after G4.

---

## 6. STATE, RESUME PROTOCOL AND FINDINGS LOG

**BUILD_STATE.json:** keep existing sections and add `fix_round_6` with queue G0-G4 (fields `id`, `title`, `status` = `pending | in_progress | done | blocked`, `notes`), plus `decisions`, `known_issues`, `next_steps`, `deployment` (release tag; secret NAMES only), `last_updated`, `last_session_note`. Update after every meaningful step and commit it with the code. **On start: read BUILD_STATE.json, then `docs/FINDINGS.md` in full, then continue from the first `fix_round_6` item not done.** Never redo finished work.

**docs/FINDINGS.md (append-only, timestamped):** the moment you learn or decide anything, add an entry, commit and push. Log discoveries, dead ends (what, exact error, why), decisions with reasons (root cause of the dead file picker, how Colab's upload entry points work, logo embedding choice), unconfirmed questions, and expensive values (run ids and what they showed). Push one line of intent before risky or long steps. Never delete old findings. Self-check: "If I died right now, would the next AI have to rediscover anything? If yes, write it down and push first."

**Commit and push discipline:** push is not optional: after every file finished and every finding logged, never more than about 10 minutes of work without a push. An unpushed commit does not exist. Fix failed pushes first. Unfinished work goes on `fix/round-6`, never on `main` before G4. Meaningful commit messages. Never run two Actions runs that write the same report at once.

---

## 7. WHEN YOU ARE STUCK

**1. If you cannot do something in your sandbox, do it on GitHub Actions** (blocked network, missing tool, wrong OS, Android builds, emulator tests, real tunnels, rendering screenshots). Commit a workflow and script, trigger it with `workflow_dispatch` through the REST API using the PAT, poll, read logs and artifacts, and write a summary into `reports/<run-id>.md`. Rules: only this project's own build and test scripts, never a generic remote shell or unrelated work; pin versions, set timeouts; secrets only as Actions secrets, never printed; no releases or tags unless the task says so; log in FINDINGS what you moved and the command that worked.

**2. If you cannot reach GitHub by your normal method, use the terminal method**, stopping at the first that works: `git` over HTTPS with the PAT via environment variable and `GIT_ASKPASS` or a one-off `http.extraheader` (never in the remote URL, config or any file); `gh` CLI with `GH_TOKEN`; plain `curl` to the REST API. First check with `GET /repos/motionssalt/MotionSalt-Upscaler` and log the status. On 401/403/404 report the exact status and the missing permission. Record the working method in FINDINGS. If github.com is blocked entirely, stop and report instead of hunting for proxies.

---

## 8. OUT OF SCOPE
- Faking user input in Colab, reading or exporting Google cookies or credentials, deceptive browser-identity spoofing, general-browser features.
- Any watchdog that probes, closes or replaces a running tunnel.
- Redrawing or restyling the logo; changing the signing key or `applicationId`.
- General UI refinement or redesign; paid services, Cloudflare credentials, analytics.
- The engine, model, legacy notebook, root `proteus_core.py`, tag `legacy-v15.5`, release `v15.5-weights`.

---

## 9. DEFINITION OF DONE AND FINAL REPORT
Done when every item is `done` (or `blocked` with the exact reason), all tests pass on `main`, the new release is published with an unchanged signing fingerprint, compatibility holds both ways, and BUILD_STATE `fix_round_6` is `complete`.

Finish with a **short report**: one line per item with the root cause or key decision (why the picker did not open, how the logo is embedded, why the timings were identical), the screenshot location, what could only be verified on a real phone with real Colab, and anything blocked. Do not recap every step.
