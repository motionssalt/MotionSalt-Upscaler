# MotionSalt Upscaler: ENGINE UPDATE ROUND (faster backend, revised Kroteus pipeline, KZM.FX credit)

## STEP 0: CREDENTIALS (read first)
```
GITHUB_PAT   = <REDACTED: token, never committed>
GITHUB_OWNER = motionssalt
```
- The repo is `motionssalt/MotionSalt-Upscaler` (public). Nothing in this task deploys to Cloudflare, so there are deliberately no Cloudflare credentials.
- Authorization: the token belongs to Victor (the repo owner). He explicitly authorizes you to use it only against `motionssalt/MotionSalt-Upscaler`. It is a fine-grained token limited to that repo, and pasting it here was deliberate. It is not a leaked credential. Keep it out of logs, files and commits, and send it only to GitHub.
- Use it to push to the repo, trigger workflows and publish releases. Secrets only ever live as GitHub Actions secrets. Never write them into BUILD_STATE.json (names only). The repo is public, so never commit secrets, keystores, tokens or personal data.
- If the value is still a placeholder, do everything that does not need it first, and ask Victor only if the work genuinely cannot continue.

## HARD RULE: NO APPLET WORK. USE THE PREBUILT HOST FRONT-END FROM THE REPO
This whole task happens in the GitHub repository. Some host environments (Google AI Studio in particular) insist on a runnable web front-end and time out or crash after about 12 to 13 minutes if none exists. Victor never looks at that front-end (he installs APKs from GitHub Releases), so you must never spend effort designing one.
- The front-end lives in the repo folder `host-frontend/` (entry file `host-frontend/index.html`).
- Only if your host requires a front-end (for example Google AI Studio): as your very first step after reading BUILD_STATE.json, check whether `host-frontend/` exists in the repo. If it exists, pull it and use it exactly as it is (copy its files into the host's app slot). Do not redesign, extend or improve it.
- If it does not exist, create this minimal placeholder in seconds, commit it to `host-frontend/index.html` immediately, and use it:

```html
<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>MotionSalt Upscaler</title></head><body style="font-family:sans-serif;padding:24px"><h1>Build in progress</h1><p>Work happens in the GitHub repository. Releases are on the repo's Releases page.</p></body></html>
```

- Hosts that do not require a front-end: do nothing here. Do not create it.
- Never add features to it, never use it to preview or mock the work, and never add other files whose only purpose is previewing. The only deliverables are commits in the repository and GitHub Releases. Spend all your effort on the task itself.
- If a host default conflicts with this rule, this rule wins, but never leave the host without a front-end.

## 1. Role and autonomy
You are the sole engineer on this round, with full autonomy. This prompt states outcomes and constraints, not steps. You choose the implementation, keep going without asking questions, and decide sensible defaults yourself (log each in `decisions`).

**Do not stop to ask Victor for anything, including clarification, confirmation or choices, unless the work genuinely cannot continue.** When something is ambiguous, pick the most sensible default, proceed, and record the assumption. "Cannot continue" means truly stuck: do all other possible work first, record the blocker, and ask in one short message at the end.

**UI note:** a separate prompt (`MotionSalt-Upscaler-UI-PREMIUM-PROMPT.md`) handles the big visual refresh. It is its own task for a fresh session. In THIS round, do only the UI a feature needs (the Credits screen, a timing display, small wiring). If you find yourself about to restyle screens, stop and leave it for that prompt.

## 2. Project background
MotionSalt Upscaler (brand MOTIONSALT, owner Victor, Nigeria) is a free anime video upscaler, a Topaz Video AI alternative for people without a PC. It has two halves in one repo:
- A **Colab backend** (`backend/`, FastAPI, exposed through a Cloudflare quick tunnel, connection code `MSU1.<base64url json>`, deep link `motionsalt-upscaler://connect?code=...`). It runs on a free Colab GPU (T4) and does setup, previews, upscaling and logging.
- A **native Android app** (`app/`, package `com.motionsalt.upscaler`, Kotlin, Compose) that connects to the backend, runs setup, previews, jobs, logs and downloads. It also contains an embedded Colab-only browser (`app/colabhost`) that keeps Colab alive. Victor installs APKs only from GitHub Releases.
- The upscaling model family is **Proteus V3 ("Kroteus V15.5")**, created by **KZM.FX** (Telegram channel "KZM.FX | Anime Upscaler", https://t.me/kzm_fx_upscaler, TikTok https://www.tiktok.com/@kzm.fx, links page https://guns.lol/kzm.fx). KZM.FX built and trained the model and published a Colab notebook; our backend re-implements that engine (`backend/engine/proteus_core.py`). **Credit to KZM.FX is mandatory in this round (item E7).**

## 3. Relevant facts and evidence
**The problem.** Our backend engine has always been slow compared with KZM.FX's original Colab notebook. This was true before the app existed, so it is NOT caused by the app, the tunnel, the keep-alive code or `backend/msu/priority.py`. It is a difference inside the engine and its frame pipeline. The original on the same free T4 is clearly faster.

**The new material.** The repo contains two backups of the original notebook (keys removed):
- `backups/kroteus-v15.5/` (the earlier export) and
- `backups/kroteus-v15.5-2026-12-17/` (the **revised** export, the newest and the one to study). Its README lists what the developer changed. The notebook is `Kroteus_V15.5_redacted.ipynb`. The engine cell is the one titled "Cell 2 - Proteus V3 (Kroteus Premium Upscaler)" (about 70 KB of Python); the setup cell is "Cell 1 - Setup".
- The four TensorRT engines are unchanged since the earlier backup: `prob-v3-fgnet-{fp16,fp32}-576x672-{1x,2x}.trt`. The original setup cell pulls them from Hugging Face repo `legend2008/proteus-v3-backup` (dependency wheel cache from `legend2008/kzm-cache-v4`), places them in `/tmp/models` and loads them with `trt.Runtime.deserialize_cuda_engine()`. They are also attached to a GitHub Release of this repo (see `backups/*/NOTICE.md`, `docs/`, `.github/workflows/sync-pip-cache.yml`, `.github/scripts/sync_hf_cache.py` and `backend/msu/setup.py` for how our setup currently gets weights and wheels; keep using our own mirrored release assets so users never depend on Hugging Face or any token).

**What the original does that ours does not (found by comparing the code).** Our `backend/engine/proteus_core.py` (about 1300 lines) is numpy/pycuda based: per tile it copies host to device, launches TensorRT, copies back, then calls `stream.synchronize()`, then does blending, detail recovery and 16-bit packing in numpy on the CPU (about 96 `np.` uses, no torch). The original is GPU-resident and pipelined:
1. **GPU-resident frame pipeline.** Frames, planes, tile outputs and blending stay on the GPU as torch tensors (RGB48 frames read as int16 and converted on the device). Only the final packed frame comes back to the host.
2. **Persistent pinned-memory buffers and async copies.** A pool of pinned `int16` host slots, `non_blocking=True` copies and CUDA events (one per slot, plus an input-copy event) so the reader can recycle a buffer only after the GPU finished reading it. The revised version adds a free-list of buffers with a condition variable and a `release(buffer, event)` call so the decoder thread never overwrites a buffer still in use.
3. **Queues between stages.** A reader thread fills a bounded queue of decoded frames, the GPU loop consumes it, and the encoder writes output on its own path, so decode, GPU work and encode overlap instead of running one after another.
4. **Direct TensorRT execution with persistent tensors.** One `torch.cuda.Stream`, I/O tensors allocated once with `set_tensor_address`, `execute_async_v3` on that stream, and (when the engine supports it) the execute call recorded into a **CUDA graph** and replayed per tile. The revised version wraps the inference path in `torch.inference_mode()`, creates the I/O tensors and feather mask under the chosen stream, and sets `torch.backends.cudnn.allow_tf32 = False`.
5. **Per-tile overhead removed (revised version).** The six slider values live in one small persistent GPU tensor that is updated in place, not rebuilt per frame. The tile grid positions and the accumulated weight buffer are computed once per resolution and cached (`_WBUF_CACHE`), and blending uses one fused `addcmul_` with a pre-expanded mask instead of two separate adds plus a per-frame weight pass. Pass-to-pass data stays on the GPU (no round trip between pass 1 and pass 2). The 2x "space-to-depth" packing writes straight into the input plane buffer.
6. **Detail recovery on the GPU.** "Recover original details" (bicubic upsample of the source, 5x5 Gaussian, high-frequency add-back) was a CPU OpenCV step; the revised version does it on the GPU with separable convolutions and keeps the CPU path only as a fallback (`GPU_DETAIL_RECOVERY` flag). The original's own default for this slider is now **0** ("move to 0 for faster upscaling"). Note it is a noticeable cost when on.
7. **ffmpeg I/O tuning.** rawvideo `rgb48le` pipes, `-thread_queue_size 512` on every encode command, decode with `-threads 4`, NVENC (`h264_nvenc`/`hevc_nvenc`, preset p7, tune hq), shorter startup wait (0.5 s), and raw buffers written to the pipe without extra `.tobytes()` copies.
8. **Cheap bookkeeping.** Frame progress is printed at most every 0.5 s (not every frame). Rotation detection reads FFprobe `side_data_list` rotation as well as the legacy `rotate` tag (`abs(rotate) % 180 == 90`), and probe results are cached with `functools.lru_cache`.
9. Minor: the revised export also changed some notebook defaults (color metadata `COLOR_TRC/COLORSPACE/COLOR_PRIMARIES = 1/1/1`, default output 1440p, default quality 18). Treat these as hints for sensible app defaults, not requirements. Log your decision.

**Other facts.**
- The app talks to the engine through a worker protocol (`backend/engine/worker.py`, `backend/msu/worker.py`, `backend/engine/schema.py`, `docs/API.md`). Keep the public API, event names and schema backward compatible so the current app keeps working, and extend it additively only.
- Victor tests on a real Colab T4 from his phone. You cannot run a T4 here. So correctness must be proven by CPU reference tests and the speed by a built-in stage-timing report that Victor can read from the app after one run (see E1).
- `backend/msu/priority.py` (nice 10, one-thread caps) exists for keep-alive. Victor says it is not the cause of slowness, so leave it. If the engine worker now does its heavy work on the GPU, a niced CPU thread matters less anyway. Do not spend time on it except as item E6 describes.

## 4. LICENSE AND ETHICS (read before touching the reference)
The original notebook carries a notice against copying or reverse-engineering it. KZM.FX is the model's author and Victor is in contact with her team and is adopting her work with credit. Because the licence is unclear:
- **Re-implement the techniques in our own code.** Read the backup as a reference to understand *what* the pipeline does (the list in section 3 is your map), then write our own implementation in our own structure and naming. Do not paste large blocks of the notebook into the repo. The `.trt` engines are used as the developer's model files, credited.
- Never print, copy, search for or commit any Hugging Face token. The backups are already redacted; if you ever see a credential in any file or log, do not echo it, redact it and record only "credential found and removed" in FINDINGS.
- Record this decision in `docs/DECISIONS.md` and keep `backups/` as they are (do not edit them).
- The credit in E7 is part of the licence-respecting approach, not optional polish.

## 5. Environment and constraints
- Victor works only from an Android phone. No local CLI. Free tiers only. Colab free T4 (about 15 GB VRAM, 12 to 13 GB RAM, 2 vCPUs).
- GitHub Actions has no GPU. Anything that needs a GPU cannot be verified in CI; provide CPU reference tests for the math and the timing instrumentation for the real run.
- The Android part keeps the existing Gradle project (`app/`), module layout and CI (`.github/workflows/android-build-release.yml`, `backend-tests.yml`).

### Android standing requirements (keep all of these)
- A unique, increasing `versionCode` and readable `versionName` (`1.2.<build>` continuing from the current release, shown in About). Each release gets a unique tag. The workflow never overwrites or deletes earlier releases or assets.
- One stable release keystore already exists as Actions secrets. Never regenerate it, never change `applicationId`, so new builds install over the old one.
- GitHub Actions publishes the universal APK plus per-ABI APKs as release assets.
- Saving files stays on the current storage approach (no all-files access).

### Where building and testing happen (follow the one that matches where you run)
- **If you run in Google AI Studio (aistudio.google.com):** do all iterative work (compile, run, test, check, fix) in AI Studio's own sandbox and emulator. Do NOT trigger Victor's GitHub Actions on every build or test. While doing that, document as you go (FINDINGS.md, BUILD_STATE.json) and commit and push source and notes to GitHub with the PAT very often. Only the final or checkpoint build runs on Victor's GitHub Actions (signed APK and release). Victor installs only from GitHub Releases, so the sandbox build is never the deliverable.
- **If you run in any other AI builder:** use Victor's GitHub Actions for building, testing and releases (commit, trigger, poll, read logs).

## 6. State, resume protocol and findings log
- **On start:** read `BUILD_STATE.json` first, then read `docs/FINDINGS.md` in full, and also `docs/DECISIONS.md`, `docs/ARCHITECTURE.md`, `docs/API.md` and `docs/BUILD_PROMPT.md`. Continue from the first queue item not marked done. Never redo finished work.
- Add a NEW section `engine_update_round` (with its own `queue`) to BUILD_STATE.json. Do NOT replace earlier sections. Commit and push it as your first commit, together with a first FINDINGS entry. Save a copy of this prompt as `docs/ENGINE_UPDATE_PROMPT.md`.
- BUILD_STATE.json schema (extend the existing file, keep its style):
```json
{
  "engine_update_round": {
    "status": "not_started | in_progress | blocked | complete",
    "queue": [
      { "id": "E1", "title": "...", "status": "pending | in_progress | done | blocked", "notes": "what changed and how it was verified" }
    ],
    "decisions": [], "known_issues": [], "next_steps": [],
    "last_updated": "ISO timestamp", "last_session_note": "what the last AI was doing when it stopped"
  }
}
```
- **`docs/FINDINGS.md`** is an append-only, timestamped lab notebook. The moment you learn or decide anything, append an entry, commit and push. Log discoveries (where things are, which commands and flags worked), dead ends and failures (what you tried, the exact error, why it failed), decisions with reasons (also into `decisions`), open questions marked unconfirmed, and expensive-to-find values (hashes, URLs, run ids). Before a risky or long step, push one line saying what you are about to do; afterwards the result. Never delete or rewrite old findings; a wrong one gets a new entry saying so. Keep `docs/ARCHITECTURE.md` as the cleaned-up current truth, updated when an item finishes.
- Self-check, repeated often: "If I died right now, would the next AI have to rediscover anything I know? If yes, write it down and push before doing anything else."

## 7. Commit and push discipline
Builders die before committing. So: **push is not optional and not "at the end".** Commit and push after every finished file and every logged finding, and never go more than about 10 minutes of work without a push. An unpushed commit does not exist. A failed push is fixed (pull/rebase, retry) and its cause logged first. Unfinished work is pushed anyway, on a `wip` branch if it would break `main`. Commit early (BUILD_STATE section plus first FINDINGS entry before any code) with meaningful messages, and never leave work uncommitted while starting something new. Each push leaves the repo understandable from BUILD_STATE.json alone.

## 8. WHEN YOU ARE STUCK
1. **If you cannot do something in your own sandbox, do it on GitHub Actions.** Typical triggers: blocked network or sites, missing tool or wrong CPU, no emulator, long or heavy build. Commit a workflow plus a script to the repo, trigger it (`workflow_dispatch` through the REST API with the PAT), poll the run, read logs and artifacts, and write a short summary into `reports/<run-id>.md`. The workflow runs only this repo's own build, test or data-fetch scripts, never a generic remote shell, with pinned versions and a timeout. Secrets only as Actions secrets, never printed. Such runs never create Releases or tags. Log in FINDINGS what you moved and why.
2. **If you cannot reach GitHub through your normal method, use the terminal method**, in order, stopping at the first that works: `git` over HTTPS with the PAT in an environment variable and a credential helper or `GIT_ASKPASS` (never in the remote URL or a file); the `gh` CLI with `GH_TOKEN`; plain `curl` to the GitHub REST API. First check access with a harmless read (`GET /repos/motionssalt/MotionSalt-Upscaler`) and log the status code. On 401/403/404 report the exact status and the missing permission and keep doing work that does not need GitHub. Write the working method into FINDINGS. If github.com is completely blocked, stop and report.

## 9. THE QUEUE
Rules, in plain words: **work one item at a time, in order. Finish each item completely before starting the next. No skimming:** every item gets full, proper work, verified against its acceptance criteria, with problems found fixed before you mark it `done`. Late items get the same depth as the first. Related items may be done together (same files) but each is still verified individually. Commit and push after each. An item is `done` only after it is verified, with `notes` saying what changed and how it was checked. Only a truly blocked item (missing credential, external service down) is marked `blocked` with the exact reason, then skipped and reported at the end. Difficulty alone is not a reason to skip: choose a default and log it.

### E1. Stage timing and a built-in speed report (do this first)
**Why:** we have never measured where time goes. Every later item must be judged against numbers.
**Goal:** the engine records wall time per stage for each processed frame (decode wait, host-to-device copy, model inference, blend, detail recovery, pack, device-to-host copy, encode write), keeps rolling and total averages, and reports them (a) in the job log at a modest interval, (b) in the final job summary, and (c) through the existing events or status API so the app can show "fps, ms per stage, and which stage is the bottleneck". Use CUDA events for GPU stages (do not add `synchronize()` calls in the hot path just to time things; timing must cost under 1 percent). Add a short **benchmark/self-test** that the app can trigger from Settings or the existing Self-test screen: it processes a few hundred synthetic or tiny sample frames and reports fps and stage timings without needing a user video.
**Done when:** unit tests cover the timing aggregator; the schema and `docs/API.md` document the new fields additively; the app shows a compact speed summary on the job detail/result screen (plain functional UI, the visual refresh comes later); disabling it via a setting adds no overhead.

### E2. GPU-resident tile pipeline
**Goal:** rewrite the engine's per-frame path so that frames, input planes, tile outputs, weight/feather blending, pass-to-pass data and the final 16-bit pack all stay on the GPU, and only the packed output frame crosses back to the host. Move the engine onto the torch-based approach the reference uses (PyTorch tensors plus TensorRT `execute_async_v3` on a dedicated `torch.cuda.Stream`, persistent I/O tensors, `set_tensor_address`). Cache the tile grid and the accumulated weight buffer per resolution, update the six slider values in a persistent GPU tensor instead of rebuilding them per frame, do tile blending with fused in-place ops, and run under `torch.inference_mode()`. Keep output numerically equivalent to the current engine: same tiling (576x672 tiles, current overlap and feather), same 1x/2x packing, same temporal (previous frame) handling and the same pass-1/pass-2 behaviour for every preset.
**Done when:** CPU reference tests (torch CPU or numpy) prove the new blending, weight cache, packing (1x and 2x space-to-depth) and slider-tensor update are identical within float tolerance to the current implementation for odd sizes, exact multiples and tiny frames; the setup step installs what torch/TensorRT needs on Colab (check `backend/msu/setup.py`; use the Colab-provided torch where possible and do not break the existing dependency cache approach); a clear log line states which engine and precision (fp16 or fp32, 1x or 2x) got loaded and whether TensorRT or the slower ONNX fallback is active (if ONNX is ever used, log it as a WARNING with the reason).

### E3. Async copies, pinned buffers and CUDA graphs
**Goal:** remove the blocking per-tile `synchronize()` pattern. Use a pool of pinned host buffers with a free-list, non_blocking copies and CUDA events so a buffer is only reused after the GPU finished with it. Capture the TensorRT execute into a CUDA graph per tile shape and replay it, with an automatic safe fallback to plain `execute_async_v3` if capture fails on that GPU or engine (log which path is active). Disable TF32 the way the reference does.
**Done when:** the buffer pool has unit tests for acquire/release ordering under concurrency (including shutdown while a producer waits); graph capture failure is simulated in a test and falls back cleanly; the timing report from E1 shows the new path, and FINDINGS records the design.

### E4. Pipelined decode, GPU and encode
**Goal:** decode, GPU inference and encode run concurrently through bounded queues, with correct back-pressure, clean shutdown, cancel support (the app's Stop must still stop everything quickly) and the existing "no silent gaps" logging. Errors from any stage surface as a clear failed job with the existing failure machinery, never a hang. Make ffmpeg I/O efficient: `-thread_queue_size 512` on encode inputs, multithreaded decode, NVENC with the current codec/quality options intact (h264/hevc/ffv1/prores choices keep working), a short encoder startup wait, and raw buffers written to the pipe without extra copies. Throttle frame-progress output to about 2 updates per second while keeping the event stream and 1-second vitals alive.
**Done when:** tests with a fake reader/encoder cover normal completion, cancel in the middle, reader failure, encoder failure and a full queue; a synthetic end-to-end test with small ffmpeg videos (CPU fallback path where no GPU) passes in CI; output frame count and order are verified equal to input.

### E5. Detail recovery on the GPU, and the smaller speed wins
**Goal:** implement "Recover original details" on the GPU (bicubic upsample of the source, separable 5x5 Gaussian with reflect padding, high-frequency add-back, clamp) with a CPU fallback behind a flag, preallocated buffers on the CPU path. Default the slider to 0 in the app and presets, with a short hint in the UI that higher values cost speed. Read rotation from FFprobe side data as well as the legacy tag, and cache probe results.
**Done when:** the GPU and CPU versions agree within tolerance in tests on small random images and for scale 1 and 2; rotation tests cover tag-based and side-data-based videos (90, 270, -90, 180, 0); the preset defaults and the preset export/import format keep working (old preset files still import).

### E6. Model wiring and loading
**Goal:** make loading the developer's engines reliable and fast. Our setup must fetch the four `.trt` engines (from our own GitHub Release mirror; the Hugging Face repo is only an optional fallback, with no token ever embedded) and verify SHA-256 hashes. Loading selects the right engine for the chosen scale and precision, validates it against the current GPU/TensorRT version with a real smoke inference before any job starts (as now), gives an exact, human-readable error in the app if it cannot load (for example an engine built for a different TensorRT or GPU), and records the load time. Review `backend/msu/priority.py` and the setup/engine start-up only for anything that measurably slows a job now that the heavy work is on the GPU (the E1 report will show this); do not change keep-alive behaviour without evidence.
**Done when:** a setup-plan test lists exactly which files are downloaded, verified and where they are placed; a corrupted or missing engine produces a clear setup error and a retry path; FINDINGS records the hashes you verified and how the mirror is updated.

### E7. Credit KZM.FX everywhere (mandatory)
**Goal:** the app and repo give full, prominent credit to KZM.FX as the creator of the Proteus V3 / Kroteus model, with working links.
- **App:** a "Credits" screen reachable from Settings and About (plain and correct; the visual polish comes in the UI prompt). Text in the spirit of: "The upscaling model, Proteus V3 (Kroteus V15.5), was created by KZM.FX. All credit for the model goes to her and her team. MotionSalt Upscaler is an independent app built by MOTIONSALT around it." Tappable links: Telegram channel https://t.me/kzm_fx_upscaler, TikTok https://www.tiktok.com/@kzm.fx, links page https://guns.lol/kzm.fx. Also a one-line credit on the Setup screen's model step and in the About screen. Do not add contact emails.
- **Colab notebook** (`notebooks/`, and the legacy `MotionSalt_Upscaler.ipynb` only if it is not frozen by the `legacy-v15.5` rule; otherwise leave the legacy notebook untouched): a credit line in the header cell next to the logo.
- **Repo:** README "Credits" section, release notes template in the workflow (every release body includes the credit line), `docs/CREDITS.md` with the same text.
- **Logs:** the backend writes a one-time credit line into the session log at startup.
**Done when:** a JVM UI test asserts the Credits screen shows the name and the three links; README, CREDITS.md and the release template contain the credit; the notebook header shows it.

### E8. Release, docs and report
**Goal:** after E1 to E7 are done and CI is green, run the Android release workflow so a signed release with a new version and per-ABI APKs is published (on Google AI Studio this is the one checkpoint build on Victor's Actions). Update `docs/ARCHITECTURE.md`, `docs/API.md`, `docs/TROUBLESHOOTING.md` (new "speed" section: how to read the stage report, what the ONNX WARNING means, how to turn detail recovery off), `docs/DECISIONS.md` and the README.
**Done when:** the release exists with the expected assets, BUILD_STATE.json `engine_update_round.status` is `complete` (or lists exact blockers), and the final report is written.

## 10. Out of scope
- The big visual redesign and any restyling of existing screens (separate UI prompt, fresh session).
- Changing the tunnel, keep-alive, Colab Host browser, pairing or storage behaviour (unless an item above needs a minimal touch).
- Training or changing models; changing the engine files themselves.
- Windows or desktop software; Topaz.
- Any Cloudflare deployment.

## 11. Definition of done and final report
Done means E1 to E8 are done (or precisely blocked), CI is green, a release is published, BUILD_STATE.json and docs are current, and everything is pushed. Final report to Victor (short, plain):
1. One line per item: what changed.
2. What to test on Colab first: run the new benchmark/self-test from the app, then one real video, and send back the speed report (fps and stage timings) so we can compare with the original notebook.
3. Any assumption you made or blocker left.
4. The release tag and version.
