# MotionSalt Upscaler backend API (v1)

`api_version` = **1.0.0**, `min_app_version` = **1.0.0**. Semantic versions on both sides. All endpoints live under `/api/v1`.
This document is the contract the Android app is built against. If code and this file disagree, fix the code or update this file in the same commit.

## 1. Connection

The Colab cell prints a **connection code**: `MSU1.` + base64url (no padding) of compact JSON
`{"v":1,"url":"https://<random>.trycloudflare.com","token":"<24+ byte urlsafe token>","id":"<session id>"}`.
Deep link: `motionsalt-upscaler://connect?code=<code>`. Parsers must accept: the bare code, the deep link, a pasted
`intent://connect?code=...#Intent;scheme=motionsalt-upscaler;...;end` string, surrounding whitespace/newlines/quotes and trailing punctuation.
Shared test vectors: `backend/tests/vectors/connection_codes.json` (also copied into the Android `core` test resources).

Optional field `rv`: base URL of the rendezvous Worker. Clients that do not know it ignore it. Vectors with and without it are in `backend/tests/vectors/connection_codes.json`.

### Rendezvous Worker (https://msu-rendezvous.motionssalt.workers.dev)
Both calls need `Authorization: Bearer <session token>`; a wrong or missing token gives 403 and reveals nothing.
- `PUT /v1/s/{id}` body `{"url", "ts", "diag"?}`. The first write binds the id to the token hash. URL changes, job start/finish changes, and last words (`diag.final`) are stored at once; periodic heartbeat writes are throttled to at most once every 10 minutes (`600_000 ms`). Per-second `vitals`/`samples` keys inside `diag` are rejected with HTTP 400. Body limit 8 KB, `diag` limit 6 KB, TTL 24 h.
- `GET /v1/s/{id}` returns `{"url","updated_at","last_heartbeat_at","diag","server_time"}` (milliseconds).

## 2. Auth

Every request needs `Authorization: Bearer <token>` **or** `X-Upscaler-Token: <token>`. WebSocket also accepts `?token=<token>`.
Constant-time compare. Missing/wrong token: HTTP **401** (WebSocket close code **4401**). No CORS headers are sent. The token is never logged.
There is **no upload endpoint**: the backend only ever downloads from a public link given by the user.

## 3. Errors

Non-2xx responses carry `{"error": {"code": "snake_case", "message": "human readable", "detail": <optional>}}`.
Common codes: `unauthorized` (401), `not_found` (404), `bad_request` / `invalid_params` (400/422, `detail` = list of `{key,message}`),
`busy` (409, queue full or setup running), `not_ready` (409, setup/engine not ready), `unsupported` (501), `range_not_satisfiable` (416).

## 4. Events (the logger)

One event bus carries everything. Event object:

```json
{"seq": 123, "ts": 1760000000.123, "level": "info", "source": "setup", "stage": "weights",
 "kind": "log", "message": "text", "data": {}, "progress": {"stage_id": "weights", "pct": 41.5, "current": 123, "total": 456, "rate": 1.2e7, "eta": 30}}
```

- `seq`: monotonic integer starting at 1 per session. `ts`: unix seconds (float).
- `level`: `debug|info|warn|error|success`. `source`: `system|setup|pip|download|engine|ffmpeg|gpu|app`.
- `kind`: `log` (default), `heartbeat`, `watchdog`, `state`, `progress`. `data`/`progress` optional.
- **Heartbeat** (`kind=heartbeat`, level `debug`, source `system`): emitted every ~3-5 s while anything is active. `data`:
  `{stage, task, elapsed_s, since_output_s, worker_alive, watchdog, gpu:{name,util,mem_used_mb,mem_total_mb,temp_c}, cpu_pct, ram_used_mb, ram_total_mb, disk_free_gb, ffmpeg:{frame,fps,speed,out_time,size}}`.
  **Rule: during an active job there are never more than ~5 s without an app-visible event.**
- **Watchdog** (`kind=watchdog`): emitted when the state changes. `data.state` = `working | quiet | stalled | dead`.
  `working`: output or activity in the last 45 s. `quiet`: no output for >45 s but GPU/CPU busy (engine is working). `stalled`: no output, no GPU/CPU activity for >=180 s while the process is alive. `dead`: worker process gone.
- **State** (`kind=state`): `data` = `{"entity":"setup|job|source|preview|templink","id":..,"state":..}` on every state change.
- **Vitals (1 s, ephemeral):** `kind="vitals"`, frame `{"kind":"vitals","vseq":N,"ts":1760000000.123,"d":{t,up,busy,job,ram,gpu,disk,load,mem,cf,cfx?,hb,lag,log?,exc?}}` (<= 700 B). Has `vseq` instead of `seq`, lives only in a 120-sample in-memory buffer (`VITALS_KEEP = 120`), and never enters the log ring or JSONL file; old clients skip it.
- REST: `GET /logs?after=<seq>&limit=<n, default 500, max 5000>&wait=<0..25 seconds>&vafter=<optional vseq, default -1>` -> `{"events":[...], "last_seq":N, "has_more":bool, "session_id":"..."}` (and when `vafter >= 0`, `"vitals":[...], "last_vseq":N`).
  With `wait>0` it long-polls until a new event arrives (the fallback when WebSockets are blocked).
- WebSocket `WS /stream?after=<seq>&vafter=<optional vseq>&token=<token>`: first message `{"kind":"hello","last_seq":N,"session_id":"..."}` (no seq), then every event with `seq > after` in order (replay), live events, and any `vitals` frames with `vseq > vafter`. The server sends `{"kind":"ping","ts":...}` after 15 s of silence (keeps tunnels from idling out) and uvicorn sends protocol pings every 20 s. Clients ignore `kind=ping`. The app stores the highest `seq` seen and reconnects with `after=<that seq>`.
- Ring buffer: >= 20,000 events in memory and every event appended to `/content/logs/session-<id>.jsonl` (replay beyond the ring reads that file).

## 5. Endpoints

### Health and capabilities
- `GET /health` -> `{api_version, min_app_version, session_id, uptime_s, server_time, gpu:{available,name,mem_total_mb,mem_used_mb,util,temp_c}|null, setup:{state,percent,current_step}, engine:{state:"unloaded|loading|ready|failed", mode:"tensorrt|onnx|fake|null", message}, active_job:<job id|null>, queue_length:int, disk_free_gb, watchdog:"idle|working|quiet|stalled|dead", last_seq}`
- `GET /capabilities` -> schema driven settings (see section 6) + `{api_version,min_app_version,features:{pause:bool,temp_link:true,upload:true,local_files:true,preview:true,selftest:true,benchmark:true,stop:true}, limits:{max_queue:int,upload_max_bytes:int,local_folder:"MotionSalt_Input"}}`

### Setup
- `POST /setup/start` `{"warmup": true}` -> 202 + setup status. 409 `busy` if already running; no-op returning status when already done.
- `GET /setup/status` -> `{state:"idle|running|done|failed", percent, current_step, started_at, finished_at, steps:[Step]}`;
  `Step = {id,title,state:"pending|running|done|failed|skipped", percent, message, bytes, total_bytes, speed_bps, started_at, took_s, sub:[{id,title,state,percent,message,took_s}], error:{message,log_excerpt:[...]}|null}`.
  Step ids in order: `gpu_check`, `pip_cache`, `dependencies` (sub: `numpy`,`opencv`,`tensorrt_cu12`,`tensorrt`,`onnxruntime_gpu`,`utilities`,`torch`), `ffmpeg`, `weights`, `engine_load`, `warmup`.
- `POST /setup/retry` `{"step":"<optional step id>"}` -> 202. Resumes from the failed step (or the named one).

### Sources (public links, direct app upload, and Colab folder)
- `POST /sources` `{"url": "..."}` -> 202 `Source`. Drive links are converted, direct links streamed, hosted pages use yt-dlp.
- `POST /sources/upload?filename=<name>` (raw body stream) -> 201 `Source`. Streams a file from the phone up to `limits.upload_max_bytes` (`209715200` / 200 MiB); enforces limit on `Content-Length` and live byte count (413 `upload_too_large` over cap). Saved in runtime source storage.
- `GET /colab-files` -> `{folder:"MotionSalt_Input", path:"/content/MotionSalt_Input", disk_free_gb, total_bytes, max_upload_bytes, files:[{name,size_bytes,modified_at,age_s,settled:bool,in_use:bool}]}`. Files modified `< 3 s` ago report `settled:false` until upload finishes.
- `POST /sources/local` `{"name": "<filename>"}` -> 202 `Source`. Validates against traversal/symlinks and unsettled writes, then registers the `/content/MotionSalt_Input/<filename>` file **in place** (no copy, never deleted on cleanup).
- `DELETE /colab-files?name=<filename>` -> 204 (user-initiated delete from `MotionSalt_Input`, rejected with 409 if an active job uses it).
- `GET /sources` -> `{sources:[Source]}`; `GET /sources/{id}` -> `Source`; `DELETE /sources/{id}` (removes downloaded/uploaded source data; leaves `colab_folder` user files intact).
- `Source = {id, url, origin:"url|upload|colab_folder", state:"queued|downloading|probing|ready|failed", progress:{bytes,total,pct,speed_bps,eta_s}, error:{code,message}|null, filename, meta:{kind:"video|image", width,height,fps,duration_s,codec,size_bytes,has_audio,nb_frames}|null, created_at}`.
- `GET /sources/{id}/frame?t=<seconds>&w=<max width, default 960>` -> `image/jpeg` (ffmpeg extraction; images ignore `t`).
- `GET /sources/{id}/thumbnail` -> first-frame JPEG.

### Preview (one frame, same pipeline and settings as the real run)
- `POST /sources/{id}/preview` `{"t": <seconds>, "params": <Params>}` -> 202 `Preview`. Needs setup done.
- `GET /previews/{pid}` -> `Preview = {id, source_id, t, state:"queued|running|done|failed", error, timings:{extract_s,infer_s,total_s}, width,height, in_width,in_height, notes:["Encoder, quality and image format only affect the final encode and cannot be shown in a still frame."], created_at}`.
- `GET /previews/{pid}/image` -> `image/png` (upscaled); `GET /previews/{pid}/before` -> `image/png` (the input frame at the same pre-resize size, before upscaling). Both PNGs are 16-bit at full size. Optional, backward-compatible query: `?w=<max width 1..4096>` (area-resized) and `?fmt=png|jpeg`; if either is present the server returns an 8-bit RGB image (the phone app always uses `w=1600&fmt=jpeg`). Without them the file is served unchanged.

### Jobs (one running at a time + small pending queue, max_queue=3)
- `POST /jobs` `{"source_id": "...", "params": <Params>}` -> 202 `Job`. 409 `busy` when the queue is full, `not_ready` when setup is incomplete, 422 `invalid_params`.
- `GET /jobs` -> `{jobs:[Job]}` (newest first, includes finished); `GET /jobs/{id}` -> `Job`; `DELETE /jobs/{id}` deletes the output + record (not allowed while running).
- `POST /jobs/{id}/cancel`, `/pause`, `/resume` -> `Job`. Pause uses SIGSTOP/SIGCONT on the worker process group; `features.pause=false` and 501 `unsupported` if unreliable.
- `Job = {id, source_id, state:"queued|running|paused|completed|failed|cancelled", params, created_at, started_at, finished_at, queue_position, stage:{id,title,index,total}|null, stages:[{id,title,state,pct,took_s}], progress:{pct,frame,frames,fps,eta_s,elapsed_s}, watchdog:{state,since_output_s}, error:{code,message}|null, output:{filename,size_bytes,sha256?,kind:"video|image",mime}|null}`. (`sha256` is optional hex SHA-256 of the finished output for download verification; older clients ignore it.)
- `GET /jobs/{id}/output` -> the file (`FileResponse`) **with HTTP Range support** (`Accept-Ranges: bytes`, 206 + `Content-Range`, 416 when unsatisfiable, `ETag`/`Last-Modified` stable for resume). `HEAD` works.
- `GET /jobs/{id}/thumbnail` -> JPEG of the output (video: a frame; image: a downscale).

### Temp link (optional, only on demand: nothing is uploaded unless this is called)
- `POST /jobs/{id}/temp-link` `{"force": false}` -> 202 `TempLink`. Reuses a ready, unexpired link unless `force=true`.
- `GET /jobs/{id}/temp-link` -> `TempLink = {state:"idle|uploading|ready|failed", host:"litterbox|tmpfiles"|null, progress:{bytes,total,pct,speed_bps}, url:string|null, expires_in:string|null, expires_at:number|null, error:string|null, task_id}`.
- Hosts: litterbox.catbox.moe (72h) first, tmpfiles.org (~60 min, `/dl/` rewrite) as fallback. Every step goes to the log; heartbeat applies.

### Logs
- `GET /logs`, `WS /stream`: see section 4.

### Speed report and speed test (added in the engine update; all additive)
- `Job.speed` is `null` or a `SpeedReport`. It updates about every 10 s while a job runs and is final when the job completes. For a 2-pass job it describes the last pass run.
- `SpeedReport = {frames, fps, recent_fps, stages:{<stage>:{ms, recent_ms}}, bottleneck:<stage>, bottleneck_label, engine:{backend:"TensorRT|ONNX", precision:"fp16|fp32", cuda_graph:bool, scale, load_s}}`. `ms` is the average per frame; `recent_ms` covers the last 60 frames. Stages: `decode_wait, upload, inference, blend, detail, pack, download, encode`. Stages overlap (decode, GPU and encode run at the same time), so their sum can exceed the frame time.
- `POST /benchmark` -> 202 starts a speed test on 200 synthetic 640x360 frames. 409 `busy` while a job or test is active, `not_ready` before setup. `GET /benchmark` -> `{state:"idle|running|done|failed", started_at, finished_at, frames, done, speed:SpeedReport|null, error:string|null, summary}`. Advertised by `features.benchmark`.
- Param `speed_report` (toggle, default true): false records no timing and leaves `Job.speed` null.
- The job log carries a `Speed: ...` line about every 10 s and a `Final Speed: ...` line.

### Maintenance
- `DELETE /storage` `{"sources":true,"outputs":false}` clean old sources/outputs; `GET /storage` -> `{disk_free_gb, sources_mb, outputs_mb, low_disk:bool}`.
- `POST /shutdown` `{"release_runtime": true}` (optional body; empty body also defaults `release_runtime=true` for older apps) -> 202 `{"state":"stopping","jobs_cancelled":int,"release_runtime":bool}`. Cancels running/queued jobs, waits ~0.6 s so the reply reaches the phone, flushes final diagnostics, stops server/tunnel, and calls `google.colab.runtime.unassign()` when `release_runtime=true` (returns 501 outside `colab.run`).
- `POST /selftest` -> 202 starts the self-test; `GET /selftest` -> `{state:"idle|running|done|failed", started_at, checks:[{id,title,state:"pending|running|pass|fail|skip", message, took_s}], timings:{...}, quiet_gaps:[{from_seq,to_seq,gap_s}], summary}`.

## 6. Capabilities schema and Params

`/capabilities` returns `{ "groups":[{id,title}], "controls":[Control], "presets":[Preset], ... }`.
`Control = {key, type:"choice|slider|toggle", label, group, default, options:[..] (choice), min,max,step (slider), help, applies_to:"video|image|both", preview:"yes|no|encoder_only", enabled_when:Cond|null, visible_when:Cond|null}`.
`Cond = {"key":"quality_preset","equals":"Custom"}` or `{"all":[Cond,...]}`.
`Preset = {name, passes, scale, pass1:{7 keys}, pass2:{7 keys}|null}` (built-in presets override the sliders).
`Params` is a flat object with exactly the control keys (missing keys take defaults; unknown keys -> 422):
`scale, quality_preset, speed_up, anti_alias_deblur, reduce_noise, recover_details, dehalo, sharpen, revert_compression, recover_original, multipass, p2_anti_alias_deblur, p2_reduce_noise, p2_recover_details, p2_dehalo, p2_sharpen, p2_revert_compression, p2_recover_original, input_video_resolution, input_image_resolution, output_video_resize, image_format, encoder, save_frames, quality, speed_report`.
All settings are defined once in `backend/engine/schema.py`. Pass 2 sliders are visible only when `quality_preset == "Custom"` and `multipass == true`.

## 7. Compatibility

- **Version check:** The app reads `/health.api_version` and `min_app_version`. If the app version < `min_app_version` it shows "update the app"; if `api_version` major differs from the app's supported major it shows "re-run the notebook / update the app".
- **New app + old notebook:** Missing `features.upload`, `features.local_files`, `features.stop`, `limits.upload_max_bytes`, or `limits.local_folder` in `/capabilities` default safely (`uploadSupported=false`, `localFilesSupported=false`, `stopSupported=false`, `uploadMaxBytes=200 MiB`). The UI hides unsupported direct upload / Colab-folder inputs without crashing, and Stop cleans up the local app + Colab Host session even when `/shutdown` is unavailable or unreachable.
- **Old app + new notebook:** All v1 endpoints remain backward-compatible (`POST /sources`, preview `?w=&fmt=`, `GET /jobs`, `POST /shutdown` with no request body defaults to `release_runtime=true`, and new fields like `origin`, `sha256`, `features.upload`, `limits.upload_max_bytes` are additive).
