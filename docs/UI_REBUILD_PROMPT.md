# UI REBUILD PROMPT: MotionSalt Upscaler (Android app + Colab connect card)

You are a stateless AI builder with full autonomy. Everything you need is in this document and in the GitHub repository named below. You have no memory of earlier sessions. Continuity lives in the repo (`BUILD_STATE.json`, `docs/FINDINGS.md`). Read this whole document once, then start.

**This is a UI rebuild task.** It is deliberately separate from the earlier build. The app's functionality already exists; its interface is rejected and must be **thrown away and recreated from scratch**, designed from research, documented first, then implemented from the documentation.

---

## STEP 0: CREDENTIALS (read first)

```
GITHUB_PAT   = [REDACTED]
GITHUB_OWNER = motionssalt
```

- Nothing in this task deploys to Cloudflare Workers/Pages/D1, so there are deliberately **no Cloudflare credentials**. (The Colab backend uses a free anonymous Cloudflare quick tunnel that needs no account.)
- Use `GITHUB_PAT` to push to the repo, create tags and Releases, and read Actions logs. The Android signing keystore and its secrets **already exist as GitHub Actions secrets**: reuse them, never regenerate, never print them. Never commit a secret, keystore, token or personal data (the repo is **public**). Never write secret values into `BUILD_STATE.json`, docs, logs or workflow output (names only).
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
- Never add features to it, never use it to preview or mock the work, and never add other files whose only purpose is previewing. The only deliverables are commits in the repository and GitHub Releases. Spend all your effort on the task itself. (The Android app's own UI, and the Colab card, are the real product of this task and are not the host front-end.)
- If a host default conflicts with this rule, this rule wins, but never leave the host without a front-end.

---

## 1. ROLE, AUTONOMY AND "VICTOR IS AWAY" RULE

You are the sole engineer and designer. **Victor will NOT be around to check on you. Nobody will answer questions while you work, so do not stop to ask him anything.** Finish the whole job from start to end without pausing. Do not ask for confirmation, clarification or choices, and do not end your turn with "should I continue?" or "which do you prefer?". Whenever you are unsure, use your own best judgment, pick the most sensible option, keep going, and record the decision and your reason in `BUILD_STATE.json` (`decisions`) and `docs/FINDINGS.md`.

You may stop only if you are **physically unable to continue** (for example a required credential is missing and nothing else can be done, a service you depend on is down, or GitHub cannot be reached by any method). Before stopping, do every piece of work that does not depend on the blocker, record the exact blocker in BUILD_STATE.json, push it, and then send one short message saying what is blocked and what Victor must do. Difficulty, ambiguity, a failing build or a long task is **not** a reason to stop.

---

## 2. PROJECT BACKGROUND

**MotionSalt Upscaler** is Victor's free anime/video upscaler (a free Topaz Video AI alternative for people with no PC). A user opens a Colab notebook that starts a small FastAPI server and a Cloudflare quick tunnel, then an **Android app** pairs with it and does everything: runs the slow setup step by step, loads a video from a **public link** (no uploads exist), shows a test-frame **preview**, upscales with the full settings set, shows detailed live logs, keeps progress in a notification, and downloads the result (or creates an optional temp link). The model is a rebuild of the open-source Proteus V3 (V15.5) by Hugging Face user `legend2008`; keep that credit in the About screen. It is a MOTIONSALT project (Victor is a solo developer and motion designer who works only from an Android phone). It may be shared with other people later, so it must feel like a polished public release.

**Repo:** `motionssalt/MotionSalt-Upscaler` (public, already exists; **continue in it**). The app is in `app/` (package `com.motionsalt.upscaler`, current version about 1.0.9), the backend in `backend/`, the new notebook at `notebooks/MotionSalt_Upscaler_App.ipynb`. The legacy Gradio notebook and the root `proteus_core.py` are **frozen: never touch them**, nor the release `v15.5-weights`.

**First, read these in the repo** (they are the truth about what exists): `BUILD_STATE.json`, `docs/FINDINGS.md` (in full), `docs/BUILD_PROMPT.md` (the original build brief), `docs/API.md`, `docs/ARCHITECTURE.md`, `docs/DECISIONS.md`.

---

## 3. WHAT VICTOR SAID AND WHAT HE SAW (evidence)

Victor installed and tested the app (about v1.0.9) on his phone (Tecno/HiOS, Android, dark mode) and ran the Colab cell in Brave. His verdict, in his words: **"the UI is terrible"; "I don't settle for less"; "everything must look premium"**. He wants the app to look clean, modern, industry-standard and Material 3 Expressive, ready to release publicly, including how **disconnect/logout**, **loading** and **everything in between** look. **"I don't want anything in this UI to be fixed, I need it to be recreated."** Nothing visual from the current UI is to be preserved.

You cannot see the chat screenshots, so here they are in words:

**Screenshot 1, app "Session home + Setup" screen (dark):**
- A giant plain-text title "MotionSalt Upscaler" at the very top, with text **touching the left screen edge** (no horizontal padding, no edge-to-edge insets handling).
- Unstyled lines of text as "status": "Colab session connected", "GPU: Tesla T4 · 15360 MB", "Setup: running", "Engine: unloaded".
- Two plain outlined buttons: "Pair a different session" and "Run Colab self-test".
- **Two separate rows of chip-style tabs**: one row "Setup / New job / Jobs" and a second row "Setup / Logs". Duplicated and confusing navigation.
- A "Colab setup" heading with a thin, strange segmented progress line, then a list of **plain text rows**: "Detect GPU — done · 100%", "Detect GPU complete in 0.04s", "Warm pip cache — done · 100%", "Install dependencies — running · 28%" with tiny sub-rows ("numpy: skipped", "opencv: skipped", "tensorrt cu12: running", "tensorrt: pending", "onnxruntime gpu: pending", "utilities: pending", "pycuda: pending"), then "Verify ffmpeg / Download weights / Check engine / Warm up model — pending · 0%".
- Raw debug-like footer lines: "Latest: INFO:wheel-stub:Downloading wheel tensorrt_cu12_libs-10.16.1.11-py3-none-manylinux_2_28_x86_64.whl" and "working: dependencies | last output 22s ago | GPU 0%".
- Below: "Appearance" with Dark / Light / System chips, "Background monitoring" with green text "Battery restriction exemption enabled", a plain-text HiOS/XOS tip about Auto-start in Phone Master and locking in Recents, and "Version 1.0.9". No cards, no icons, no visual hierarchy: it looks like a developer debug screen.

**Screenshot 2, the Colab connection card (Brave on Android, Colab dark theme):**
- The form shows two default fields ("ref" = main, "tunnel_provider" = cloudflare) and "Show code". Output lines "API dependencies ready after 0.8s", "Backend source ready after 0.8s".
- The card is a plain box titled "MotionSalt Upscaler — connected" with the text "Open the Android app or scan this QR code. Keep this cell running."
- "Continue to App" is a thin outlined link and "Open directly" is another small link; both look like plain links, not buttons.
- A **very large white-background QR code** dominates the card. (Note: scanning a QR shown on the same phone is impossible, so the QR is nearly useless for a phone-only user; the one-tap button must be the hero.)
- The connection code `MSU1.eyJ2...` sits in a truncated default text box with a default grey "Copy code" button, and a hint line is cut off at the bottom ("If opening or copying is blocked, scan...").
- Unstyled, no hierarchy, no states (starting, connecting, error), nothing that signals quality.

**Screenshot 3, app "New job" screen:**
- Same duplicated tabs at the top ("Setup / New job / Jobs"). Heading "New job". An outlined text field "Public media link" containing a Google Drive link. Buttons "Paste" (outlined) and "Load source" (filled, mint).
- "Source: ready" with a full-width progress bar, then plain text "720 × 800 · h264 · 26492 KiB", then "Frame time 0.00 s" and a slider that looks broken (a thin vertical bar at the left end, then a flat track).
- A small portrait frame thumbnail, then "Preview" and "Start job" buttons, then "Settings" with "Reset defaults", a "Preset name" field and flat "Save / Rename / Delete" text buttons. No grouping, cards or visual structure.

**Functional problems Victor reported (these are bugs, not only looks):**
1. **Frame preview is invisible.** When he taps Preview, he **cannot see the previewed frame**: no result image appears. Treat as a bug: find the root cause, fix it, and add a regression test.
2. **No loading states anywhere.** Taps, source loading, preview, setup transitions, job start, and reconnects show no loading feedback. Every async action needs a designed loading state.
3. **The logger is terrible** and must be rebuilt.
4. **There is no persistent notification that keeps the app alive.** The app only shows a progress/loading notification during work. Victor requires a **persistent foreground-service notification for as long as a Colab session is connected**, so Android does not kill the app (details in 6.9).
5. Many parts of the UI "are not functioning" in his words: while rebuilding, test every control end to end against `docs/API.md` and fix whatever is broken (root cause for each, logged).

---

## 4. ENVIRONMENT AND CONSTRAINTS

- Victor works **only from an Android phone**. Everything is built, signed and released by **GitHub Actions**; he installs APKs from the repo's Releases page. You cannot run a phone, a T4 GPU or Colab. Verify with unit tests, Compose UI tests, **JVM screenshot tests** (Paparazzi or Roborazzi, rendered in Actions), a fake backend for the app, and careful review. A failing Actions build must be fixed before moving on.
- Free tier only. No paid services. No analytics, no accounts.
- **Lightweight apps:** do not add dependencies without a clear reason. Prefer official AndroidX/Compose/Material libraries. Log each new dependency and why.
- Colab's output area is a sandboxed iframe on a phone-width browser. The notebook card must be self-contained HTML/CSS/JS (no external network assets, no web-font downloads: use system fonts and inline SVG).
- Android release rules from the original build still hold: unique, increasing `versionCode`/`versionName` (`1.0.<build>` or higher, shown in About), a unique tag per release, **never overwrite or delete earlier releases or assets** (and never touch `v15.5-weights`), the same stable keystore and `applicationId` so builds install over each other, universal APK plus per-ABI APKs as release assets.
- Optional, non-blocking: if your PAT also has read access to `vjumbo264/forgebuild` (Victor's personal APK-factory repo), read its Engine conventions (Material 3 theme with dynamic colour and dark mode, Material Symbols icons, adaptive icon generator, permissions module, lean Gradle/R8) and **align with them where they do not conflict with this document**. If you cannot read it, skip this silently and record that in FINDINGS. This app is **not** part of ForgeBuild.

---

## 5. WHAT TO KEEP AND WHAT TO THROW AWAY

- **Throw away completely:** every existing Compose screen, composable, layout, theme, colour, typography, icon usage, navigation structure and string presentation in `app/`. Delete the old UI code (do not leave dead code or "legacy UI" behind). Do not port old layouts. The new UI is designed from the documentation, not from the old code.
- **Keep (functionality, not looks):** the networking layer, models, session/pairing logic, WebSocket client with `seq` replay, foreground service and download logic, settings schema handling, preset storage, notification plumbing, and their tests, unless you find a bug. You may refactor these only as needed to feed the new UI cleanly (for example expose clean UI state holders); log such changes.
- **All current functions must still exist** in the new UI: connect (Go to Colab button, paste connection code, scan QR, deep link `motionsalt-upscaler://connect?code=...`, last session reconnect), session home, setup steps with retry, new job (public link, source download progress, source info, frame scrubber, preview with before/after, settings built from `/capabilities`, user presets), job screen (stages, progress, fps, ETA, GPU stats, activity indicator, pause/resume/cancel), logs (full history, filters, search, copy/share/export, local persistence), results (Media3 streaming player, direct download via Storage Access Framework, **optional "Create temp link"** with copy/share), job history, self-test, appearance (dark/light/system), battery-exemption status and OEM guide, About (version, credits to `legend2008`/Proteus V3, license note).

---

## 6. THE WORK, IN THIS ORDER

### Two rules, in plain words
1. **Finish each item completely before starting the next.** Never start item N+1 while item N is half done and never hop between unrelated items. Related items that touch the same files may be done together, but each is verified individually.
2. **No skimming.** Every item gets full, proper work: understand it, implement it thoroughly, verify it against its acceptance criteria, fix what turns up, then mark it `done`. Late items get the same depth as the first.

Only mark an item `done` after it is verified; write in `notes` what changed and how it was checked. Only a truly blocked item (missing credential, external service down) is `blocked`, with the exact reason, then skipped and reported.

### U0. Preparation
Create a new section `ui_round_1` with its own `queue` in BUILD_STATE.json (do not replace earlier sections), push it as the first commit, and add a first FINDINGS entry. Copy this document to `docs/UI_REBUILD_PROMPT.md`. Read the repo files listed in section 2. Record in FINDINGS: the current app structure, which parts are UI and which are logic, the Compose/Material3 versions in use, and the min/target SDK.
**Done when:** the state section and prompt copy are pushed and the inventory of UI vs logic code is in FINDINGS.

### U1. RESEARCH (before any design or code)
Research how to build a **clean, premium, industry-standard Android interface** in 2026. You must use your web search / fetch tools if you have them; if you have none, use the GitHub Actions fallback to fetch pages (section 8) or work from your best knowledge and clearly mark every claim as "from memory, unverified". **Verify what is current today**; versions, component names and stability change.
Research at least:
- **Material 3 Expressive**: Google's official guidance (`m3.material.io`, the Material Design blog and Android Developers guidance), the expressive motion system (spring-based motion), expressive shape (shape morphing, a richer shape set), expressive typography, colour usage, and the new expressive components (for example loading indicator, wavy progress indicators, button groups, split buttons, floating toolbars, FAB menu, and updated navigation components). Find out **which of these exist in the current `androidx.compose.material3` releases, which are experimental/alpha, and how to enable them** (for example `MaterialExpressiveTheme`, `@ExperimentalMaterial3ExpressiveApi`), and decide, with reasons, whether to use alpha artifacts or build the expressive look on stable components with custom shapes/motion.
- Official Material 3 design kits and guidance: colour roles and dynamic colour, tonal elevation, typography scale, shape scale, spacing/layout grid, adaptive layouts and window size classes, navigation patterns, accessibility.
- Reference implementations and widely-recommended resources: Google's official Compose samples (for example Now in Android, the Material 3 Compose samples), Android Developers design and "UI/UX" documentation, the Material Theme Builder, Material Symbols, well-regarded community resources and talks on premium-feeling Compose UIs, and highly rated Material 3 apps (Google Pixel apps, Files by Google, Google Photos, and others). **Study principles, patterns and motion; do not copy any app's assets, branding or code.**
- Specific topics: a long-running task / progress app pattern (status hero, stage stepper, live activity indicator), **loading states** (skeleton/shimmer placeholders, expressive loading indicator, progress that never looks frozen), empty and error states, a high-quality **log viewer** (dense but readable, monospace, level colours, grouping, filtering, smooth for tens of thousands of lines), image **before/after comparison** sliders, video result players, onboarding and permission request screens that feel premium, **foreground-service notification design** (ongoing, progress style, actions), splash screen API, themed (monochrome) adaptive icon, predictive back, haptics, edge-to-edge, motion and transitions (shared-element, container transform), dark and light polish, large-font and TalkBack accessibility.
- For the **Colab card**: modern, accessible HTML/CSS card design for a phone-width sandboxed iframe, light/dark theming that follows the notebook (CSS variables, `prefers-color-scheme`), buttons that read as buttons, animation without libraries, clipboard-copy feedback, and deep-link/`intent://` button reliability.
Write everything you learn to **`docs/UI_RESEARCH.md`**: for each topic, the sources (titles and URLs), the key findings in your own words (never paste long copyrighted text), and what you decided to adopt and why. Record dead ends in FINDINGS as you go.
**Done when:** `docs/UI_RESEARCH.md` is committed and pushed, covers every topic above with real sources (or flags unverified claims), and contains an explicit "Adopt / Reject" table.

### U2. DESIGN DOCUMENT (the gate: no UI code before this is pushed)
From the research, write **`docs/UI_DESIGN.md`**: the complete design specification for the new app and the Colab card, detailed enough that another AI could implement it exactly without seeing any picture. Include:
- **Design principles** and the personality of the product (premium, calm, confident, fast; a tool for video people).
- **Design tokens:** colour roles for light and dark (seed colour and how it was chosen, with exact hex values; a dynamic-colour toggle default and fallback), type scale (families, sizes, weights, line heights; a monospace for logs), shape scale (corner radii, expressive shapes), spacing scale, elevation/tonal surfaces, iconography rules (Material Symbols, weight/fill, no emoji anywhere), motion specs (durations, springs/easings, which transitions use which), haptic map.
- **Component library:** every reusable component with variants and states (buttons incl. button groups, cards, chips, status pills, stepper rows, progress indicators incl. wavy/expressive, skeleton loaders, snackbars/toasts, bottom sheets, dialogs, empty/error state blocks, log row, before/after slider, frame scrubber, stat tiles).
- **Navigation:** one clear structure (for example a bottom navigation bar or navigation rail on larger screens, with Home, New job, Jobs, Logs and a settings/about entry; predictive back; no duplicated tab rows), and the connect/disconnect flows.
- **Every screen**, each with: purpose, layout described precisely (and an ASCII wireframe or an SVG saved under `docs/ui/wireframes/`), every state (first-run, loading/skeleton, empty, populated, error, offline, **session dead**, in-progress, done), interactions, animations, microcopy (exact strings), and accessibility notes. Screens: onboarding and permissions (notifications, battery exemption, with a premium look), Connect (Go to Colab hero with a 3-step guide, paste code, scan QR, deep link, recent session), Session home (status hero with GPU and engine, quick actions, active job card), Setup (a stepper with an overall progress hero, per-step cards with sub-steps, speed and current action, live log peek, retry), New job (link input, source card with metadata, frame scrubber, preview with before/after, settings in tidy collapsible groups, presets), Job (stage stepper, big progress, fps/ETA/GPU tiles, activity indicator, latest log line, controls), Logs, Result (player, Download, Create temp link with its progress/link/expiry/copy/share), Jobs history, Settings/About (appearance, battery/background status and OEM guide, self-test, disconnect, credits, version), **Disconnect/"Pair a different session"** (a designed confirmation sheet and a calm end state), and **session-ended** (friendly recovery).
- **Loading and progress system:** a catalogue of exactly which loading treatment is used where (skeleton, expressive loading indicator, determinate wavy progress, indeterminate), so that **no async action ever shows nothing**, including taps (instant pressed/disabled/spinner feedback), source loading, preview rendering, setup transitions, job start, reconnect, and log history loading.
- **Notifications:** designs for the persistent session notification (idle, setup running, job running with progress bar plus latest log line, session lost/reconnecting, done) with channel names/importance, icons, colour, and actions (Open, Cancel, Disconnect).
- **Colab connect card spec:** layout, states (starting with a step list, tunnel connecting, connected, error with retry), light/dark, responsive phone layout, primary "Continue to App" button as the hero, QR demoted into a collapsible "Pair another device" section sized sensibly, code chip with copy feedback, microcopy, accessibility.
- **Log viewer spec:** row anatomy, level colours, source chips, stage headers, heartbeat collapsing, filters, search, jump-to-latest, copy/share/export, empty and loading states, performance requirements.
- **Quality bar and verification plan:** a checklist per screen (spacing on the 4/8dp grid, minimum 48dp targets, contrast, font scaling to 200%, TalkBack labels, landscape and tablet behaviour, dark and light) and how each will be verified (screenshot tests for each screen and state, UI tests, manual review of rendered screenshots).
Commit and push `docs/UI_DESIGN.md` (and wireframes) **before writing any UI code**. Add a short summary of decisions to `DECISIONS.md`.
**Done when:** the design document covers every item above, is pushed, and every screen and every state has exact microcopy and layout.

### U3. Foundation (design system in code)
Delete the old UI code. Build the new theme (colour, type, shapes, motion, dynamic colour toggle), the component library from U2 with previews and screenshot tests, the navigation shell, edge-to-edge and insets handling, splash screen, a proper adaptive and **themed (monochrome) launcher icon**, string resources for all text (no hard-coded strings), and the global loading/empty/error/session-dead state components.
**Done when:** screenshot tests of every component in light and dark render in Actions without errors, the app launches into the new shell, and no old UI code remains.

### U4. Connect, onboarding and session home
Implement onboarding/permission screens, the Connect screen (Go to Colab hero and the 3-step guide, paste, scan, deep link, recent session), Session home, and the designed **disconnect / pair a different session** flow and **session-ended** state. Verify against the fake backend that every path works.
**Done when:** UI tests cover each connect path, disconnect, and session-ended recovery, and screenshots of each state are rendered.

### U5. Setup screen
Implement the stepper with overall progress hero, per-step cards, sub-steps, speed/current action, live log peek, retry, and all loading states. The debug-style raw status line is replaced by a designed activity indicator driven by the watchdog events.
**Done when:** UI tests drive a fake event stream (running, slow, failed then retried, finished) and screenshot tests render each state.

### U6. New job and Preview (includes a bug fix)
Implement link input, source card with metadata, loading states while the source downloads, the frame scrubber (fix the broken-looking slider), and the **Preview** flow: loading state, then a before/after slider that **actually shows the image** (pinch-zoom and pan), clear errors if the preview fails. **Find the root cause of the invisible preview** (check the request and polling flow against `docs/API.md`, the image endpoint, response handling, decoding, state holder, and composition) and write it in the item's notes with a regression test. Settings built from `/capabilities` in tidy collapsible groups; presets (save, rename, delete) with a good presentation.
**Done when:** with a fake backend, a test proves the preview image reaches the screen and is visible, loading and error states render, every settings control type renders, and payloads still match `docs/API.md`.

### U7. Job screen and the persistent notification (includes a bug fix)
Implement the job screen (stage stepper, big progress, tiles, activity indicator, latest log line, controls). Implement the **persistent session notification** (6.9). Verify the service lifecycle.
**Done when:** tests cover the notification state mapping for idle/setup/job/lost/done, service start on connect and stop on disconnect, and the screenshot of the job screen states is rendered.

### U8. Logs
Rebuild the logger from the spec: dense, readable, fast, filters, search, grouping, heartbeat collapsing, jump to latest, copy/share/export, persistence, empty/loading states.
**Done when:** tests cover filtering, search, resume-from-seq, and smooth scrolling with 50,000 lines (benchmark or test), plus screenshots.

### U9. Result, downloads, temp link, history, settings and About
Implement the result screen (streaming player, **Download** and the **optional Create temp link** with progress, expiry, copy and share), job history, and the settings/About screens (appearance, battery and background status with the OEM guide, self-test, disconnect, credits to `legend2008`/Proteus V3, version and license note).
**Done when:** UI tests cover download resume UI states and the temp-link states (idle, uploading, ready, failed), and screenshots are rendered.

### U10. Colab connect card
Redesign the card produced by the backend/notebook per the card spec, including all states and light/dark. Keep the connection-code format, the deep link and all fallbacks unchanged in behaviour. Render the card HTML in a headless browser in Actions at a phone width (about 390px) in light and dark and commit the screenshots to `docs/ui/colab/`; if you cannot view images, assert layout rules programmatically (no horizontal overflow, button sizes, contrast ratios).
**Done when:** the card renders in all states without overflow, "Continue to App" is the hero control, the code chip copies with visible feedback, and the notebook still starts in the original target time.

### U11. Whole-app polish pass inside this task and verification
Walk through every screen and every state in the screenshot set against the quality bar in `docs/UI_DESIGN.md`, fix what falls short, check motion, haptics, font scaling at 200%, TalkBack labels, landscape/tablet layouts, and dark/light. Update the README screenshots and the About screen. Bump the version and publish a Release (unique tag, universal plus per-ABI APKs) per section 4.
**Done when:** Actions are green, the Release exists, the verification checklist in the design doc is fully ticked in `docs/UI_VERIFICATION.md`, and BUILD_STATE `ui_round_1` is `complete` (or lists exact blockers).

---

## 6.9 PERSISTENT SESSION NOTIFICATION (requirement detail)
- From the moment a Colab session is connected until it is disconnected or dies, a **foreground service** shows an **ongoing, non-dismissable-by-swipe notification** so Android keeps the app alive. Create it on connect (not only when a job starts).
- States and content: **Idle** ("Connected to Colab", GPU name, tiny status), **Setup running** (step name, determinate progress, latest log line), **Job running** (stage, determinate progress bar, latest log line, fps/ETA), **Reconnecting/session lost** (clear message and a Reopen action), **Done** (result ready, with Open). Use a low-importance channel for idle and a separate channel for progress so idle does not make sound; use a distinct small icon, colour accent, and actions (Open, Cancel job when relevant, Disconnect).
- Declare the correct foreground service type and permissions for the targeted Android version, handle Android 14/15 foreground-service timeouts and restrictions gracefully (document the choice and the reasons in FINDINGS), keep the partial wake lock only while a job runs, ask for notification permission and battery-optimisation exemption in the onboarding flow, and re-attach to the same session, job and log `seq` after the process is restarted.
- The notification must never show stale data: update at least every few seconds while active and show "last update Ns ago" semantics via the activity state when events stop.

---

## 7. STATE, RESUME PROTOCOL AND FINDINGS LOG

**BUILD_STATE.json:** keep the existing sections and add `ui_round_1` with `queue` items U0-U11 (fields: `id`, `title`, `status` = `pending | in_progress | done | blocked`, `notes`), plus `decisions`, `known_issues`, `next_steps`, `last_updated`, `last_session_note`. Update after every meaningful step and commit it with the code. **On start: read BUILD_STATE.json first, then `docs/FINDINGS.md` in full, then continue from the first `ui_round_1` item not marked done.** Never redo finished work.

**docs/FINDINGS.md (append-only, timestamped):** the **moment** you learn or decide anything, add an entry, then commit and push. Log discoveries (what is UI vs logic, versions, which expressive APIs actually compile, which commands and flags worked), **dead ends and failures** (what you tried, the exact error, why it failed, what to avoid), decisions and assumptions with reasons, open questions marked unconfirmed, and exact values that are expensive to find again (URLs, hashes, workflow run ids and what they showed). Before a risky or long step, push one line saying what you are about to do; push the result afterwards. Never delete or rewrite old findings; a wrong finding gets a new entry saying so. Self-check: "If I died right now, would the next AI have to rediscover anything I know? If yes, write it down and push before doing anything else."

**Commit and push discipline:** push is not optional and not "at the end". Commit and push after every file finished and every finding logged, and never go more than about 10 minutes of work without a push. An unpushed commit does not exist. A failed push is fixed (pull/rebase, retry) and its cause logged before anything else. Unfinished work is pushed anyway, on a `wip` branch if it would break `main`. Meaningful commit messages. Each push leaves the repo understandable from BUILD_STATE.json alone.

---

## 8. WHEN YOU ARE STUCK

**1. If you cannot do something in your own sandbox, do it on GitHub Actions.** Typical triggers: blocked network or blocked sites (for example fetching research pages), a missing tool, no emulator, a long or heavy Android build, screenshot rendering, headless-browser rendering of the Colab card. Instead of giving up or asking Victor, commit a workflow and a script to the repo, trigger it (`workflow_dispatch` through the REST API with the PAT), poll the run, read the logs and artifacts, and write a short result summary into the repo (for example `reports/<run-id>.md`) so the next session sees it. Rules: the workflow runs only **this repo's own build, test, render or data-fetch scripts for this project**, never a generic remote shell or command relay and never unrelated work (stay within GitHub's Actions terms); pin tool versions, set a timeout, no pointless loops; secrets only as Actions secrets, never printed; runs like these never create Releases or tags unless the task says so; log in FINDINGS what you moved to Actions and why, plus the command that worked.

**2. If you cannot reach GitHub through your normal method, use the terminal method.** If your host's GitHub connector fails (auth error, tool missing, rate limit, cannot push), switch in this order and stop at the first that works: `git` over HTTPS in the shell with the PAT given through an environment variable and a credential helper or `GIT_ASKPASS` (or a one-off `http.extraheader`), **never** written into the remote URL, git config or any file; the `gh` CLI with `GH_TOKEN` set from the PAT; plain `curl` to the GitHub REST API (contents API for small files, git data API for larger commits, releases API for assets, actions API to trigger and read runs). First check access with a harmless read (`GET /repos/motionssalt/MotionSalt-Upscaler`) and log the status code. On 401/403/404 report the exact status and which permission seems missing (Contents, Workflows, Actions, Secrets, Metadata) and keep doing work that does not need GitHub. Write the working method into `docs/FINDINGS.md`. If the network blocks github.com completely, stop and report instead of hunting for proxies or mirrors.

---

## 9. OUT OF SCOPE
- Any change to the upscaling engine, the model, the legacy notebook, root `proteus_core.py`, or the `v15.5-weights` release.
- New backend features. Only minimal, **backward-compatible** backend changes that the UI strictly needs (and update `docs/API.md`), plus the Colab card redesign.
- Video/image upload (it does not exist and must not be added), accounts, payments, analytics.
- Preserving any part of the old UI.

---

## 10. DEFINITION OF DONE AND FINAL REPORT
Done when: `docs/UI_RESEARCH.md` and `docs/UI_DESIGN.md` exist and were pushed **before** UI code; the old UI code is gone; the new UI implements every screen and state from the design; the preview image shows; every async action has a designed loading state; the persistent session notification works as specified; the logger is rebuilt; the Colab card is redesigned; Actions are green; a Release with signed APKs is published; and BUILD_STATE `ui_round_1` is `complete`.

Finish with a **short report** (a few lines): what was built; the Release/APK URL; where the research and design docs are; anything blocked (exact reason and what Victor must do); and one line of root cause per bug fixed (including the invisible preview). Do not recap every step.
