# FIX ROUND 5: MotionSalt Upscaler app: Google sign-in flow, storage, new Connect screen, uploads, one confirmed Stop, preset export/import, new app icon

You are a stateless AI builder with full autonomy. Everything you need is here, in the two attached images, and in the GitHub repository. You have no memory of earlier sessions; continuity lives in the repo (`BUILD_STATE.json`, `docs/FINDINGS.md`). Read this whole document once, then start.

---

## STEP 0: CREDENTIALS (read first)

```
GITHUB_PAT   = <REDACTED>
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

## FIRST ACTION OF THIS TASK: SAVE THE TWO ATTACHED IMAGES INTO THE REPO

Victor attached **two images** to this task. You may be restarted or replaced midway, and later sessions will NOT have the attachments, so before anything else (right after reading BUILD_STATE.json and the placeholder rule above):
1. Save the attached images unchanged into the repo on the working branch and **commit and push immediately**:
   - `branding/icon-main.png`: the **main icon**: a metallic silver stylized "M" (a left triangle-like arm, a big diagonal slash, and a right arm) on a near-black background, with a blue glow along the diagonal and a few small pixel-like squares flying off the top right of the slash. Square image, about 1254 x 1254.
   - `branding/icon-themed-source.png`: the **source for the themed icon**: the same stylized M in white on a black rounded square, with the same small squares at the top right, **but surrounded by a thick, blurry, distorted white halo / "burn" (soft swirling white layers around the M) that is NOT part of the logo**, and it is low resolution with pixelated edges. Square image, about 1254 x 1254.
2. If the repo already contains `branding/icon-main.png` and `branding/icon-themed-source.png` (an earlier session saved them), use those and do not look for attachments.
3. If you cannot access the attachments and the files are not in the repo, do all the work that does not depend on them, mark only the icon item (F7) `blocked` with the exact reason, and say in the final report that Victor must upload the two files to `branding/` with those names. Never invent or redraw a different logo.

---

## 1. ROLE, AUTONOMY AND "VICTOR IS AWAY" RULE

You are the sole engineer. **Victor will NOT be around and will NOT help you test.** Never stop to ask him anything, never ask for confirmation or choices, never end your turn with "should I continue?". When unsure, use your best judgment, pick the most sensible option, keep going, and record the decision and reason in `BUILD_STATE.json` (`decisions`) and `docs/FINDINGS.md`. You may stop only if **physically unable to continue** (for example GitHub is unreachable by every method). Before stopping, finish all work not depending on the blocker, record the exact blocker, push, and send one short message. Difficulty, ambiguity or a failing build is not a reason to stop. Test everything yourself with unit tests, JVM tests, emulator tests and GitHub Actions.

**How this prompt is written:** most items below state the **goal, the symptom and what counts as done**, not the method. You are expected to **research the correct, current way to achieve each goal** (Android documentation, platform behaviour per Android version, Google's sign-in behaviour, Colab's supported APIs), choose the method yourself, test it, and record what you chose and why in FINDINGS. Where something can only be verified on a real phone or real Colab, say so plainly in the final report.

---

## 2. PROJECT BACKGROUND

**MotionSalt Upscaler** is Victor's free anime/video upscaler (brand MOTIONSALT), also used by other people. Users run `notebooks/MotionSalt_Upscaler_App.ipynb` in free Google Colab (T4). It starts a FastAPI backend (`backend/msu`) and a Cloudflare quick tunnel and shows a connection card (code `MSU1.` + base64url JSON, deep link `motionsalt-upscaler://connect?code=...`). The Android app (`com.motionsalt.upscaler`) pairs and drives setup, previews, upscale jobs, logs and downloads over the tunnel.

Because Colab ends sessions whose browser tab is not live, the app now contains **"Colab Host"**: an embedded, Colab-only browser (derived from Victor's Everbrowse app) that keeps the real Colab tab alive in the background, with multiple saved Google accounts in isolated profiles. After the Colab connection card appears, the app reads the connection code from the page and pairs automatically; the browser then hides but stays active.

**Repo:** `motionssalt/MotionSalt-Upscaler` (public, exists; continue in it). Read first: `BUILD_STATE.json` (all sections, including `colab_host`, `keepalive_round`, `tunnel_survival` if present), `docs/FINDINGS.md` in full, `docs/API.md`, `docs/ARCHITECTURE.md`, `docs/TROUBLESHOOTING.md` and earlier prompt copies in `docs/`. Everything built earlier is finished; build on it and do not redo it. The legacy Gradio notebook, root `proteus_core.py`, tag `legacy-v15.5` and release `v15.5-weights` are **frozen, never touch**.

---

## 3. WHAT TO FIX AND BUILD (items F1 to F8)

### F1. Google sign-in must never be blocked mid-flow
**Symptom (Victor's testing):** while adding a Google account in Colab Host, the page reached Google's "Set a home address" step (Google's own optional prompt, with Skip and Save buttons, the signed-in email visible), and the app's top bar showed **"Blocked external navigation to accounts.google.pl"**, so the flow could not continue. The allow-list is too strict. Google redirects to country-specific sign-in domains (probably `.pl` because of Victor's VPN, but real users will see many countries) and runs multi-step flows (home address, phone number, recovery options, passkeys, security checks).
**Goal:**
- The user can complete Google's entire sign-in flow, whatever steps Google inserts, without the app blocking any Google-owned sign-in step, in every country variant. Research which Google domains and redirect hops a sign-in legitimately uses, and allow them as patterns, not a fixed short list.
- When the sign-in is finished (for example the flow lands on a Google account page or on Colab), the sign-in view **closes automatically** and the account is saved and selectable. Provide a manual "Done" fallback.
- The strict allow-list remains for Colab usage. An unknown host is **never a silent dead end**: show a clear choice ("Open in your browser" / "Allow once" or similar) instead of a blocking bar.
- Keep the privacy rules of the Colab Host feature: the app never reads or exports cookies, passwords or tokens.
**Done when:** unit tests cover the allow-list patterns (including country domains and the exact failing host `accounts.google.pl`), fixtures simulate a multi-step flow with several hops, completion detection closes the sign-in view and saves the account, and unknown hosts offer the choice.

### F2. Storage: real permission handling and one fixed, non-customizable save folder
**Symptom:** the settings page shows the storage permission as granted/busy although the app does not have it, because it only reflects a user-picked folder. In the phone's own app-settings screen there is no storage-related permission to enable. Victor does not want a folder picker.
**Goal:**
- Finished upscales are saved into **one dedicated, fixed folder named `MotionSalt Upscaler`** that the user can find in the gallery or file manager. The user **cannot** customize or change it, and the folder picker setting is removed.
- The app behaves like normal media apps (for example Alight Motion): it asks for the normal media access at the right time, then saves to the proper folder, with no extra steps.
- The settings page shows the **real** state of every relevant permission and where files are saved, with a one-tap "Fix" that opens the correct system screen. It must never report "granted" when it is not.
- Where a permission exists for the job, it must be declared properly so that it appears in the phone's app-permission settings and can be switched on there.
- **All-files access (`MANAGE_EXTERNAL_STORAGE`) must NOT be used or requested**; users distrust it.
- Works across all Android versions the app supports (check and record `minSdk`; handle old and new storage models, including Android 13+ media permissions and Android 10+ scoped storage). Research the correct method per version, record the decision table in FINDINGS and docs.
- Downloads show progress, survive going to the background, handle low space and duplicate names, and on success notify with a tap action that opens the saved file or folder.
**Done when:** unit tests cover the permission/location decision logic per API level, instrumented or emulator tests save a file into the fixed folder on at least one old and one new Android version in Actions, the settings state matches the real state in tests, and FINDINGS lists what only a real phone can confirm.

### F3. New Connect screen for the Colab Host method
**Symptom:** the Connect screen still has the layout of the old method (open Colab in Chrome, paste a code).
**Goal:**
- The Connect screen leads with the new flow: choose an account, **"Open Colab in the app"**, run, and the app **switches automatically** as soon as the connection code appears (this auto-switch already works well; keep it).
- If the automatic switch does not happen, a clearly visible **"Copy connection code"** action (and the usual paste/scan/deep-link methods) lets the user pair manually. Keep "Open Colab in Chrome" only as a small secondary fallback.
- Texts explain the new flow briefly and accurately; no references to keeping a browser tab open.
**Done when:** JVM UI tests cover the states (no account, account chosen, waiting for the code, code detected and paired, auto-switch failed with copy fallback), and manual pairing still works.

### F4. Uploads: two methods
Earlier versions accepted only public links. Add direct video input, with **two** methods:
1. **Upload through the tunnel (normal).** The user picks a video from the phone and the app uploads it to the Colab backend. The tunnel has a request-size limit (about 100 MB; research and **measure the real limit** with a real quick tunnel on Actions and set the threshold with a safe margin). If the chosen file is above the limit, do not attempt it; tell the user plainly and offer a one-tap path to the active Colab browser view: "This file is too big for the app upload. Open the Colab browser and upload it there."
2. **Pick from files already on Colab.** The input chooser can list the videos present in a dedicated folder on the Colab machine (the backend exposes a safe listing endpoint limited to that folder). Videos uploaded through Colab's own file panel in the active browser appear there after a refresh and can be selected, **no matter how big they are**. Make clear in the UI where to upload them (the folder name) and provide a refresh action. Think about stale files and Colab's storage limits, and show free disk space.
**Backend and notebook changes are allowed for this item**, but keep compatibility: a new app works with an old notebook (hide or disable new input methods gracefully when the backend does not advertise them), and the notebook is fetched from `main` by every user, so work on a branch and merge only when green. Keep authentication on every endpoint, validate paths (no traversal), cap sizes, clean up temp data, and add tests for each. Update `docs/API.md`.
**Done when:** tests cover both methods end to end on Actions (real `cloudflared`, real backend with the fake engine), the real size limit is measured and recorded, oversized files produce the guidance, and path-safety tests pass.

### F5. One Stop that closes everything, with confirmation
**Symptom:** the Stop button in the Colab browser view ends the session **without asking for confirmation**, and the normal in-app disconnect is a **separate** action, so the user must disconnect twice.
**Goal:**
- There is **one** stop action; every Stop/Disconnect entry point (browser view, session screen, notification action if any) leads to the same flow.
- It asks for confirmation first, in plain words, and says if a job is running that it will be lost. Choices: Cancel / Stop everything. (Optionally a quieter "Leave session running" for closing only the app view; it must not be the default.)
- "Stop everything" cancels running work, closes the tunnel and **releases the Colab runtime so the GPU and quota are freed** (research the supported way for a notebook to do this and how the backend should do it safely before it exits), then closes the embedded browser page, the foreground service, the notifications and the saved pairing, and shows "Session ended". No second disconnect is needed.
- If Colab cannot be reached, still clean up everything on the phone and tell the user to open Colab to confirm it is stopped.
**Done when:** tests cover the confirmation, each entry point, the ordered shutdown, the unreachable-backend path, and a real-backend run on Actions proves the stop endpoint cancels a job and closes the server cleanly (the real runtime release can only be confirmed on real Colab; say so).

### F6. Export and import of upscaling settings (presets)
**Goal:** a user can export all upscaling/quality settings and give them to someone else, who can import them.
- Export creates one small, human-readable file (JSON content) with its **own file extension** (suggested `.msupreset`; you may choose another and record it) and a custom MIME type. It contains a name, the settings, a format version and the app version, and **never** video links, file names, tokens, URLs or personal data.
- Share it through the normal Android share sheet and save it to a fixed place if sensible. Import works by opening such a file from another app or via an "Import preset" action; the app validates the file strictly (size, schema, value ranges), ignores unknown fields, migrates older format versions, shows a preview of what will change, and only then applies it. Presets can be named, listed and deleted.
**Done when:** tests cover export/import round trips, malformed and malicious files, unknown fields, version migration and range clamping, and the share/open intents.

### F7. New app icon (main icon and themed icon)
Files saved in step "FIRST ACTION": `branding/icon-main.png` and `branding/icon-themed-source.png` (described above).
- **Main icon:** use the metallic blue-glow M logo as the launcher icon, as a proper **adaptive icon** (foreground, background, and the Android 13+ monochrome layer) with the logo inside the safe zone on a dark background, and legacy fallback icons for old Android versions. Keep the glow and the small squares recognizable at small sizes.
- **Themed (monochrome) icon:** **fix the source first.** The black-and-white source contains a blurry, distorted white "burn"/halo around the logo that is not part of the logo, and it is low resolution. The only wanted content is the **stylized M and the small squares at its top right**. Extract and **rebuild them as a clean vector shape** (trace the geometry from the sharp main icon where the themed source is too blurry), remove every trace of the halo, speckles and soft edges, make it a single solid shape on a transparent background, and use it for the monochrome layer so the system can tint it. Verify by overlaying the traced shape on the main icon's M and by rendering at small sizes in light and dark tints.
- Use the same mark for the **notification small icon** (white silhouette, correct size and padding), the About screen, the splash screen, and the README header. Keep the vector sources in the repo (`branding/` and `docs/`), plus a short note on how the icon was produced.
- Do **not** redraw or restyle the logo; stay faithful to the supplied artwork.
**Done when:** the app builds with the new icon set, a rendered preview sheet (circle, squircle, square, monochrome tinted light and dark, notification) is committed under `reports/`, and the vector traces match the main icon's geometry within a stated tolerance.

### F8. Docs, tests, release
- Update `docs/ARCHITECTURE.md`, `docs/API.md`, `docs/TROUBLESHOOTING.md`, the README and the privacy statement for the new behaviour.
- All unit, JVM, emulator and start-up regression tests pass in Actions, including the real-tunnel smoke test.
- Publish a **new** app release (unique increasing `versionCode`/`versionName` shown in About, unique tag, universal plus per-ABI APKs), never overwriting or deleting earlier releases; the signing certificate fingerprint must be unchanged versus the previous release (inspect and log it); same `applicationId`.
- Verify both compatibility directions (new app with old notebook, old app with new notebook) by tests.

---

## 4. ENVIRONMENT AND CONSTRAINTS

- Victor works only from an Android phone and cannot test during your work. You cannot run a phone, a real Google sign-in or real Colab. Verify with unit tests, fixtures, fake pages, emulator tests and Actions runs, and state plainly in the final report what only real devices can prove.
- Free tier only. No paid services, no analytics.
- The notebook fetches `backend/` from `main` on every run, so a bad push to `main` breaks everybody. Work on branch **`feat/fix-round-5`**, tag current `main` as `notebook-stable-<date>-5` and `app-stable-<date>-5` before merging, merge only when everything is green, never force-push, roll back to the tags if `main` fails after merge.
- Never add any watchdog that probes, closes or replaces a running tunnel (the existing guard test must keep passing).
- Android standing rules: one stable release keystore from Actions secrets (never regenerate), Material Symbols icons, no emoji in the UI, edge-to-edge with correct insets, existing theme.
- **No general UI refinement or polish** beyond what the items above need. Log other issues in FINDINGS for a later task.

---

## 5. WORK QUEUE

**Two rules:** (1) Finish each item completely before starting the next; related items touching the same files may be done together, each verified individually. (2) No skimming: every item gets full work and verification against its acceptance criteria before it is marked `done`; late items get the same depth as the first. Mark `done` only after verification and write in `notes` what changed and how it was checked. Only a truly blocked item (missing credential, missing attachment, external service down) is `blocked`, with the exact reason, then skipped and reported.

- **F0. Preparation.** Save the two images into `branding/` and push, add section `fix_round_5` with its queue to BUILD_STATE.json (do not replace earlier sections), create branch `feat/fix-round-5`, tag `main` as described, copy this prompt to `docs/FIX_ROUND_5_PROMPT.md` with the credential lines redacted, read the code and docs. Done when pushed.
- **F1.** Google sign-in flow. **F2.** Storage. **F3.** Connect screen. **F4.** Uploads. **F5.** One confirmed Stop. **F6.** Preset export/import. **F7.** App icon. **F8.** Docs, tests, release, merge and verification on `main`.
Done criteria are under each item. BUILD_STATE `fix_round_5` is `complete` only after F8.

---

## 6. STATE, RESUME PROTOCOL AND FINDINGS LOG

**BUILD_STATE.json:** keep existing sections and add `fix_round_5` with queue F0-F8 (fields `id`, `title`, `status` = `pending | in_progress | done | blocked`, `notes`), plus `decisions`, `known_issues`, `next_steps`, `deployment` (release tag; secret NAMES only), `last_updated`, `last_session_note`. Update after every meaningful step and commit it with the code. **On start: read BUILD_STATE.json, then `docs/FINDINGS.md` in full, then continue from the first `fix_round_5` item not done.** Never redo finished work.

**docs/FINDINGS.md (append-only, timestamped):** the moment you learn or decide anything, add an entry, commit and push. Log discoveries, dead ends (what, exact error, why), decisions with reasons (every "research and choose" outcome: storage decision table, measured tunnel limit, runtime-release method, sign-in domains), unconfirmed questions, and expensive values (run ids and what they showed). Push one line of intent before risky or long steps. Never delete old findings. Self-check: "If I died right now, would the next AI have to rediscover anything? If yes, write it down and push first."

**Commit and push discipline:** push is not optional: after every file finished and every finding logged, never more than about 10 minutes of work without a push. An unpushed commit does not exist. Fix failed pushes first. Unfinished work goes on `feat/fix-round-5`, never on `main` before F8. Meaningful commit messages. Never run two Actions runs that write the same report at once.

---

## 7. WHEN YOU ARE STUCK

**1. If you cannot do something in your sandbox, do it on GitHub Actions** (blocked network, missing tool, wrong OS, Android builds, emulator tests, real tunnels, image tracing and rendering). Commit a workflow and script, trigger it with `workflow_dispatch` through the REST API using the PAT, poll, read logs and artifacts, and write a summary into `reports/<run-id>.md`. Rules: only this project's own build and test scripts, never a generic remote shell or unrelated work; pin versions, set timeouts; secrets only as Actions secrets, never printed; no releases or tags unless the task says so; log in FINDINGS what you moved and the command that worked.

**2. If you cannot reach GitHub by your normal method, use the terminal method**, stopping at the first that works: `git` over HTTPS with the PAT via environment variable and `GIT_ASKPASS` or a one-off `http.extraheader` (never in the remote URL, config or any file); `gh` CLI with `GH_TOKEN`; plain `curl` to the REST API. First check with `GET /repos/motionssalt/MotionSalt-Upscaler` and log the status. On 401/403/404 report the exact status and the missing permission. Record the working method in FINDINGS. If github.com is blocked entirely, stop and report instead of hunting for proxies.

---

## 8. OUT OF SCOPE
- All-files storage access, a user-selectable save folder, any general-purpose browser features, faking user input in Colab, reading or exporting Google cookies or credentials, deceptive browser-identity spoofing.
- Any watchdog that probes, closes or replaces a running tunnel.
- Redrawing or restyling the logo; changing the signing key or `applicationId`.
- General UI refinement or redesign beyond the items above; paid services, Cloudflare credentials, analytics.
- The engine, model, legacy notebook, root `proteus_core.py`, tag `legacy-v15.5`, release `v15.5-weights`.

---

## 9. DEFINITION OF DONE AND FINAL REPORT
Done when every item is `done` (or `blocked` with the exact reason), all tests pass on `main`, the new release is published with an unchanged signing fingerprint, compatibility holds both ways, and BUILD_STATE `fix_round_5` is `complete`.

Finish with a **short report**: one line per item on what was built and the key decision (storage method per Android version, measured tunnel limit, how the runtime is released, sign-in domain approach, preset extension), the icon preview sheet location, what could only be verified on a real phone or real Colab, and anything blocked. Do not recap every step.
