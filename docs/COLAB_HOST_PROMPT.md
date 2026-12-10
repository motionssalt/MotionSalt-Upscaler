# NEW FEATURE ROUND: "Colab Host": an embedded, Colab-only browser inside the MotionSalt Upscaler app that keeps the Colab session alive in the background, with multiple saved Google accounts

You are a stateless AI builder with full autonomy. Everything you need is here and in the GitHub repositories named below. You have no memory of earlier sessions; continuity lives in the repo (`BUILD_STATE.json`, `docs/FINDINGS.md`). Read this whole document once, then start.

---

## STEP 0: CREDENTIALS (read first)

```
GITHUB_PAT = [REDACTED]
CLOUDFLARE_API_TOKEN  = [REDACTED]
CLOUDFLARE_ACCOUNT_ID = 
[REDACTED]
GITHUB_OWNER        = motionssalt
FORGEBUILD_REPO     = vjumbo264/forgebuild          (PUBLIC repo, no token needed; it contains the "Everbrowse" app)
```

- Nothing in this task deploys to Cloudflare, so there are deliberately **no Cloudflare credentials**.
- Use `GITHUB_PAT` only for `motionssalt/MotionSalt-Upscaler` (push, branches, tags, releases, Actions). The ForgeBuild repo is public: clone or read it anonymously (no token). Read only; never push to, comment on or change it. Find the Everbrowse app inside it (search the repo for `Everbrowse`).
- The upscaler repo is **public**: never commit a secret, keystore, token, cookie or personal data, and never write secret values into BUILD_STATE.json, docs, logs or workflow output (names only). Store secrets only as GitHub Actions secrets.
- Victor owns these tokens and explicitly authorizes this use; pasting them here was deliberate. Send them only to GitHub.
- If a value is still a placeholder, do all work that does not need it first. Ask Victor only if the work genuinely cannot continue.

---

## HARD RULE: NO APPLET WORK. USE THE PREBUILT HOST FRONT-END FROM THE REPO

This whole task happens in the GitHub repositories. Some host environments (Google AI Studio in particular) insist on a runnable web front-end and time out or crash after about 12 to 13 minutes if none exists. Victor never looks at that front-end (he installs APKs from GitHub Releases), so you must never spend effort designing one.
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

---

## 2. PROJECT BACKGROUND

**MotionSalt Upscaler** is Victor's free anime/video upscaler (brand MOTIONSALT), also used by other people. Users open `notebooks/MotionSalt_Upscaler_App.ipynb` in free Google Colab (T4) and run one cell. It starts a FastAPI backend (`backend/msu`), opens a Cloudflare quick tunnel and shows a connection card (code `MSU1.` + base64url JSON, deep link `motionsalt-upscaler://connect?code=...`, QR). The Android app (`com.motionsalt.upscaler`) pairs and drives setup, previews, upscale jobs, logs and downloads over the tunnel. The whole point of the app is convenience: **people should not have to keep a browser open.**

**Repo:** `motionssalt/MotionSalt-Upscaler` (public, exists; continue in it). Read first: `BUILD_STATE.json` (all sections), `docs/FINDINGS.md` in full, `docs/API.md`, `docs/ARCHITECTURE.md`, `docs/TROUBLESHOOTING.md` and earlier prompt copies in `docs/`. Earlier rounds (tunnel survival, keep-alive round with heartbeat/one-second diagnostics/notifications/storage fix) may or may not be complete: if their queue items are not `done`, **do not redo or take over their work**; build this feature independently and keep both compatible. Legacy Gradio notebook, root `proteus_core.py`, tag `legacy-v15.5` and release `v15.5-weights` are **frozen, never touch**.

---

## 3. EVIDENCE AND WHY THIS FEATURE EXISTS

- The Colab session keeps dying whenever the Colab browser tab is not live (phone switched to the app, tab backgrounded, browser closed), both while idle and during heavy jobs. When Victor kept the Colab tab open in the foreground, setup, idle time and a full upscale all worked. A dead session shows in the app as "Colab session ended".
- Cheap in-notebook measures (running cell, heartbeat, priorities, diagnostics) were tried first; the session **still crashed** afterwards. So Victor decided to go for the last-resort design: **an embedded browser inside the app that hosts the real Colab tab and stays active in the background**, so Colab always sees a live browser even when the user is in another app.
- Victor owns a light browser app called **Everbrowse** (under 10 MB) in his ForgeBuild repo, built to run Google Colab and to sign in to Google normally, and it already knows how to keep the browser active in the background. This feature reuses **only the needed part** of it (the embeddable engine/wrapper and its keep-active technique), not the whole browser.

---

## 4. WHAT TO BUILD

### 4.1 Study and extract from Everbrowse (do this first)
- Clone `FORGEBUILD_REPO` (public, anonymous read) and find and read the Everbrowse source. Document in FINDINGS: which engine it uses (system WebView, GeckoView or other), how it signs in to Google without being blocked (user agent handling, settings), how it keeps pages running in the background (foreground service, wake locks, timers/JS throttling, `onPause/onResume`, visibility handling, keeping a surface attached, battery exemption), how it stores sessions, and the APK-size impact.
- It is Victor's own code, so reuse is allowed. Extract only what this feature needs into a **separate Gradle module** in the upscaler repo (for example `:colabhost`) with a small clean API: create/restore a profile, load a URL, navigation allow-list, inject/observe page content, keep-alive controls, clear a profile. Do not import features that are not needed (tabs, address bar, downloads manager, history, bookmarks, ad blocking, etc.). Record what you copied and from which commit in FINDINGS.
- If the engine cannot provide the required isolation or keep-alive, pick the nearest safe alternative, explain the decision in FINDINGS, and continue.

### 4.2 Colab Host: what the user sees (functional screens only)
- A "Colab Host" entry on the Connect screen: **"Open Colab in the app"** (primary), keeping the existing "Go to Colab" in Chrome as a fallback.
- **Accounts:** a list of saved Google accounts. "Add account" opens the embedded browser at Google's sign-in so the user signs in once; the session is saved. Each account has its own **isolated browser profile** (cookies, storage, cache) so accounts never mix and the user does **not** have to switch accounts through Google's menu; they simply tap an account to open Colab as that account. Each account has a user-editable nickname (do not scrape the email; if the engine/page makes the signed-in address trivially available without hacks, it may be shown, otherwise use the nickname). Actions: add, rename, open, sign out/remove (clears that profile's data completely).
- **Open Colab as account:** opens the project's notebook URL in that account's profile: `https://colab.research.google.com/github/motionssalt/MotionSalt-Upscaler/blob/main/notebooks/MotionSalt_Upscaler_App.ipynb`. The user taps Run in the page (Colab's own confirmation dialogs such as "Run anyway" are the user's to accept). Do not fake user input or auto-click Colab controls; the page is a genuine, user-driven Colab session.
- **Auto-connect:** when the notebook's connection card appears in the page, the app detects the connection code from the page (for example by reading the card's code element or intercepting the card's `motionsalt-upscaler://connect?code=...` link, whichever is robust; add a defensive parser with tests) and **pairs automatically**, then takes the user to the normal app screens (setup, job, logs). The existing manual paste/QR/deep-link pairing keeps working unchanged.
- **Minimized but fully active:** after pairing, the browser view is hidden and a compact **"Colab session active (account nickname)"** indicator stays in the app (and in the existing persistent notification text). One tap brings the browser view back (to check Colab, accept a dialog, switch account). Closing the in-app browser view must **not** stop the session; an explicit "Stop Colab session" action disconnects and tears the page down.
- **Restricted browser, not a general browser:** no address bar, no free browsing. Enforce a navigation allow-list (Colab and the Google sign-in/account domains required for it, plus the specific hosts Colab and the notebook legitimately need); block and log everything else; external links open in the system browser only after a user tap. Third-party popups blocked. No downloads, no file access except what Colab needs.
- **GPU-limit helper:** if the Colab page shows that no GPU is available or the usage limit is reached (detect the known message patterns defensively), show a clear message in the app: "This account's Colab GPU is unavailable. Try another account." with one-tap buttons for the other saved accounts.
- **Verdicts and notifications:** if the page disconnects ("Reconnect" state, runtime disconnected), show it in the app and notify (use the existing notification channels if present, otherwise create one) with a one-tap "Open Colab" action.

### 4.3 Keep the embedded browser truly active in the background (the core requirement)
- Run the embedded browser session under the app's existing **foreground service** (add one if absent, type consistent with the rest of the app, with the battery-exemption prompt already requested by the app), so the process is not frozen when the user switches apps or locks the phone.
- Prevent Android/WebView throttling of the hidden page: apply the techniques found in Everbrowse (and any others you verify), such as keeping the web view attached to a window with non-zero size, `resumeTimers`/`onResume` handling, avoiding visibility-based JS throttling, a **partial wake lock** and **Wi-Fi lock** while a session is active (released when stopped), and sensible behaviour when the screen turns off. Keep CPU and battery use as low as practical and log the measures in FINDINGS.
- **Prove it automatically.** On GitHub Actions, run an Android emulator test (public repo, use the standard emulator-runner on a KVM-enabled runner; if emulator tests are impossible, use the best alternative and say so plainly): serve a local fake "Colab" page that runs a JS timer and a WebSocket sending a ping every second to a local test server; open it in the Colab Host; send the app to the background (HOME) and lock/turn off the screen; run for several minutes and assert the pings continue at about one per second the whole time, and that they still continue after returning to the app. Also test: process survives the service-notification lifecycle, session stops cleanly, wake locks released. Save the numbers to `reports/<run-id>.md`.
- **Be honest about limits:** Android vendors differ; heavy battery savers can still kill apps. Add a short in-app explanation and the battery-optimization exemption request with a one-tap fix screen. State in the final report what only a real phone and real Colab can prove.

### 4.4 Privacy and safety (non-negotiable)
- Google sessions stay **only on the device**, inside each account's isolated profile managed by the browser engine. The app never reads, copies, exports, logs or transmits cookies, passwords or tokens, and never puts them into diagnostics, the Worker, GitHub or crash reports. Provide "Remove account" and "Remove all accounts" that wipe profile data. Disable backup of these profiles (`allowBackup`/data extraction rules) and exclude them from screenshots in the recents screen (`FLAG_SECURE` on the browser view).
- Page script injection is limited to the minimal, audited detection of the connection card and Colab status messages; no keylogging, no form scraping, no reading of Google pages other than Colab status text.
- Add a clear first-use notice: "Sign-in happens in Google's own page inside the app. MotionSalt does not see or store your Google password." Verify that is true in the code.
- **Do not spoof or disguise** the browser identity in a deceptive way. If Google blocks sign-in in the embedded engine, do not use tricks that imitate another browser; record it in FINDINGS and keep the Chrome fallback working.
- Google may change Colab's page; keep the detection code isolated, tested against saved sample HTML fixtures (committed, with no personal data), and fail safe (the user can still paste or scan the code).

### 4.5 Compatibility and size
- Old notebooks must keep working with the new app. The connection code format and deep link do not change.
- Report the APK size change per ABI in FINDINGS and the release notes; keep it as small as the chosen engine allows.
- Do not make the app depend on the Colab Host: if the user prefers Chrome, everything works as before.

---

## 5. ENVIRONMENT AND CONSTRAINTS

- Victor works only from an Android phone and cannot test during your work. You cannot run a phone or a real Google/Colab session. Verify with unit tests, fixtures, a fake Colab page, emulator tests and Actions runs; state plainly what only a real phone, real Google sign-in and real Colab can prove (especially: Google sign-in succeeding in the engine, and Colab staying alive for long jobs).
- Free tier only. No accounts or credentials on users' side other than their own Google sign-in inside the app.
- Android standing rules: unique increasing `versionCode`/`versionName` (shown in About), unique release tag per build, never overwrite or delete earlier releases or assets, one stable release keystore from Actions secrets (never regenerate), same `applicationId` (`com.motionsalt.upscaler`), universal APK plus per-ABI APKs on the release, Material Symbols icons, no emoji in the UI, edge-to-edge with correct insets, existing theme. Inspect and log the signing certificate fingerprint against the previous release.
- Work on branch **`feat/colab-host`**; tag current `main` as `app-stable-<date>-colabhost` before merging; merge only when everything is green; never force-push. The notebook fetches `backend/` from `main`, so do not change `backend/` or the notebook unless strictly necessary (and then only compatibly).
- **No general UI refinement or polish.** Only the functional screens above. Log other issues in FINDINGS for a later task.

---

## 6. WORK QUEUE

**Two rules:** (1) Finish each item completely before starting the next; related items touching the same files may be done together, each verified individually. (2) No skimming: every item gets full work and verification against its acceptance criteria before it is marked `done`; late items get the same depth as the first. Mark `done` only after verification and write in `notes` what changed and how it was checked. Only a truly blocked item (missing credential, external service down) is `blocked`, with the exact reason, then skipped and reported.

- **E0. Preparation.** Add section `colab_host` with its queue to BUILD_STATE.json (do not replace earlier sections), create branch `feat/colab-host`, tag `main`, copy this prompt to `docs/COLAB_HOST_PROMPT.md` with credential lines redacted, read the repo and docs. Done when pushed.
- **E1. Study and extract Everbrowse (from the public vjumbo264/forgebuild repo).** Section 4.1. Done when the findings are in FINDINGS and a minimal `:colabhost` module with the small API builds in Actions.
- **E2. Accounts and isolated profiles.** Add/rename/open/remove accounts, isolation, wipe, backup exclusions, `FLAG_SECURE`. Done when unit/instrumented tests show profile isolation and complete wipe.
- **E3. Colab Host screen, allow-list, auto-connect.** Section 4.2 (without GPU helper). Done when fixtures prove the connection-card detection, a fake-Colab emulator test pairs automatically, the allow-list blocks other hosts, and manual pairing still works.
- **E4. Background keep-alive.** Section 4.3. Done when the emulator background test shows continuous one-second pings with the app in the background and screen off, and the lifecycle tests pass.
- **E5. GPU-limit helper, disconnect verdicts and notifications.** Done when fixtures for the known Colab messages trigger the right UI and notifications.
- **E6. Docs, tests, release and merge.** Update `docs/ARCHITECTURE.md`, `docs/TROUBLESHOOTING.md` (including why a session can still end: Colab's own limits, vendor battery killers), README and the privacy statement. All tests pass in Actions; publish a **new** release (unique tag, universal plus per-ABI APKs, APK size per ABI in the notes); fingerprint unchanged; old notebook compatibility verified; merge to `main`. Done when BUILD_STATE `colab_host` is `complete`.

---

## 7. STATE, RESUME PROTOCOL AND FINDINGS LOG

**BUILD_STATE.json:** keep existing sections and add `colab_host` with queue E0-E6 (fields `id`, `title`, `status` = `pending | in_progress | done | blocked`, `notes`), plus `decisions`, `known_issues`, `next_steps`, `deployment` (release tag; secret NAMES only), `last_updated`, `last_session_note`. Update after every meaningful step and commit it with the code. **On start: read BUILD_STATE.json, then `docs/FINDINGS.md` in full, then continue from the first `colab_host` item not done.** Never redo finished work.

**docs/FINDINGS.md (append-only, timestamped):** the moment you learn or decide anything, add an entry, commit and push. Log discoveries, dead ends (what, exact error, why), decisions with reasons, unconfirmed questions, and expensive values (run ids and what they showed, Everbrowse commit hashes you copied from). Push one line of intent before risky or long steps. Never delete old findings. Self-check: "If I died right now, would the next AI have to rediscover anything? If yes, write it down and push first."

**Commit and push discipline:** push is not optional: after every file finished and every finding logged, never more than about 10 minutes of work without a push. An unpushed commit does not exist. Fix failed pushes first. Unfinished work goes on `feat/colab-host`, never on `main` before E6. Meaningful commit messages. Never run two Actions runs that write the same report at once.

---

## 8. WHEN YOU ARE STUCK

**1. If you cannot do something in your sandbox, do it on GitHub Actions** (blocked network, missing tool, wrong OS, Android builds, emulator tests, long or heavy runs). Commit a workflow and script, trigger it with `workflow_dispatch` through the REST API using the PAT, poll, read logs and artifacts, and write a summary into `reports/<run-id>.md`. Rules: only this project's own build and test scripts, never a generic remote shell or unrelated work; pin versions, set timeouts; secrets only as Actions secrets, never printed; no releases or tags unless the task says so; log in FINDINGS what you moved and the command that worked.

**2. If you cannot reach GitHub by your normal method, use the terminal method**, stopping at the first that works: `git` over HTTPS with the PAT via environment variable and `GIT_ASKPASS` or a one-off `http.extraheader` (never in the remote URL, config or any file); `gh` CLI with `GH_TOKEN`; plain `curl` to the REST API. First check with `GET /repos/motionssalt/MotionSalt-Upscaler` and log the status. On 401/403/404 report the exact status and the missing permission. Record the working method in FINDINGS. If github.com is blocked entirely, stop and report instead of hunting for proxies.

---

## 9. OUT OF SCOPE
- A general-purpose browser (address bar, tabs, browsing, bookmarks, history) and any feature of Everbrowse not listed above.
- Faking user input or auto-clicking Colab, hidden audio or other imitation of a person; deceptive browser-identity spoofing; reading or exporting Google cookies or credentials.
- Changes to `backend/`, the notebook, the connection code format, signing key or `applicationId` (unless strictly required, compatible and logged).
- General UI refinement or redesign beyond the screens above; paid services, Cloudflare credentials, analytics.
- The engine, model, legacy notebook, root `proteus_core.py`, tag `legacy-v15.5`, release `v15.5-weights`; any change to the ForgeBuild repo (read only).

---

## 10. DEFINITION OF DONE AND FINAL REPORT
Done when every item is `done` (or `blocked` with exact reason), all tests pass on `main`, the new release is published with an unchanged signing fingerprint, the emulator test proves the hidden browser page keeps running in the background, old-notebook compatibility holds, and BUILD_STATE `colab_host` is `complete`.

Finish with a **short report**: what was extracted from Everbrowse and which engine is used, the APK size change, the background keep-alive results, what could not be proven without a real phone and a real Google/Colab session, and anything blocked. Do not recap every step.
