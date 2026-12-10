# MotionSalt Upscaler v2 architecture

## Connection and trust boundaries

`notebooks/MotionSalt_Upscaler_App.ipynb` loads the backend at a Git ref and starts an Uvicorn server bound to loopback. A public address fronts it, opened automatically from an account-free chain (Cloudflare Quick Tunnel over HTTP/2 and QUIC, then Pinggy, then localhost.run) with a health check before pairing. The notebook never probes or closes a running tunnel; only a tunnel whose process has exited is replaced (see below and [TROUBLESHOOTING](TROUBLESHOOTING.md)). There is no ngrok and no user input in the notebook. The card carries the origin, a random bearer token and session ID. The Android app verifies the session/API version, requires HTTPS, and sends the token in an HTTP Authorization header. Browser output may block navigation, so the code and QR are always shown. Never share notebook output containing the card. Every API call is scoped to the local Colab session. No upload endpoint exists.

The API imports no heavy inference dependencies. The setup manager probes and installs packages in subprocesses, warms the public cache when possible, verifies FFmpeg, and stages weights via atomic renames. The separate model process exchanges JSONL with the supervisor. Stdout from native libraries is isolated from protocol data. Cancellation kills the whole worker process group. An app disconnect only affects the client, not the job. Pause is deliberately unsupported.

## Media and events

Public HTTP(S) direct inputs resolve each redirect to a checked public IP and pin the connection; Drive IDs are normalized. YouTube and Vimeo use canonical video identifiers through yt-dlp. FFprobe and FFmpeg inspect local media, and a single model worker serves GPU previews and jobs. The job queue and files are scoped to the live runtime. Output uses Range, ETag, and HEAD. Temporary sharing is separate and only sends files to an external host by explicit authenticated request.

The event bus writes sequenced JSONL and keeps a memory window. Android saves replay cursors implicitly via its session/sequence SQLite key, requests WebSocket replay, and falls back to REST. Heartbeats and watchdog metrics distinguish quiet phases from an apparent stall. Worker instrumentation labels pass boundaries, FFV1 resize, encoder finalization and muxing separately.

## Android and verification

Kotlin/Compose separates common protocol/schema/range helpers into a JVM test module. Media3 streams over the authenticated output route. Downloads keep a private partial file and use HTTP Range and size validation, then copy to a SAF directory or MediaStore. No broad storage permission is requested. Foreground dataSync services monitor remote tasks or transfer files and handle system timeouts. Android may stop foreground services; a remote job can still run and be reattached while the Colab runtime is live.

CPU tests cover an HTTP fixture, real FFmpeg frame extraction and fake process/job coverage. A live T4 test is explicitly separate: run setup, then **Run Colab self-test** to generate a two-second clip, check model loading, produce a comparison preview, run the pipeline and report quiet gaps. Also check device notifications, kill/reopen, SAF/MediaStore, and interrupted transfer on a physical phone. A successful CPU run alone is not end-to-end verification.

## Reconnect and the black box

- `msu/supervisor.py` watches only `proc.poll()`. On exit it opens a new tunnel to the same local port (server and job keep running) and registers the new address.
- Rendezvous Worker `msu-rendezvous` (https://msu-rendezvous.motionssalt.workers.dev, KV `MSU_RV`, `worker/`): the connection code carries it as the optional `rv` field.
- `msu/blackbox.py` sends a small snapshot every 25 s from a daemon thread, plus best-effort last words. The Worker writes it at most every 60 s while busy (120 s idle).
- The app asks the Worker after three missed requests, switches to a new address, and resumes the log stream from its last sequence number. It never cancels a job because the link was lost.

### What is stored, and privacy
Per session: SHA-256 of the session token (never the token), the current public address, timestamps, and diagnostics (job stage and progress, memory, disk, load, tunnel state, a few redacted log lines that can include file names). No directory paths, links, connection codes, accounts or analytics. Entries expire 24 hours after the last write. Reading needs the session token.

### Limits
If Colab recycles the runtime or kills the process, the job is lost; the app then shows the likely cause. A tunnel restart alone is survived. The free KV quota is 1000 writes per day for all users together (about 16 busy session-hours); past it, jobs run normally but auto-reconnect and verdicts stop until the quota resets. An old app does not follow a new address: pair again with the new code on the card.
