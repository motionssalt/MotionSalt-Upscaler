# MotionSalt Upscaler v2 architecture

## Connection and trust boundaries

`notebooks/MotionSalt_Upscaler_App.ipynb` loads the backend at a Git ref and starts an Uvicorn server bound to loopback. A public address fronts it, opened automatically from an account-free chain (Cloudflare Quick Tunnel over HTTP/2 and QUIC, then Pinggy, then localhost.run) with a health check before pairing. The notebook never probes or closes a running tunnel; only a tunnel whose process has exited is replaced (see below and [TROUBLESHOOTING](TROUBLESHOOTING.md)). There is no ngrok and no user input in the notebook. The card carries the origin, a random bearer token and session ID. The Android app verifies the session/API version, requires HTTPS, and sends the token in an HTTP Authorization header. Browser output may block navigation, so the code and QR are always shown. Never share notebook output containing the card. Every API call is scoped to the local Colab session. No upload endpoint exists.

The API imports no heavy inference dependencies. The setup manager probes and installs packages in subprocesses, warms the public cache when possible, verifies FFmpeg, and stages weights via atomic renames. The separate model process exchanges JSONL with the supervisor. Stdout from native libraries is isolated from protocol data. Cancellation kills the whole worker process group. An app disconnect only affects the client, not the job. Pause is deliberately unsupported.

## Media and events

Public HTTP(S) direct inputs resolve each redirect to a checked public IP and pin the connection; Drive IDs are normalized. YouTube and Vimeo use canonical video identifiers through yt-dlp. FFprobe and FFmpeg inspect local media, and a single model worker serves GPU previews and jobs. The job queue and files are scoped to the live runtime. Output uses Range, ETag, and HEAD. Temporary sharing is separate and only sends files to an external host by explicit authenticated request.

The event bus writes sequenced JSONL and keeps a memory window. Android saves replay cursors implicitly via its session/sequence SQLite key, requests WebSocket replay, and falls back to REST. Heartbeats and watchdog metrics distinguish quiet phases from an apparent stall. Worker instrumentation labels pass boundaries, FFV1 resize, encoder finalization and muxing separately. Every second, `msu/vitals.py` samples lightweight counters (uptime, active job stage/pct, RAM, cached GPU, disk, load, memguard level, tunnel status, loop lag, and changed error/log excerpts) into an ephemeral in-memory buffer streamed alongside events without polluting the replay ring or JSONL log.

## Keep-alive and resource priority

While the session is alive, `colab.run` stays executing in one cell, refreshing a compact status line below the card roughly every 25 s via `msu/keepalive.py` and measuring cell loop lag. Heavy child processes (pip, FFmpeg, inference worker) are launched through `msu/priority.py` at `nice = 10` (plus best-effort `ionice` and thread-count caps) so the API server, event bus, and keep-alive loop stay responsive under CPU saturation without simulating user activity.

## Android and verification

Kotlin/Compose separates common protocol/schema/range/verdict/vitals/save-policy helpers into the pure-JVM `:core` module. Media3 streams over the authenticated output route.

- **Connection health & alerts:** `ConnectionHealthMonitor` tracks link state (`Live` / `Slow` / `No signal` with hysteresis) in the top app bar across connected screens strictly from existing `/health` RTT, stream/poll RX, and 1-s vitals—adding zero extra Colab requests. `SessionService` owns the live session notification (`specialUse`) and posts deduplicated high-importance alerts (`session_events`) for setup completion, job done (with direct Download action), failures, session loss, and recovery.
- **Downloads & storage (`SavePolicy`):** Downloads keep a private `.part` file, check `StatFs` free space, verify `size_bytes` and optional `sha256` digests, deduplicate filenames cleanly, and save to `Downloads/MotionSalt Upscaler`—via MediaStore on Android 10+, or `WRITE_EXTERNAL_STORAGE` (`maxSdkVersion=28`) + MediaScanner `content://` URI on Android 8–9. An optional Settings SAF folder overrides the default while writable and falls back automatically with a notice if revoked. No broad all-files permission is requested.

CPU tests cover an HTTP fixture, real FFmpeg frame extraction, Docker ipykernel keep-alive under CPU saturation, Robolectric Compose/service tests, and fake process/job coverage. A live T4 test is explicitly separate: run setup, then **Run Colab self-test** to generate a two-second clip, check model loading, produce a comparison preview, run the pipeline and report quiet gaps. Also check device notifications, kill/reopen, SAF/MediaStore, and interrupted transfer on a physical phone. A successful CPU run alone is not end-to-end verification.

## Reconnect, 1-s vitals, and the black box

- `msu/supervisor.py` watches only `proc.poll()`. On exit it opens a new tunnel to the same local port (server and job keep running) and registers the new address.
- **Phone-side black box (`VitalsStore`):** The phone persists a rolling 900-sample (~15 minute) ring of 1-s redacted vitals (`vitals-<session>.jsonl`). If Colab stops while the app is open—or while the app process was killed in the background—reopening reconstructs the final seconds before silence and feeds `LossVerdicts` + redacted `DiagnosticsReport`.
- Rendezvous Worker `msu-rendezvous` (https://msu-rendezvous.motionssalt.workers.dev, KV `MSU_RV`, `worker/`): the connection code carries it as the optional `rv` field.
- `msu/blackbox.py` wakes immediately on address changes, job start/finish, and last words (`atexit`/signals/exceptions), and otherwise checks in every 10 minutes (`600 s`). The Worker writes to KV on first registration, URL change, job start/finish, last words (`diag.final`), and at most one heartbeat every 10 minutes (`HEARTBEAT_INTERVAL_MS = 600_000`), rejecting per-second `vitals` payloads with HTTP 400.
- The app asks the Worker after three missed requests (or on relaunch if a saved session is unreachable), switches to a new address, and resumes logs + vitals seamlessly. It never cancels a job because the link was lost.

### What is stored, and privacy
Per session in KV: SHA-256 of the session token (never the token), the current public address, timestamps, and redacted diagnostics (job stage and progress, memory, disk, load, tunnel state, a few redacted log lines). Per-second vitals stay between Colab and the user's phone (`VitalsStore`) and are never written to KV. No directory paths, links, connection codes, accounts or analytics. KV entries expire 24 hours after the last write. Reading needs the session token.

### Limits
If Colab recycles the runtime or kills the process, the job is lost; the app shows the likely cause (`SILENT_AFTER_S = 720 s` when quiet). A tunnel restart alone is survived. Because KV writes are throttled to a 10-minute heartbeat plus boundary events (~12 writes/busy session-hour, ~8 idle), the free 1,000 KV writes/day quota covers roughly **83 busy session-hours/day** (or ~125 idle session-hours/day) across all users. Past the daily quota, jobs run normally while auto-reconnect and cloud-side verdicts pause until reset (phone-side `VitalsStore` still captures up to the last reachable second). An old app ignores `vitals`/`sha256` cleanly, and does not follow a new address if it lacks `rv`: pair again with the new code on the card.

