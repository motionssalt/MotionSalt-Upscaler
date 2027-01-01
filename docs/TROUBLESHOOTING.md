# Troubleshooting the Colab connection

The notebook has **no input fields**: press play, wait about 30 seconds, then tap **Continue to App**. If something goes wrong the cell never shows a Python traceback. It shows a card that says what happened, the likely reason and numbered steps. This page explains each message.

## How the connection is made

1. The cell installs a few packages and downloads the backend from GitHub (`main`).
2. It starts the local API on a free port and checks that it answers.
3. It opens a public address automatically, trying these **account-free** methods in order (there is no provider choice and no token to paste): Cloudflare quick tunnel over HTTP/2 (IPv4), Cloudflare quick tunnel over QUIC, Pinggy, localhost.run. Each attempt has a time limit and backs off between retries.
4. A new address is only shown after it answered a health check through the public address. The check expects HTTP 401, which proves the tunnel reaches the server.
5. The public address is checked only when a tunnel starts. A running tunnel is never replaced. If the tunnel process exits, the notebook opens a new one by itself, shows a new code and tells the app the new address.

The card always names the provider that was used ("Connected through Cloudflare (HTTP/2)"). Pinggy sessions can expire; the notebook reopens a tunnel only after its program has exited.

## The cards

| Card | Meaning | What to do |
|---|---|---|
| Starting (steps, seconds) | Installing packages, downloading the backend, starting the API. A yellow note can say "No GPU found" or that the developer backend setting was invalid and `main` is used. | Wait. |
| Connecting (attempt n of 8, provider) | Trying one tunnel method. | Wait; it moves on by itself. |
| Connected | The address works. Shows **Continue to App**, the code and a QR code. | Tap **Continue to App** or copy the full `MSU1.` code into the app. |
| Could not connect | Every method failed. The card shows the real reason, steps and **Show details** with **Copy diagnostics**. | Follow the steps; send the copied text to the developer if it keeps failing. |
| Session stopped | You stopped the cell. | Run the cell again. |

## "Could not connect": reasons

| Reason shown | What it means | What to do |
|---|---|---|
| Cloudflare refused to open a tunnel for this Colab machine (`rate_limited`) | Cloudflare answered with a rate-limit error (error 1015). Many Colab users share an address. The backup methods also failed. | Wait about 10 minutes and run again, or **Runtime > Disconnect and delete runtime**, reconnect and run again (a new runtime usually has a new address). |
| This Colab runtime could not reach the tunnel services (`network_blocked`) | DNS or HTTPS to the tunnel services failed. | Run again after a minute; otherwise use a new runtime. |
| The fast connection type (QUIC) is blocked (`udp_quic_blocked`) | UDP is blocked and the standard type also failed. | Run again; new runtime. |
| The tunnel program could not be downloaded or started (`binary_invalid`) | The cloudflared download was blocked, incomplete or for another CPU type. The notebook re-downloads and falls back to a pinned version by itself. | Run again; new runtime. |
| The tunnel services did not give an address in time (`no_url_timeout`) | Services were slow or busy. | Run again. |
| A tunnel address was created but it did not reach MotionSalt (`url_unreachable`) | Announced but not answering within about 60 s. | Run again. |
| The secure tunnel did not open (`unknown`) | An error that is not one of the usual ones. | Copy diagnostics and send them to the developer. |
| The local MotionSalt API did not start | The server inside the runtime failed. | Run again; if it repeats, copy diagnostics. |

## Other problems

| Problem | What to do |
|---|---|
| Address announced but the app cannot connect | Make sure the **whole** `MSU1.` code was pasted and the cell is still running. If the card shows a newer code than the one you paired, paste that one. A freshly created address can need a short moment before the phone resolves it; wait 30 seconds and tap Connect again. |
| No GPU | The card warns and continues on the CPU, which is much slower. Choose **Runtime > Change runtime type > T4 GPU > Save**, then run the cell again. Free Colab may not give a GPU. |
| Session ended | Free Colab ends idle or long sessions (typically up to ~12 hours max, or sooner under free-tier idle/GPU caps). Run the cell again and pair with the new code. Files on a terminated runtime may be lost. |
| The app link (Continue to App) is blocked by the browser | Use **Copy code** and paste it in the app, or scan the QR code ("Pair another device"). |
| The cell is stuck at "Starting" | Each stage has a time limit and is retried; after that a card with the reason appears. If nothing changes for 3 minutes, stop the cell and run it again. |
| Download fails or asks for storage access | Outputs always save to **`DCIM/MotionSalt Upscaler`** (visible in both Gallery apps and File Managers). On Android 8–9, allow **Storage** permission when prompted or tap **Fix** on the download card; on Android 10–17 check **Photos & videos / Files & media** in **Settings → Save folder on this phone**. |

## Keep-alive and Colab limits

- **The cell stays running:** While the server is up, the notebook cell stays in the executing state and updates a single status line below the card roughly every 25 seconds (uptime, idle/working, tunnel status, and loop lag). Heavy child work (engine, FFmpeg, pip) runs at reduced CPU priority (`nice`) with capped worker threads so telemetry and control calls stay responsive.
- **No fake activity:** MotionSalt never simulates clicks/keystrokes and does not advise keeping the browser tab open as a workaround.
- **Browserless & long runs:** Free Colab does not guarantee runtime length or background execution when no browser is attached; **Colab Pro+ background execution** is the only Google-supported way to keep long sessions running without an active browser tab.

## Copy diagnostics

The failure card has a **Copy diagnostics** button (inside the card, also under **Show details**). If your browser blocks clipboard access the text is selected so you can use Copy yourself. The text contains: time, Python and platform, backend version, GPU yes/no, stage timings, cloudflared version, **each attempt with the classified failure and the last line of its output**, a network probe (DNS and HTTPS to the Cloudflare quick-tunnel API and GitHub, UDP egress, IPv4/IPv6) and the last lines of tunnel output. It never contains the session token or a connection code (they are redacted before the text is built). Do not edit it into something that includes your code.

## For developers

- The backend version is the constant `REF = "main"` in the notebook cell. Set the environment variable `MSU_REF` to a tag, branch or commit to test another version. An empty or invalid value is ignored (silently falls back to `main`).
- Tunnel & keep-alive code: `backend/msu/tunnel.py` (startup chain, startup reachability proof, re-run registry), `tunnel_bin.py` (binary integrity), `tunnel_diag.py` (classifier, redaction, probe), `colab.py` (session, cards, supervisor), `keepalive.py` (live status line, loop-lag meter), `priority.py` (`nice` + thread caps), `vitals.py` (1-s phone vitals), `failure.py` (messages).
- Tests: `backend/tests` (fake `cloudflared` scenarios, notebook end-to-end with mocked network, vitals & verdict vectors), `scripts/verify_colab_card.py` (renders all cards in Chromium), `.github/workflows/tunnel-smoke.yml` (real tunnels on a GitHub runner), `.github/workflows/keepalive-load.yml` (loaded Docker ipykernel keep-alive verification).
- A GitHub runner is not Colab: a green smoke test is necessary but not sufficient. Colab-specific evidence comes from the diagnostics a user copies.

## "Colab session ended": what the verdict means

The app keeps the last 15 minutes of 1-second Colab vitals locally on the phone (`VitalsStore`), and the Colab black box updates the rendezvous Worker at job boundaries, URL changes, last words, and every 10 minutes. The app concludes the session ended only after last words from Colab, 12 minutes (`720 s`) without a Worker heartbeat (allowing for the 10-minute heartbeat interval plus propagation), or when the rendezvous service confirms expiry/silence—even if you reopen the app after Android killed it in the background. Rules, in order (`backend/msu/verdict.py` and `core/Reconnect.kt`, shared vectors):

| Condition on the last snapshot | Message |
|---|---|
| none received | No signal since HH:MM |
| last words `user_stopped` | The session was stopped from the app |
| last words `sigint` or `cell_interrupted` | The notebook cell was stopped |
| no last words, heartbeat fresh (`< 720 s`), tunnel not alive / alive | The tunnel stopped but your job kept running / Colab is running but the phone cannot reach it |
| out-of-memory seen in logs, memory level critical, or RAM 90 % or more | Colab ran out of memory |
| last words `crash` | The program in Colab crashed |
| last words `sigterm`/`atexit`, or silent while idle | Colab stopped the runtime (idle or usage limit) |
| silent in the middle of a job, nothing else known | No signal since HH:MM |

These are heuristics. **Copy diagnostics** on that screen copies the redacted snapshot combined with the last seconds of local 1-s vitals.

## Colab Host (in-app browser) problems

| Problem | What to do |
|---|---|
| Google Sign-In blocks, redirects to a country domain, or shows an extra verification host | Country-specific `accounts.google.*` / `gds.google.*` redirects are allowed automatically during Sign-In; if a new verification page asks **Allow this page inside MotionSalt?**, tap **Allow once** (or **Open in your browser**). If it still loops, update **Android System WebView** in Google Play or use **Open Colab in Chrome** on Connect. MotionSalt never spoofs its browser identity. |
| Large phone upload blocked (> 200 MiB) | Direct phone upload stops above **200 MiB** (chosen well below the measured 400–512 MiB Cloudflare quick-tunnel ceiling). Tap **Open Colab** to upload directly into `/content/MotionSalt_Input` in the browser, wait ~3 s for the file to settle, then pick it from **From Colab folder** on New job. |
| Preset `.msupreset` file cannot be imported | Confirm the file is valid JSON in `.msupreset` v1/v2 format (`Open with → MotionSalt Upscaler` or **Import** in Presets). Values outside safe limits are clamped automatically and previewed before applying. |
| "This account's Colab GPU is unavailable" | Tap one of your other saved Google accounts directly in the banner (each uses an isolated WebView profile), or tap **Manage Google accounts** to add another account. |
| Multiple accounts do not stay signed in at once | Your device's **Android System WebView** is too old for `MULTI_PROFILE`. Update **Android System WebView** via Google Play; until updated, switching accounts wipes fallback storage so accounts never mix. |
| Colab Host session still ended in the background | Colab Host keeps WebView JS/WebSockets active under a foreground service (`SessionService`) with wake and Wi-Fi locks, **but cannot override two limits**: (1) **Google Colab's own caps** (free-tier runtime/idle/GPU usage limits, typically up to ~12 h max), and (2) **aggressive vendor battery killers** (such as Infinix HiOS, Tecno, Xiaomi/MIUI, Huawei, Samsung sleeping apps). Allow **Unrestricted battery** in the in-app prompt/Settings and disable OEM app-freeze/auto-clean for MotionSalt Upscaler. |
| "Colab runtime disconnected" notification | Tap **Open Colab** on the notification to return directly to the live Colab page, accept any dialog, or tap **Reconnect** / rerun the cell. Closing or minimizing the browser screen keeps the session running; tap **Stop** inside Colab Host, Home, or the notification when you want to cancel work and release the Colab runtime. |

### The Colab file picker doesn't open or the uploaded video is missing

1. Use **Open Colab in the app**, open Colab's **Files** panel, and choose **Upload** from the `MotionSalt_Input` folder menu. Select a video in Android's system picker. Cancel returns to Colab without selecting anything.
2. If the upload landed in `/content`, move it into `/content/MotionSalt_Input` with Colab before returning to the app. Wait until Colab finishes uploading, allow a few seconds for the file to settle, and tap **Refresh** under **New job → From Colab folder**.
3. If tapping Upload still does nothing, try the Files panel rather than a notebook widget, update Android System WebView (or Chrome when it provides WebView), and reopen the Colab tab. If necessary use **Open Colab in Chrome** with the same Google account and runtime, then refresh the app list. If a provider revoked access or removed the file, select it again from a provider that can still open it.

Use the Files panel for multi-GB videos. Python `google.colab.files.upload()` collects the file in kernel memory and is better suited to small uploads; it can target the folder via `files.upload(target_dir='/content/MotionSalt_Input')`.

## Speed

**Get a report.** In the app open Settings and tap **Run speed test** (no video needed, Setup must be finished). Every job also shows a **Speed** card on its job and result screens.

**Read it.** `fps` is the real throughput. Each stage is the average milliseconds per frame. Stages run at the same time, so they do not add up to the frame time. The slowest stage is the one to look at:

| Stage | If it is the slowest |
| --- | --- |
| model | Normal. The GPU is doing the upscaling. Keep Speed Up on (fp16) and use 1 pass for more speed. |
| decode wait | The GPU is waiting for ffmpeg to decode (large or heavy source). |
| encode | Writing the output is the limit: output resize and colour conversion run on the CPU. ProRes and FFV1 are much slower than x264/x265. |
| detail | Set **Recover Original Details** to 0. |
| to GPU, from GPU, blend, pack | Should be small. Send the report if one of these is large. |

**The engine line** should read `TensorRT fp16 2x CUDA graph`. Without `CUDA graph` the app still works, only a little slower. `ONNX` means TensorRT could not load: the log has a **WARNING** with the exact reason and the job will be very slow. Use a T4 runtime and run Setup again.

**Detail recovery** is off by default (0). If GPU detail recovery misbehaves, set the environment variable `MSU_GPU_DETAIL_RECOVERY=0` in Colab before starting the server to use the CPU path.
