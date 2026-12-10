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
| Session ended | Free Colab ends idle or long sessions. Run the cell again and pair with the new code. Files on a terminated runtime may be lost. |
| The app link (Continue to App) is blocked by the browser | Use **Copy code** and paste it in the app, or scan the QR code ("Pair another device"). |
| The cell is stuck at "Starting" | Each stage has a time limit and is retried; after that a card with the reason appears. If nothing changes for 3 minutes, stop the cell and run it again. |

## Copy diagnostics

The failure card has a **Copy diagnostics** button (inside the card, also under **Show details**). If your browser blocks clipboard access the text is selected so you can use Copy yourself. The text contains: time, Python and platform, backend version, GPU yes/no, stage timings, cloudflared version, **each attempt with the classified failure and the last line of its output**, a network probe (DNS and HTTPS to the Cloudflare quick-tunnel API and GitHub, UDP egress, IPv4/IPv6) and the last lines of tunnel output. It never contains the session token or a connection code (they are redacted before the text is built). Do not edit it into something that includes your code.

## For developers

- The backend version is the constant `REF = "main"` in the notebook cell. Set the environment variable `MSU_REF` to a tag, branch or commit to test another version. An empty or invalid value is ignored (silently falls back to `main`).
- Tunnel code: `backend/msu/tunnel.py` (startup chain, startup reachability proof, re-run registry), `tunnel_bin.py` (binary integrity), `tunnel_diag.py` (classifier, redaction, probe), `colab.py` (session, cards), `failure.py` (messages).
- Tests: `backend/tests` (fake `cloudflared` scenarios, notebook end-to-end with mocked network), `scripts/verify_colab_card.py` (renders all cards in Chromium), `.github/workflows/tunnel-smoke.yml` (real tunnels on a GitHub runner).
- A GitHub runner is not Colab: a green smoke test is necessary but not sufficient. Colab-specific evidence comes from the diagnostics a user copies.

## "Colab session ended": what the verdict means

The app concludes this only after last words from Colab, 5 minutes without a heartbeat, or 8 minutes with no answer from the rendezvous service. Rules, in order (`backend/msu/verdict.py` and `core/Reconnect.kt`, shared vectors):

| Condition on the last snapshot | Message |
|---|---|
| none received | No signal since HH:MM |
| last words `user_stopped` | The session was stopped from the app |
| last words `sigint` or `cell_interrupted` | The notebook cell was stopped |
| no last words, heartbeat fresh, tunnel not alive / alive | The tunnel stopped but your job kept running / Colab is running but the phone cannot reach it |
| out-of-memory seen in logs, memory level critical, or RAM 90 % or more | Colab ran out of memory |
| last words `crash` | The program in Colab crashed |
| last words `sigterm`/`atexit`, or silent while idle | Colab stopped the runtime (idle or usage limit) |
| silent in the middle of a job, nothing else known | No signal since HH:MM |

These are heuristics. **Copy diagnostics** on that screen copies the redacted snapshot.
