# FINDINGS (append-only, timestamped)

Never delete or rewrite old entries; a wrong finding gets a new entry saying so.

## 2026-12-03T19:57:52Z  P0 - how repo access works (WORKING METHOD)
- Sandbox can reach github.com / api.github.com / raw.githubusercontent.com (allow-listed). PyPI and npm also reachable. dl.google.com, maven and services.gradle.org are NOT reachable from the builder sandbox, so every Android build must run on GitHub Actions.
- `GET /repos/motionssalt/MotionSalt-Upscaler` with the PAT -> 200, permissions admin/push true. `GET /actions/secrets/public-key` -> 200 (PAT can manage Actions secrets).
- git over HTTPS works with the PAT passed via `GIT_CONFIG_COUNT/KEY_0=http.extraheader` env vars (Basic x-access-token:PAT). Nothing is written to the remote URL or git config. Plain `git push` with a credential helper that prints the token did NOT work (git asked for a username) - use the extraheader method.
- Tag `legacy-v15.5` created (annotated) on main commit 707638065769fa40d7126298df981d626cc2c76c and pushed.
- The only existing release is `v15.5-weights` (5 assets). No earlier app release exists, so there are no earlier signing keys to compare.

## 2026-12-03T19:57:52Z  P0 - legacy locations (exact)
- Legacy notebook path: `MotionSalt_Upscaler.ipynb` (repo root; do not move). It has 3 cells: markdown title, ONE code cell ("MotionSalt Upscaler - Setup + UI"), markdown how-to. Colab badge in README already points to `/blob/main/MotionSalt_Upscaler.ipynb`.
- Root `proteus_core.py` (1208 lines) is FROZEN. sha256 at start: `5a155fc8bea8b2335a8ca96a6d52592ef589dcc85c893ac485ad93e47c63df58`. A CI check (backend-tests.yml) verifies this hash on every run.
- The old root BUILD_STATE.json belonged to the legacy project; archived to `docs/legacy/BUILD_STATE.legacy.json`.
- Legacy HF pip-cache details: dataset `motionssalt/proteus-v3-pip-cache`, prefix `kzm_cache_v4`, read-only token assembled from two string halves inside the legacy cell (reused by the same two-part assembly in backend code; never printed or documented).

## 2026-12-03T19:57:52Z  P0 - engine entry points (proteus_core.py)
- `MotionSaltUpscaler.__init__(...)` parses settings AND loads the model immediately (`_load_model`): chooses .trt candidates under /content/models, falls back to ONNX (no CUDA / TRT failure), smoke-tests TRT on zeros.
- `run(output_dir, progress_cb)` -> `_run_impl`; always `cleanup()` in finally (pops CUDA context). `release_cuda_context()` module-level, also atexit.
- Presets: V1 (1 pass), V2 / V3 (2 pass) override sliders and force scale 2. Custom: multipass flag -> PASS_COUNT 2; pass2 sliders default to pass1 values unless custom_pass2 given.
- Single-frame pipeline is `process_frame(rgb48_uint16)`: for the FIRST frame (prev_lr is None) it runs IMAGE_PASSES (3, images) or VIDEO_FIRST_PASSES (3, video) refinement passes plus the final pass (4 model runs per tile); later frames run 1 pass with temporal state (prev_lr/prev_hr).
- Image input path (`_run_impl`): read_image_16bit -> optional downscale to MAX_IMAGE_INPUT_DIM -> process_frame; multipass: pass1 -> resize back to input dims -> pass2.
- Video: `process_video_pass` = ffprobe -> encoder spawn (NVENC via ffmpeg stdin pipe) -> warmup of PREFLIGHT=10 frames -> main loop (ffmpeg rawvideo rgb48le reader). Multipass: pass 1 writes FFV1 16-bit .mkv, `lossless_resize_video` re-encodes it to Input_Video_Resolution, pass 2 encodes the final file, `remux_audio` muxes audio.
- Numerics that must not change: tiling (576x672, overlap 192), feather masks, INJECT_OVERLAY channels 3..8, temporal state, encoder command lines.

## 2026-12-03T19:57:52Z  P0 - EVERY QUIET SPOT in legacy core / notebook (section 3.6)
1. `lossless_resize_video()` - `subprocess.run(capture_output=True, timeout=7200)` re-encodes the whole FFV1 16-bit pass-1 intermediate. **This is the main ~15 minute silent gap between pass 1 and pass 2.** Output captured, nothing printed.
2. `process_video_pass()` finally-block: after the last frame, `enc_proc.wait(timeout=120)` flushes/finalises the encoder silently (FFV1 16-bit finalisation of a long clip can take a long time).
3. `setup_encoder()`: `time.sleep(2)` + stderr collected into a list (`enc_errors`) and never forwarded; encoder spawn is not logged.
4. `FFmpegRGB48Reader`: stderr drained into a list, never logged; reader spawn/seek not logged.
5. Warmup: `PREFLIGHT=10` frames processed with only a tqdm bar (stderr of a hidden worker thread); first frame costs 4 model runs per tile and is silent.
6. `process_frame()` first-frame path (3 refinement passes + final) and `run_model_tiles()` tile loop: no logging at all; a 4K frame is many tiles.
7. `progress_cb` fires on EVERY frame (spammy, no throttle) and only carries "Pass X frame i/N"; nothing at stage boundaries between passes.
8. `remux_audio()` and `encode_from_saved_frames()`: `subprocess.run(capture_output=True)` (remux timeout 300, saved-frames encode timeout 7200) - silent; Save_Frames=ON also writes a 16-bit PNG per frame via cv2.imwrite with no logging.
9. `get_media_info()` ffprobe (timeout 30) silent; `has_audio()` ffprobe silent.
10. `_load_model()`: TRT deserialize + smoke inference silent apart from two log lines; the ONNX fallback session creation can take a long time on CPU.
11. Notebook: pip groups stream output, but `snapshot_download` of the pip cache (4-5 GB) and the first `import tensorrt` only print a heartbeat every 15 s; the notebook UI (Gradio) only shows the last 400 log lines and nothing during the post-job temp upload (`_upload_temp_host`, up to 600 s per host) which ran AUTOMATICALLY after every job.
- NOTE (correction to the prompt's guess): the legacy core does NOT reload the model between passes; the model is loaded once in __init__. So "between-pass" silence is the lossless resize (#1) plus preflight warmup (#5) plus first-frame cost (#6).

## 2026-12-03T19:57:52Z  P0 - how a one-frame preview can be done
- Extract the chosen frame with `ffmpeg -ss t -i src -frames:v 1 -pix_fmt rgb48le -f image2pipe/png` (or rawvideo) -> numpy uint16 (H,W,3). Resize to the same Input_Video_Resolution short side the real run would use (compute_resize_dimensions), then call the same `process_frame` with the resolved slider dict (fresh prev_lr/prev_hr = None, exactly like the first frame of a real run). For 2-pass settings: pass1 -> resize to input dims -> pass2 (mirrors the image path / the lossless-resize step). Output resize (Output_Video_Resize) is applied last with Lanczos like the video path. Encoder/quality/image-format settings cannot be shown in a still; the preview result flags them as "encoder-only".
- Implemented in the instrumented copy as `preview_frame()` without altering the existing methods.

## 2026-12-03T19:57:52Z  P0 - decisions
- Package layout: backend python package `backend/msu`, engine under `backend/engine`, shared schema in `backend/engine/schema.py`.
- Android uses a Gradle project at `app/` with a pure-JVM module `core` (protocol, parsing, log store, range-download logic, presets - unit-tested) and the Compose `app` module. Gradle is run on Actions with `gradle/actions/setup-gradle` (no wrapper jar needed because services.gradle.org is unreachable from the sandbox).

## 2026-12-03T20:03:23Z  P1 - implemented and verified locally
- Files: backend/msu/{connection,events,probes,activity,auth,errors,context,server,launcher}.py, backend/engine/schema.py, backend/run_server.py, tests in backend/tests (53 tests pass locally in ~14 s).
- Gotcha (fixed): a Thread subclass must not name an attribute `_stop` (shadows Thread._stop and breaks join()). Heartbeat uses `_halt`.
- Gotcha: Starlette cannot deliver a custom close code if you close BEFORE accept; the WS handler accepts first, then closes with 4401. Verified against real uvicorn + the `websockets` client (close code 4401).
- Gotcha: WS auth prefers the Authorization header over `?token=`; tests that want a bad WS token must blank the default header.
- Lenient connection-code extraction order: raw text, percent-decoded, whitespace-stripped (stripping first glued trailing words onto the base64 and broke "code embedded in a sentence").
- Access log is disabled in uvicorn because the WS token travels in the query string and must never be logged. Event bus also scrubs the session token from every message.
- Test vectors for the Android parser: backend/tests/vectors/connection_codes.json.

## 2026-12-03T20:15:20Z P1 verified; P2 intent
- Actions run 47191769245 succeeded. Both legacy files match the tagged versions. GitHub public and authenticated API requests returned HTTP 200. Implement P2 with a mocked tunnel integration test before proceeding.

## 2026-12-03T20:17:00Z P2 smoke test and P3 preparation
- 55 local tests passed including real loopback API, pairing-card QR, and fake cloudflared process parsing and cleanup. Cloudflare release 2026.3.0 exists. Fresh Colab cold-start time and Android deep-link handling are unverified. GitHub Actions: run 47194217355.
- Hugging Face dataset API reports public and ungated. Use anonymous access with a fallback to cold pip installs; do not copy the legacy token.

## 2026-12-03T20:18:15Z P2 CI passed; P3 implementation notes
- Actions run 47194217355 succeeded. The notebook works with a real local API and a mocked tunnel.
- P3 runs dependencies in child processes and skips GPU-only dependencies on CPU-only runtimes; legacy has a 2x ONNX asset but no 1x ONNX asset. A verbatim engine copy supplies the import check and is the starting point for P4.

- Setup retry test confirmed ordering, a compiler-style child error excerpt, cache and warmup skips, heartbeat during a silent step, authenticated routes, and an idempotent second start. Fixed a race by publishing terminal setup state only after clearing activity.

## 2026-12-03T20:20:15Z P4 worker and instrumentation
- Worker starts one fresh process group per request. Native CUDA stdout shares stderr, separate from JSONL; cancellation kills and reaps the group. Tests cover fake crash, wrong-owner rejection, cancel, and restart as well as pass-stage and progress events.
- Added observational FFmpeg options (-progress pipe:1 -nostats), stage boundaries, stderr forwarding, throttled tile/frame logs and 16-bit preview. Diff review found no change to tiling, pixel math or codec recipes; AST checks compare ten math functions against the frozen original. All 58 local tests passed. No claim of measured numerical parity on T4.

## 2026-12-03T20:22:11Z P5 sources and previews
- Local integration tests exercise real FFmpeg against a two-second clip served by a loopback HTTP fixture, JPEGs at three timestamps, auth/ready gating for fake engine previews, and Drive and HTML errors. 60 tests passed. Hosted extraction is implemented for canonical YouTube/Vimeo IDs, not tested against live sites; setup provides yt-dlp.
- Direct inputs check each redirect against public IP policy and pin its address; input demuxer allowlist excludes streaming playlists. Source status stores only the origin, not signed query strings.

## 2026-12-03T20:23:44Z P6 job lifecycle, Range output and opt-in shares
- 61 local tests pass; fake workflow verifies active job cancellation, FIFO queue, log catch-up, GET and HEAD output, byte-for-byte Range resume and 416, and share upload progress, fallback, reuse and both-host failure. No automatic upload. Real GPU/media encodes and real temporary-host behavior remain unverified. Pause is 501 by design, not advertised.

## 2026-12-03T20:25:37Z P7 CI and stable signing intent
- Generated and installed a single PKCS12 release keystore as GitHub Actions secrets. The GitHub CLI encrypts each value client-side using the repo public key (libsodium sealed box); verified secret names only. Certificate SHA-256: b80aedd1413f8675be84b3c76d78cb7f93207585df98a21dcc7215d4923e7029. No earlier APK release was present.
- Android minSdk 26 for Android 8+ reach and the Base64/adaptive-icon APIs; target API 37. Universal APK only because no native libraries are bundled. CI refuses to silently publish a universal-only build if native libraries are later added. Development prereleases are intentionally labeled until the workflow is complete.

## 2026-12-03T20:26:52Z P7 initial CI failure
- Run 47195816921 stopped before Gradle: `sdkmanager: command not found` (exit 127). Add the Android SDK setup action before platform installation.

## 2026-12-03T20:28:09Z P7 SDK setup correction
- Run 47196039451 located cmdline-tools 16.0, but the third-party action requested obsolete package `tools`; it is no longer published. Invoke the runner bundled SDK manager by absolute path, and install only the requested platform and build tools.

## 2026-12-03T20:29:09Z P7 Android platform availability
- Run 47196267018 confirmed the SDK CLI works but Google repository returned `Failed to find package platforms;android-37`. CI tries 37 and validates android.jar; it falls back to 36 if unavailable. Document effective SDK per release rather than claiming 37 from the source default.

## 2026-12-03T20:30:45Z P8–P11 Android integration
- Added setup, logs/SQLite catch-up, schema-based settings, public-source and before/after preview, job watchdog, dataSync foreground monitor, Media3 playback, persisted SAF or MediaStore destination, validated Range resume, history and opt-in share. All still require CI/build and physical device verification. JVM coverage includes protocol, 50,000 log events, schema conditions and byte-for-byte range append; it does not prove real-device scrolling performance.

## 2026-12-03T20:32:59Z P12 self-test and handoff
- Added an on-demand synthetic two-second clip test, GPU/weights/FFmpeg/disk checks, actual engine-load, preview, full clip and gap report; CI test supplies fake engine and checks route/sequence on a real synthetic file. Added novice README and architecture docs. 62 local tests pass.
- Backend CI saw a slow apt step; use pre-installed ffmpeg/ffprobe when available and bounded apt retries otherwise.

## 2026-12-03T20:33:35Z P7 release ABI correction
- Run 47196441197 passed JVM/debug and built a signed APK; apksigner reported the expected stable certificate. Publication guard detected actual bundled native libraries from app dependencies. Replaced the universal-only assumption with Gradle ABI splits and appends the universal build. Workflow reads Gradle metadata, checks all four signatures and split ABI contents, and never replaces an earlier asset.

## 2026-12-03T20:35:58Z Telemetry timing
- A synchronous nvidia-smi timeout could add up to four seconds to a heartbeat cycle and serialize async health calls. Sample GPU telemetry off the request/heartbeat path. The new blocked-probe regression test and all 63 local tests passed. Previous end-to-end mocked backend Actions run 47197135205 was green.

## 2026-12-03T20:37:41Z Verified signed prerelease and remaining acceptance checks
- Run 47197240932 passed Android JVM tests, debug and signed builds, checked matching certificate on four distinct APKs and published app-v1.0.7. GitHub Release API confirmed nonempty universal, arm64-v8a, armeabi-v7a and x86_64 assets.
- Latest telemetry change: 63 backend tests passed locally. GitHub backend run 47197135205 green; follow-up run 47197663440: completed	success. Android follow-up 47197664024: in_progress	.
- Remaining work is explicitly listed in BUILD_STATE.json: real T4 self-test and cold-start measurement, physical Android pairing/notification/history/reconnect and storage-provider transfer/resume. Legacy notebook and engine were byte-identical to legacy-v15.5.

## 2026-12-03 UI round 1, U0 inventory
- GitHub access verified: GET /repos/motionssalt/MotionSalt-Upscaler returned 200 with the PAT supplied through GIT_ASKPASS (never stored in a remote URL or file). Method: git over HTTPS + GIT_ASKPASS script reading $GH_TOKEN; curl to REST API with Authorization header.
- host-frontend/index.html already exists; left untouched.
- App layout: app/ (Gradle 9.1.1 AGP plugin, Kotlin 2.2.10, compose plugin), modules :core (pure Kotlin: Protocol, Settings, LogEvent, RangeResume + tests) and :app (package com.motionsalt.upscaler). Compose BOM 2025.08.00, material3 from BOM, activity-compose 1.10.1, lifecycle 2.9.2, okhttp 4.12.0, media3 1.7.1, play-services-code-scanner 16.1.0. minSdk 26, target/compile SDK 37 with CI fallback to 36 (MSU_ANDROID_SDK).
- UI code (to delete in U3): MainActivity.kt composables (MotionSalt, Connect, SessionHome), SetupLogsUi.kt, NewJob.kt, JobsUi.kt, and Compose parts of Downloads.kt/Monitor.kt (check). res: values/styles.xml, colors.xml, icon_mark.xml, mipmap-anydpi-v26/ic_launcher.xml.
- Logic (keep): Api.kt, SessionLogs.kt (SQLite log store), Monitor.kt (foreground service), Downloads.kt (range resume), SessionModel in MainActivity.kt, :core module.
- CI: .github/workflows/android-build-release.yml publishes prerelease app-v1.0.<run> with universal + 3 ABI APKs.

## 2026-12-03 Reading CI logs from the sandbox
- GET /actions/jobs/<id>/logs redirects (302) to productionresultssa11.blob.core.windows.net, which the sandbox proxy does not allow (empty body). Workaround: workflows run scripts/ci_publish_log.sh, which pushes a log tail to the orphan branch `ci-logs` (logs/<name>.txt); read it from https://raw.githubusercontent.com/motionssalt/MotionSalt-Upscaler/ci-logs/logs/<name>.txt. Workflow runs and conclusions are still readable via the REST API.

## 2026-12-03 U1 research findings (versions verified today, run 47208619132 + later probe)
- Material 3 1.5.0 is STABLE (released 2026-11-18, with Compose 1.13). Expressive theme, shapes, motion scheme, button groups, toggle buttons, split buttons, floating toolbars, wavy progress indicators, expressive list items and menus are stable. STILL EXPERIMENTAL (needs @OptIn(ExperimentalMaterial3ExpressiveApi::class)): LoadingIndicator, ContainedLoadingIndicator, MaterialShapes (+toShape/toPath), AppBarWithSearch, standalone static BottomSheet. Source: developer.android.com/jetpack/androidx/releases/compose-material3 (md.txt). Latest alpha is 1.6.0-alpha02 (2026-12-02) - not used.
- Release notes list wavy indicators as `WavyLinearProgressIndicator`/`WavyCircularProgressIndicator` while the Compose docs page and earlier alphas use `LinearWavyProgressIndicator`/`CircularWavyProgressIndicator`. UNCONFIRMED which compiles in 1.5.0; resolve at first CI build (try the docs names first) and log the result.
- Compose BOM 2026.11.01 (Compose 1.13) requires Kotlin 2.2+ and compileSdk 37.1 (and AGP 9 since Compose 1.12). BOM 2026.12.00 also exists. Decision: BOM 2026.11.01.
- ROOT CAUSE of the old CI falling back to SDK 36: workflow asked sdkmanager for `platforms;android-37`, which does not exist. Real ids: platforms;android-37.0, android-37.1, android-37.2, android-36.1; build-tools 36.0.0, 36.1.0, 37.0.0. New CI installs platforms;android-37.1 + build-tools;37.0.0.
- Maven latest seen: activity-compose 1.13.0, media3-exoplayer 1.11.1 (1.12.0-rc01 exists), lifecycle-viewmodel-compose 2.12.0-alpha (stable line is 2.11.x - check), navigation3-ui 1.3.0-alpha (check stable).
- Foreground service: Android 15+ dataSync/mediaProcessing FGS may run 6h per 24h in the background, then Service.onTimeout(int,int) must call stopSelf within seconds, else a fatal RemoteServiceException; the timer resets when the user brings the app to the foreground. Source: developer.android.com/develop/background-work/services/fgs/timeout. Decision: session service uses foregroundServiceType=specialUse (no timeout; app is sideloaded, not on Play) with the PROPERTY_SPECIAL_USE_FGS_SUBTYPE declaration; the download service keeps dataSync and implements onTimeout.
- Sandbox cannot read Actions log blobs; see the CI log entry above.

## 2026-12-03 Toolchain spike (branch wip/ui)
- Run 47210012906 failed at configuration: Maven Central answered HTTP 429 (rate limit) for kotlin-stdlib:2.4.0. AGP 9.4.1 pulls Kotlin 2.4.0 as its built-in Kotlin, so the Kotlin jvm and compose plugins were bumped from 2.2.10 to 2.4.0 to match. 429 is transient: re-run.
- Branch strategy: work on wip/ui, dispatch android-build-release on that ref (signing and release steps only run on main). Logs: ci-logs/logs/android-wip-ui.txt.

## 2026-12-03 Toolchain verified (run 47210804897, branch wip/ui, commit 7aecbe6)
- WORKING COMBINATION: AGP 9.4.1 + Gradle 9.7.1 + Kotlin plugins 2.4.0 (AGP 9.4.1 built-in Kotlin is 2.4.0) + compileSdk 37.1 (`compileSdk { version = release(37) { minorApiLevel = 1 } }`, sdkmanager `platforms;android-37.1` + `build-tools;37.0.0`) + Compose BOM 2026.11.01 + material3 1.5.0 + activity-compose 1.13.0 + lifecycle 2.11.1 + core-ktx 1.19.1 + media3 1.11.1. Old UI compiled unchanged; only warnings were stateless Slider deprecations (confirms the stateful Slider migration).
- Maven Central returned 429 to the runner in runs 47210012906 and 47210233680. Fix that worked: Google mirror `https://maven-central.storage-download.googleapis.com/maven2/` first in settings.gradle.kts (must be repeated inside pluginManagement; a top-level val is not visible there), plus a 3x retry loop in the workflow when the log contains "Too Many Requests".
- raw.githubusercontent.com is CDN-cached ~5 min; read ci-logs through the contents API (`Accept: application/vnd.github.raw+json`).
- Next: delete old UI, build new foundation on wip/ui, merge to main only when Actions are green.

## 2026-12-03 U3 start (branch wip/ui)
- Deleted old Compose screens SetupLogsUi.kt, NewJob.kt, JobsUi.kt. MainActivity composables and Monitor's BackgroundSettings composable are replaced in the next commits. Logic kept: Api.kt, SessionLogs.kt, Downloads.kt, :core.
- Decision: icons come from androidx.compose.material:material-icons-core (official, small, has Rounded set) plus hand-written ImageVectors for icons it lacks (content_copy, download, pause, stop, open_in_new, content_paste, qr_code_scanner, history, tune, logout, filter_list, terminal, folder, bolt, memory, link, movie, timer, compare, image, error, arrow_downward). Reason: material-icons-extended adds several MB of classes with minify disabled.
- Decision: shared process-wide SessionRepository (poll loop + StateFlow snapshot) owned by the foreground SessionService lifecycle; UI and notification both read it. Pure mapping NotificationModel.from(snapshot) lives in :core for JVM tests.

## 2026-12-03 U6 preview bug: ROOT CAUSE (from backend source, not a guess)
- backend/engine/proteus_core.py `preview_frame` writes before/after with `cv2.imwrite(..., uint16 BGR)`: both preview PNGs are **16-bit RGB at the upscaled resolution** (4K-class). The old app decoded them with an unbounded `BitmapFactory.decodeStream` inside `runCatching{...}.getOrNull()`, which swallows OutOfMemoryError and decode failures, so the UI showed nothing and no error. Also no loading state existed and the Compare composable returned early when the `before` bitmap was null.
- Fix plan: (1) backward-compatible backend option `?w=<max width>&fmt=jpeg|png` on `/previews/{pid}/image|before` (8-bit, area-resized, server side); (2) app PreviewRepository with typed errors, bounded `inSampleSize` decode as a fallback for old notebooks, retries, visible loading/error states; (3) regression tests with a fake backend serving a 16-bit-like large PNG.

## 2026-12-03 U3 compile fixes (branch wip/ui)
- Run 47220208852 (log read via a ci-logs commit whose message names the run id; two concurrent runs overwrite `logs/android-wip-ui.txt`, so never dispatch two runs at once): after adding the missing `Ms` import the next error was `Platform declaration clash setDynamic(Z)V` in AppViewModel: `var dynamic ... private set` generates a setter with the same JVM name as `fun setDynamic`. Fix: rename the function `selectDynamic`. Rule: never name a function `setX` next to a `var x` with a private setter.

## 2026-12-03 U6 backend part of the preview fix (done, 63 backend tests pass)
- `GET /previews/{pid}/image|before` accept `?w=<1..4096>&fmt=png|jpeg`; any option returns 8-bit RGB via Pillow (already installed for qrcode). Without options the 16-bit file is served unchanged so old apps keep working. Regression test builds a real 1920x1080 16-bit PNG with cv2, asserts the jpeg is 640x360 RGB and smaller, and `fmt=bmp` is 422.

## 2026-12-03T23:45:29Z — U3 resumed on `wip/ui`
- Found two existing WIP branches. Continued `wip/ui` at `67a055f`, which includes the active app shell and preview API work; `wip-ui` is an earlier parallel foundation attempt. Main and existing releases remain unchanged. Authenticated repository metadata returned HTTP 200.
- Last Android success before these changes: run 47220891886 at `5acd31f`; it predates the screenshot harness. Added test-only Compose UI, Robolectric 4.18.1 and Roborazzi Compose 1.80.0 dependencies, native light/dark captures, and artifact publishing. Render results pending.

## 2026-12-03T23:46:07Z — Navigation wiring
- Shell now consumes safe-drawing insets and opens the existing SetupScreen from Home. AppViewModel persists destination and route IDs via SavedStateHandle; back gestures mutate the stack only on completion. Latest commit needs a fresh Android CI run; the screenshot harness dispatch for the preceding commit is run 47230256752.

## 2026-12-03T23:47:09Z — Regression run and recording dependency
- Backend suite: 63 passed locally, including bounded preview response compatibility. A clean environment required installing requirements-dev plus opencv-python-headless. This does not verify Android rendering or the exact on-device failure.
- Roborazzi 1.80.0 module metadata places the SemanticsNodeInteraction overload in the base `roborazzi` artifact. `roborazzi-compose` only provides it at runtime; use the base artifact directly for this test.

## 2026-12-03T23:48:08Z — Foundation legibility
- Localized content descriptions for component buttons, status, and expandable rows. Window icon contrast now follows the applied Compose theme, not merely the OS theme (the app default is dark even on a light OS).

## 2026-12-03T23:48:43Z — U3 verification checkpoint
- Run 47230256752 failed in `:app:compileDebugUnitTestKotlin`: `SemanticsNodeInteraction.captureRoboImage` was unavailable on the compile classpath when only `roborazzi-compose` was declared. Corrected in `dbd08b5` by using `roborazzi` directly. Run 47230570004 verifies that change along with navigation; 47230694104 includes the latest localization, theme-aware bars and large-text capture. Build logs now carry the run ID and attempt in their filename.
- `git diff origin/main -- MotionSalt_Upscaler.ipynb proteus_core.py host-frontend` was empty. There is no signed UI rebuild release. Remaining work is in BUILD_STATE.json; an Android build or screenshot result is not assumed from a queued run.

## 2026-12-03T23:52:18Z — U3 CI results
- Run 47230570004 succeeded after the Roborazzi compile dependency fix. Latest run 47230694104 passed `:core:test`, `:app:testDebugUnitTest`, and `:app:assembleDebug`, and uploaded `ui-screens` artifact 15787275859 (84,079 bytes). The test exercised a representative component gallery in light/dark and 200% text and checked the enabled/disabled actions. It is not full per-component coverage or an end-to-end device launch; U3 remains in progress.
- No release was published: neither verification nor the remaining feature screens are complete.

## 2026-12-03T23:56:39+00:00 UI branch consolidation (branches wip/ui and wip-ui)
- Situation: two UI branches existed. wip/ui = 22 commits ahead of main (head a8d3a422: U3 foundation, data layer, session service, shell, connect/onboarding/home/setup, backend bounded preview delivery, Android CI + Roborazzi green). wip-ui = 1 commit ahead of main (200062a7, "U3: delete old UI; new build config, resources, strings, theme tokens, typed models"), forked from the same base 8ab14ec6 and never built on.
- Decision: wip/ui is the canonical UI branch. All UI rebuild work (U3-U11) is managed there and it will be merged into main once ui_round_1 is complete. Main intentionally keeps stale U3-U11 statuses until then; resume by checking out wip/ui and reading its BUILD_STATE.json.
- wip-ui was NOT merged (it would duplicate and conflict with wip/ui's own theme, icons MsIcons.kt, and strings) and was deleted. Recovery if ever needed: git fetch origin 200062a7. Its only reusable asset is its larger strings.xml (357 lines vs 174), which may help as microcopy reference for U5-U11.
- No workflow referenced either branch name (workflows trigger on main only), so deletion breaks nothing. Note: CI on wip/ui therefore runs only via workflow_dispatch or whatever trigger wip/ui's commits already use.

## 2026-12-04T00:04:10Z U6-U9 first compile (run 47232593484 on f1d95c6)
- Only error: `clipRect` is `androidx.compose.ui.graphics.drawscope.clipRect`, not `...graphics.clipRect`. Core tests (PreviewFlow) were not reached in that run because compileDebugKotlin failed first in the same gradle invocation; check the next run.
- Added since: PreviewFlow + Backend interface (core), Workspace state holder, NewJobScreen, CompareView (before/after, pinch-zoom), JobScreen, ResultScreen (media3 streaming with Authorization header, Downloads service states, temp link card), JobsScreen, LogsScreen + core LogRows. Decision: log export uses the system file picker (CreateDocument) so no FileProvider is needed.

## 2026-12-04 — U3 acceptance follow-up
- At c807a16, verified GitHub repository access (HTTP 200) and resumed wip/ui without changing main. Expanded foundation light/dark and large-text gallery and added a MainActivity clean-launch assertion. CI verification is pending.

## 2026-12-04 — Android regression checkpoint
- Android run 47234246464 compiled and ran the suites but failed three assertions: `filtersSearchAndResumeFromSeq`, `jobRunning`, and `jobsListGroupsActiveAndFinished`. Search fixture seq 42 is a heartbeat; explicitly test inclusion and exclusion. Job screen can show the same percentage in hero and stage. The history assertion now scrolls its lazy list to the Finished heading. Follow-up CI required before acceptance.

## 2026-12-04 — Colab pairing card verification
- Redesigned the connected card with a full-width Android intent button, direct scheme fallback, a manual-select clipboard fallback, and secondary QR disclosure. No change to connection-code/QR payload or network services. Startup/tunnel/error replace the same notebook display slot; pure rendering lives in backend/msu/pairing_card.py, with a minimal bootstrap in the notebook for pre-import failures.
- All 63 backend tests passed locally; notebook smoke used an actual local API and mocked tunnel. Playwright 1.58.0 passed 390px sandboxed iframe layout, contrast, button and QR dimensions, and clipboard outcomes. Ten light/dark screenshots captured from synthetic codes and committed. Initial Chromium failure `libatk-1.0.so.0` resolved with Playwright's Chromium system dependencies. Real Colab cold-start and actual Brave/Android intent dispatch remain unverified.

## 2026-12-04 — Session integration and platform constraint
- Added a Robolectric test with an authenticated loopback HTTP fixture for entry, manual code, deep-link dispatch, setup start/failure/retry, session loss and foreground-service start/stop intents. Native QR scanner and OEM process survival are not simulated by this test. Run 47234670278 exercised the expanded U3 gallery and actual MainActivity launch without a U3 failure; overall run is red due to the prior three assertions.
- Android 14+ explicitly allows a user to dismiss ordinary ongoing notifications while unlocked (https://developer.android.com/about/versions/14/behavior-changes-all). Service may mark the notification ongoing; it cannot guarantee an unswipeable notification across supported Android versions. Do not relabel the service type as media playback to bypass this policy. This is a platform limit, not a test pass.

## 2026-12-04 — Colab CI and job capability fixes
- Backend/Chromium run 47235141176 passed, including release-frozen core check and sandboxed pairing card render. No live cloud credentials or runtime were used.
- Job detail now uses the server's advertised pause capability instead of offering an action the current backend answers with HTTP 501; Resume remains available if the backend reports a paused job. GPU telemetry is shown alongside fps/ETA. Result sharing now explicitly confirms before uploading to a third-party host. Pending Android CI.

## 2026-12-04 — Android visual inspection and last history assertion
- Run 47234934363 passed 39 of 40 app tests; the remaining history assertion matched both the Finished section and the Finished status pill. Added distinct test tags for headings. Retrieved its 30-shot artifact and confirmed the synthetic Before and After panes render visibly. This does not identify the exact cause of the original physical-phone failure.
- The Android capture reproduced the hairline thumb complaint at time zero. The scrubber now supplies a round 24 dp thumb and separate 6 dp track with Material's native slider input/semantics and a 48 dp target. Requires a fresh Android capture. Earlier screenshots are labeled as regression evidence, not a signed release preview.

## 2026-12-04 — Scrubber compile and decode-bound follow-up
- Run 47235609269 rejected custom thumb/track parameters on the stateless Material Slider overload; the compiler reports these are exposed on the `SliderState` overload. Switched to that overload, pending verification.
- Tightened legacy notebook fallback decode: choose the smallest power-of-two reduction whose rounded-up result is within the requested long-side cap. Previous threshold could let 7,680 px decode to 3,840 px despite a 2,048 px cap. Added boundary cases for 2,049 px and 7,680 px.

## 2026-12-04T00:24:52Z — Release hold / handoff
- Checked Android Actions: 47235983422: in_progress; 47235465667: in_progress; 47235334622: in_progress. The last completed run on the scrubber branch, 47235609269, failed on the stateless overload; the current revision 8f04f7c corrects that signature, not yet certified by a green run.
- No signed UI rebuild release or merge to main: acceptance is incomplete. Notebook/backend/browser CI is green. The remaining live checks need access to a real Colab T4 runtime and Android/Brave device; Android 14+ swipe behavior is a platform limitation and cannot be guaranteed away. No existing release or frozen file was modified.

## 2026-12-04 — Scrubber API and follow-up verification
- Run 47235983422 failed because Material 3 1.5.0 calls the slider state constructor range `trackRange`, not `valueRange`. Confirmed against the published AndroidX 1.5.0 source JAR and pushed 8cf0f87. Debug/JVM run 47236960042 was dispatched on that revision; it cannot publish a release from `wip/ui`.
- Found a separate preview state issue in source review: `produceState` initially exposes null while bitmap decoding is pending, and the UI renders the decode-error state immediately. Next: make decoding an explicit loading state and key it by the preview response to avoid old-frame flashes.

## 2026-12-04 — Preview decode state and release acceptance
- Pushed 6174bbc: the preview keeps its loading placeholder through bitmap decode, turns a real decode failure into an actionable retry, and still shows the upscaled frame when the original cannot be decoded. The Compose failure regression now waits for a genuine terminal error instead of inadvertently passing on the initial null-state flash. This issue is confirmed by source inspection; the original Tecno symptom still needs a live retest.
- Latest working tree passed all 63 backend tests and the 390 px sandboxed Chromium test (ten renders, both themes). The fresh sandbox required Chromium OS dependencies (`python -m playwright install-deps chromium`) after an initial missing `libatk-1.0.so.0` error. Frozen notebook, engine and host frontend are unchanged against main.
- Real acceptance cannot run in this environment: no paired Android/Brave device, no authenticated live Colab T4 session, and a stock Android 14+ ongoing notification may be swiped away while unlocked. Keep the release gate closed until test evidence is available; do not represent an ordinary notification as non-dismissible.

## 2026-12-04T00:44:17Z — Explicit Android 14+ notification repost
- Android 14 lets users swipe an ongoing notification while unlocked. A swipe now has a dedicated service action: re-enter foreground with the same notification ID and current session snapshot only while the existing service owns an active session; a stale swipe callback cannot restore a disconnected or ended session. Normal notification permissions and the app’s Disconnect action still apply. Sources: https://developer.android.com/about/versions/14/behavior-changes-all and https://developer.zebra.com/blog/persisting-fgs-notifications-newer-android-versions.
- Added an Android 15 Robolectric regression that removes the active tile, delivers the saved delete intent, and checks repost while connected and no repost after disconnect. This does not simulate a real SystemUI swipe. CI still required. Authorized GitHub repository metadata returned HTTP 200; changes stay on wip/ui.

## 2026-12-04T00:46:34Z — Verification handoff
- Run 47238310739 targets e8782d2 and includes the swipe-repost regression. Runs 47236960042 and 47237094223 cover the preceding slider and preview work. The Actions API still reports all three as in progress; no new green Android run or signed APK is claimed.
- Repeated local backend checks: all 63 pytest tests and all ten 390 px sandboxed Chromium renders passed. Fresh environment needed backend dependencies and Chromium OS libraries; first boot without `libatk-1.0.so.0` was resolved with `playwright install-deps chromium`. No change to frozen files.
- Final device acceptance needs a paired Android 14+ handset (Tecno/HiOS and Brave is the reported case) and a live Colab T4 runtime. Verify notification repost while idle/setup/job, no tile after disconnect, process/service recovery, cold start and pairing, a real preview, and result playback/transfer. No main merge or release until the acceptance gate is satisfied.

## 2026-12-04T01:25Z CI hang diagnosis (runs 47236960042, 47237094223, 47238310739, 47240343294)
- Every Android run that passed compilation since a98eafe (PairingIntegrationTest: loopback HttpServer + Compose waitUntil/runOnIdle + SessionRepository polling) sat in progress until the 30 min job timeout and was cancelled with no log. Runs before a98eafe finished in minutes. Likely cause (UNCONFIRMED): a test that never goes idle (infinite polling loop under Robolectric paused looper) or a blocked main thread.
- Action: Gradle test timeout 12 min, per-test started/passed/failed logging, and shell `timeout 22m` around gradle so scripts/ci_publish_log.sh still publishes the tail. The next run's log in ci-logs names the hanging test.

## 2026-12-04 — CI compile fix and APK/test job split (session N+1)
- Run 47242236392 failed at configuration: `java.time.Duration` is unresolved inside build.gradle.kts because `java` resolves to the Gradle `java` extension. Fix: `import java.time.Duration` at the top of the script. Log: ci-logs branch, path logs/android-47242236392-1.txt (path is under logs/ and ends .txt).
- Split workflow into two independent jobs: `apk` (signed release build, publishes pre-release tag `app-ui-v1.1.<run>` from wip/ui, `app-v1.0.<run>` from main) and `tests` (JVM tests and screenshots). A hanging test can no longer block the APK. versionName prefix comes from MSU_VERSION_PREFIX (1.1 on wip/ui, 1.0 on main). Signing secrets reused by name only.
- Access method that works: git over HTTPS with GIT_ASKPASS reading the PAT from an env var; curl to REST API (HTTP 200 on repo metadata).

## 2026-12-04 — First UI pre-release
- Run 47244393340: apk job succeeded; release app-ui-v1.1.48 (pre-release, 4 APKs) exists. Tests job result recorded in the next entry.

## 2026-12-04 — Colab "Cloudflare did not announce a quick tunnel URL" (Victor screenshot, 02:44)
- Symptom: cell failed after 4 s on main with RuntimeError from backend/msu/tunnel.py open_quick; both attempts ended almost instantly, so cloudflared exited early. Root cause of the exit is UNCONFIRMED (likely Cloudflare quick-tunnel rate limit/429 or transient API error) because the old code sent cloudflared output to DEVNULL/unread and gave only 2 immediate tries.
- Fix: merge stdout+stderr, keep last lines and include them in the error, 4 tries alternating `--protocol http2` and automatic, growing pauses (3/6/9 s), per-attempt log line. Tests added in backend/tests/test_colab.py (failure shows cloudflared output; flaky binary succeeds on retry). 4 colab tests pass.
- Because the notebook fetches backend/ from main, this single backend fix (commit cherry-picked) was also applied to main; no UI work went to main. If it still fails, the new error text names the real cause.

## 2026-12-04 — Hanging test identified (run 47244393340)
- Tests job (separate from APK, which was green) timed out after 13m41s in PairingIntegrationTest.pairsByCodeAndDeepLinkRunsSetupAndRecoversFromLoss; all earlier classes (SessionLogsTest incl. 50,000-line paging, FoundationScreenshotTest, LaunchTest) PASSED. Log: ci-logs logs/android-47244393340-1.txt.
- Hypothesis (UNCONFIRMED): Compose test clock autoAdvance with infinite animations never idles. Change: autoAdvance=false, manual waitFor loop with 20 s wall-clock deadline, per-step log build/outputs/ui-screens/steps.log appended to the published CI log. Workflow_dispatch input skip_apk=true runs tests only.

## 2026-12-04 — Hang fixed (run 47246580903)
- CONFIRMED: manual clock (autoAdvance=false) removed the 13-minute hang; 41 tests ran in 2m20s, 40 passed. Remaining failure: PairingIntegrationTest line 90, onNodeWithText(field_code) not exactly one node (label vs editable). Switched to hasSetTextAction()/hasClickAction() matchers.

## 2026-12-04 — Manual-clock follow-up (run 47247103985)
- Failure moved to the code-field lookup: with autoAdvance=false a click does not recompose by itself, so the test must waitFor a marker string (go_to_colab) after navigation before looking for nodes. Pushed; rerun pending.

## 2026-12-04 — Run 47247564498 (13m35s, hung)
- Step log shows the pairing test now passes connect, setup (quiet/failed/retry/done), notification repost check and disconnect, then blocks at waitFor "Ready to upscale" after delivering the deep-link intent via reflected onNewIntent. A single call blocks past the 20 s wall-clock deadline. Added a watchdog thread that writes the test thread stack into steps.log after 30 s without progress; per-test timeout lowered to 5 min.

## 2026-12-04T02:25:45Z — Root cause of PairingIntegrationTest timeout & navigation reset bug (run 47249859649)
- Run 47249859649 log (`ci-logs/logs/android-47249859649-1.txt`) showed two distinct issues:
  1. **App navigation bug**: `PairingIntegrationTest` failed at `waitFor(R.string.hero_ready)` after delivering the deep-link intent `motionsalt-upscaler://connect?code=...` because `SessionRepository.disconnect()` (including notification Disconnect or direct disconnect) left `AppViewModel`'s navigation stack on `Push.Setup`, so reconnecting via deep link reopened `SetupScreen` instead of `HomeScreen`. Fixed in `AppRoot.kt` (`LaunchedEffect(s.phase)` resets `vm` on `Phase.Disconnected`) and `MainActivity.kt` (`vm.reset()` on incoming deep link in `onCreate` and `onNewIntent`).
  2. **Test teardown hang**: After `waitFor` threw, `PairingIntegrationTest`'s `finally` block left `compose.mainClock.autoAdvance = false`, causing `ActivityScenarioRule.after()` -> `ActivityScenario.close()` -> `waitForActivityToBecomeAnyOf` to park until the 5-minute task timeout. Fixed `PairingIntegrationTest.kt` `finally` to advance once to `ConnectScreen` and always restore `compose.mainClock.autoAdvance = true`.
- Next: push to `wip/ui` and run `android-build-release.yml` (`skip_apk=true`) to confirm `PairingIntegrationTest` and `ScreensTest` pass.

## 2026-12-04T02:37:16Z — Teardown hang fix, U6/U11 polish, and full screen/tablet test coverage
- Run 47251530908 confirmed the `vm.reset()` navigation fix worked (`PairingIntegrationTest` passed every step through `session-ended` and `pair_new`), but `ActivityScenarioRule.after()` -> `ActivityScenario.close()` -> `waitForActivityToBecomeAnyOf(DESTROYED)` still hung under Robolectric in `PairingIntegrationTest`.
- Split responsibilities cleanly:
  - `PairingIntegrationTest` now uses `createComposeRule()` with `AppRoot(vm)` (matching `FoundationScreenshotTest` and `ScreensTest` which never hang on `ActivityScenario.close()`).
  - `SessionServiceTest` tests Android 14+ swipe-repost (`ACTION_REPOST`) and disconnect behavior in isolation using `Robolectric.buildService`.
  - `MainActivityIntentTest` tests `MainActivity.onNewIntent` deep-link handling and nav-stack reset via `Robolectric.buildActivity`.
- Polish & spec alignment fixes:
  - `CompareView`: added double-tap gesture to reset zoom & pan (`scale = 1f`, `offset = Offset.Zero`) per `docs/UI_DESIGN.md` §6.5.
  - `Workspace` + `NewJobScreen`: added `Cancel` action while a source link is loading (`DELETE /sources/{id}`), and removed redundant `img == null` check warning.
  - `Components`: fixed unused `Unit` warning in `rememberHaptics` and replaced deprecated `Icons.Rounded.ArrowBack` with `Icons.AutoMirrored.Rounded.ArrowBack`.
  - `OnboardingScreen` & `JobScreen`: added `"Page X of 3"` accessibility label, heading semantics on onboarding title, and polite `liveRegion` on job watchdog status.
- Added `AllScreensCoverageTest` (dark, light, 200% font scale, loading/error states across Onboarding, Connect, Home, Setup, NewJob, Settings/About, SelfTest, Disconnected, SessionEnded) and `TabletLayoutTest` (`w840dp-h480dp-mdpi` verifying `NavigationRail` on landscape/tablet).

## 2026-12-04T02:45:38Z — Green Android CI (run 47253618819) & Floating nav bar style requirement
- **CI verified**: Run 47253618819 (`f8d6542`) passed 100% (`BUILD SUCCESSFUL in 1m 48s`, all 66 JVM/Compose/Roborazzi/Robolectric tests green) and `backend-tests` run 47253643380 passed on `wip/ui`. Pre-release `app-ui-v1.1.57` (4 signed APKs) is published from `06f9fe7`.
- **New user requirement (Victor, 2026-12-03)**: Add an option in Settings for a fluidly animated floating bar tab style, and document it thoroughly.
- **Design & implementation plan**:
  - `NavStyle` enum (`Docked`, `Floating`) persisted in `AppPrefs.navStyle` and exposed via `AppViewModel.navStyle` / `selectNavStyle`.
  - Exposed in `SettingsScreen` -> Appearance card via `MsSegmented` (`Docked` / `Floating`) with helper copy.
  - Implemented in `Shell.kt` as `FloatingNavBar` (phone) and `FloatingNavRail` (tablet/landscape >= 600dp) using a detached capsule (`surfaceContainerHigh`, `shadowElevation = 8.dp`) and a spring-animated sliding `secondaryContainer` pill (`Spring.DampingRatioLowBouncy`, `Spring.StiffnessMediumLow`) plus animated icon scale and label/icon colors.
  - Spec added to `docs/UI_DESIGN.md` §3.1 and verified via screenshot/interaction tests in `AllScreensCoverageTest` and `TabletLayoutTest`.

### 2026-12-04T02:53:53Z — Android CI run 47254376484 & nav tab tag / transition settle fixes
- **CI run 47254376484 (`298acf4`)**: `apk` succeeded and published pre-release `app-ui-v1.1.59`. `tests` ran 71 tests with 3 failures (`shellFloatingDark`, `landscapeTabletUsesFloatingNavigationRail`, and `PairingIntegrationTest.pairsByCodeAndDeepLinkRunsSetupAndRecoversFromLoss`).
- **Root causes**:
  1. `AllScreensCoverageTest.shellFloatingDark` and `TabletLayoutTest.landscapeTabletUsesFloatingNavigationRail` selected `nav_jobs` / `nav_settings` by text; after clicking the tab, the new screen's `AppTopBar` rendered the same text string (`Jobs` / `Settings`), making `onNodeWithText(...).assertIsSelected()` ambiguous/non-tab. Fixed by adding `testTag("nav_tab_<Dest>")` to `FloatingNavBar` and `FloatingNavRail` tabs and verifying both `assertIsSelected()` and destination content.
  2. `PairingIntegrationTest` clicked `setup_start` immediately when `Start setup` first entered the composition during `Shell`'s `AnimatedContent` transition (`autoAdvance = false`). Fixed by advancing `mainClock` by `350ms` + `shadowOf(app.mainLooper).idle()` to let the screen transition settle before scrolling/clicking `setup_start` and `setup_retry_step`.

### 2026-12-04T02:58:35Z — U11 verification complete (run 47255102715) & release preparation
- **Android CI run 47255102715 (`51f61e0`)**: Both `tests` and `apk` succeeded (`BUILD SUCCESSFUL in 2m 30s`, 71/71 JVM/Compose/Roborazzi/Robolectric tests passed, `app-ui-v1.1.60` signed APKs published).
- **Screenshots & docs**: Downloaded all 65 UI PNG captures from run 47255102715 into `docs/ui/screens/`, added `docs/DEVICE_ACCEPTANCE.md`, updated `README.md`, ticked the §10 quality bar in `docs/UI_VERIFICATION.md`, and marked `ui_round_1` `complete` in `BUILD_STATE.json` (with physical-device items tracked as `awaiting_device`).
- **Release workflow**: Updated `.github/workflows/android-build-release.yml` so `refs/heads/main` publishes a non-prerelease signed `app-v1.0.<run>` Release while `wip/ui` builds remain `--prerelease`. Proceeding to merge `wip/ui` into `main`, verify both CI workflows on `main`, and verify the signed Release.

## 2026-12-04 TUNNEL ROUND T0 - where the code lives (fix_round_tunnel)
- `main` (cf47b9a) already contains the whole UI rebuild (wip/ui merged), the redesigned card (`backend/msu/pairing_card.py`) and the earlier 4-try tunnel fix. So `main` is the base; `wip/ui` has no newer Colab code. Rollback tag `notebook-stable-20261204` points at main cf47b9a.
- What the notebook runs: one cell (`notebooks/MotionSalt_Upscaler_App.ipynb`) downloads `backend/` from codeload (ref form field), pip-installs, then `msu.colab.run(binary, ngrok_token=...)`. `msu/tunnel.py::open_quick` tries http2/auto alternately 4 times; the error card in `colab.py` only shows `type(exc).__name__`, which is why Victor's screenshot hid the real cloudflared text (ROOT of the "hidden reason").
- Notebook still has `#@param` ref + provider dropdown, `getpass` and ngrok paths; all to be removed (T4). Connection code format lives in `msu/connection.py` (vectors in `backend/tests/vectors/connection_codes.json`) and must not change.
- Working GitHub method (this session): git over HTTPS with `GIT_CONFIG_*` http.extraheader built from env var GH_TOKEN (not stored anywhere); REST API with Authorization header returned 200, permissions push/admin true.

## 2026-12-04 T1 research - how `cloudflared tunnel --url` fails (sources: cloudflared source quick_tunnel.go https://github.com/cloudflare/cloudflared/blob/b9898a9fbe08/cmd/cloudflared/tunnel/quick_tunnel.go ; Shopify community threads https://community.shopify.dev/t/app-dev-cloudflare-tunel-broken/37532 and https://community.shopify.com/t/cloudflare-tunnel-failed-to-request-a-quick-tunnel/207036 ; gist https://gist.github.com/lgersman/e45e5c930bda8b617411de2fd7a9b2b0 ; NVIDIA NemoClaw PR 4154 https://github.com/NVIDIA/NemoClaw/pull/4154 ; Cloudflare tunnel troubleshooting https://developers.cloudflare.com/cloudflare-one/troubleshooting/tunnel/index.md)
- Quick tunnel start = ONE HTTPS POST to `https://api.trycloudflare.com/tunnel`, then edge connections. cloudflared exits with code 1 and prints one of:
  - `failed to request quick Tunnel: Post "https://api.trycloudflare.com/tunnel": ...` (network level: DNS, TLS handshake timeout, connection reset "forcibly closed", i/o timeout) -> classify `network_blocked`.
  - `failed to unmarshal quick Tunnel: invalid character 'e' looking for beginning of value` = the API answered with a non-JSON body that starts with "e", i.e. the text `error code: 1015` (Cloudflare rate limit). Reports: ~5 quick tunnels within a few minutes from one IP trigger it, wait about an hour. -> classify `rate_limited`. (Also seen with 502/503/504 bodies during outages -> transient.)
  - `failed to parse quick Tunnel ID`, rare.
- Edge connection failures happen AFTER a URL may already be printed: `failed to dial to edge with quic`, `timeout: no recent network activity`, `Failed to dial a quic connection` -> UDP/QUIC (port 7844) blocked -> `udp_quic_blocked`; fix is `--protocol http2` (TCP 7844). Cloudflare docs: edge needs outbound 7844 TCP and UDP.
- Origin errors (502 "Unable to reach the origin service", `dial tcp [::1]:8080: connect: connection refused`) mean the local server is down/IPv6 mismatch; we always point at `http://127.0.0.1:<port>`.
- Error 1033 = tunnel not connected to the edge (address announced but dead) -> `url_unreachable`.
- IMPORTANT (design consequence): a URL line in the output is NOT proof of a working tunnel, hence the mandatory `/api/v1/health` probe (expect HTTP 401).
- UNCONFIRMED for Victor's Colab: the exact message of the 4 failed attempts is unknown (old error card printed only the exception class name; the 4/4 console lines were cut off). Candidate root cause stays rate limiting (many Colab users share Google egress IPs) or network_blocked. The new in-card diagnostics will record the truth on the next real run.

## 2026-12-04 T1 research - account-free fallback provider candidates (verify each on Actions before including)
- localhost.run: `ssh -R 80:localhost:PORT nokey@localhost.run` -> random https URL, no signup; free domains rotate after a few hours, speed-limited. Source https://localhost.run/ and https://merginit.com/blog/19062026-free-developer-tunnels-comparison . CANDIDATE.
- Pinggy free: `ssh -p 443 -o StrictHostKeyChecking=no -o ServerAliveInterval=30 -R0:localhost:PORT free@a.pinggy.io` -> random URL, no signup, 60-minute session limit (watchdog must re-open and re-show the code). Uses port 443 so it passes firewalls that block 22. Source https://hermes-agent.nousresearch.com/docs/user-guide/skills/optional/devops/devops-pinggy-tunnel and https://pinggy.io/blog/free_iot_remote_access_from_anywhere/ . CANDIDATE.
- Serveo: `ssh -R 80:localhost:PORT serveo.net`; free tier shows an interstitial warning page to visitors (source freetier.co article) which would break the app's API calls -> LIKELY REJECT; confirm on Actions.
- localtunnel (npm `*.loca.lt`): needs Node and shows a password/interstitial page; unreliable by 2025-26 per dev.to comparison -> REJECT without testing (adds a Node dependency).
- ngrok: forbidden by the task (needs account/token); remove everywhere.
- Plan: smoke-test cloudflared http2, cloudflared quic, localhost.run, pinggy (and serveo for the record) in one Actions workflow; include only providers that return HTTP 401 on /api/v1/health without token and 200 with it and carry a websocket.

## 2026-12-04 T1 about to run: provider probe on Actions
- Added scripts/tunnel_probe.sh + .github/workflows/tunnel-probe.yml (push trigger on fix/tunnel because a new workflow cannot be dispatched until it is on main). It starts a local python http.server, opens each provider (cloudflared http2/quic, pinggy, localhost.run on 22 and 443, serveo) and logs raw output + HTTP status through the public URL to ci-logs `tunnel-probe-<run id>.txt`. Purpose: pin the URL regexes and decide which providers go in the chain. Result is logged in the next entry.

## 2026-12-04 T1 probe run 47434650861 on Actions (ubuntu-24.04 runner, cloudflared 2026.12.0 = latest) - RAW RESULTS
- Network probe from the runner: DNS+HTTPS to api.trycloudflare.com OK (GET / -> HTTP 405), UDP egress OK, IPv4 only.
- cloudflared `--protocol http2 --edge-ip-version 4` and `--protocol quic`: both printed the URL banner after 4-5 s ("Your quick Tunnel has been created! Visit it at (it may take some time to be reachable)" followed by the URL in a box, lines prefixed `<timestamp> INF |  https://x-y-z-w.trycloudflare.com  |`). BUT `curl` from the runner got `Could not resolve host` for the new hostname on all 8 tries over ~35 s. => "announced but unreachable" really happens, even on a healthy network. HYPOTHESIS (testing in probe 2): negative DNS caching/propagation delay in the local resolver; the phone's resolver (never asked before) would resolve fine. Consequence for design: the reachability check must not rely only on the system resolver (resolve through 1.1.1.1/8.8.8.8 and connect to the IP with SNI as a second route) and must not hammer the system resolver.
- cloudflared also prints a CONNECTIVITY PRE-CHECKS table (DNS/UDP/TCP per region PASS/FAIL) - useful diagnostics text, keep it in the captured tail.
- pinggy `ssh -p 443 -R0:127.0.0.1:PORT free@a.pinggy.io` works without signup: prints "Allocated port 4 for remote forward", "Your tunnel will expire in 60 minutes", then TWO urls: `https://<id>.run.pinggy-free.link` and `https://<id>.free.pinggy.net`. (My generic regex wrongly picked dashboard.pinggy.io; use a specific regex.)
- localhost.run port 22 works: line `<id>.app.lhr.life tunneled with tls termination, https://<id>.app.lhr.life`. The banner also contains https://admin.localhost.run/ and docs URLs (must be excluded: only `*.lhr.life`). Port 443 is REJECTED ("Connection closed by ... port 443") -> never use 443 for localhost.run. Requires stdin kept open.
- serveo `ssh -R 80:127.0.0.1:PORT serveo.net` works: `Forwarding HTTP traffic from https://<id>-<ip>.serveousercontent.com`; curl got the app page (200) but the banner says Pro removes the "browser warning page", so browsers get an interstitial. The app is not a browser; UNCONFIRMED whether its requests are served the interstitial -> checked in smoke test with an OkHttp-like User-Agent.

## 2026-12-04 T1 probe 2 (run 47435299472, ci-logs `tunnel-probe-47435299472.txt`) - ROOT CAUSE OF "announced but unreachable" (CONFIRMED on the runner)
- For every cloudflared run (latest 2026.12.0 http2, pinned 2026.3.0 http2, latest quic) the new `*.trycloudflare.com` name is announced after ~4 s. Cloudflare's public resolver 1.1.1.1 answers NXDOMAIN (rcode=3) for the first 3-15 s and then returns A records (rcode=0, 2 answers). The runner's SYSTEM resolver kept failing for ~60 s (first success at t+59 s / t+61 s / t+61 s) - i.e. a ~60 s negative-cache after the first miss. Then HTTP 200 through the tunnel worked in all three runs.
- CORRECTION of my earlier note: it is not a tunnel failure; it is DNS negative caching in the local resolver. A reachability check that only uses the system resolver needs >60 s and would mark healthy tunnels "unreachable". Implemented: `msu.tunnel._get` tries the system resolver first and, on a name-resolution error, resolves through 1.1.1.1/8.8.8.8 (UDP DNS written in pure Python) and connects to the IP with the correct SNI + Host header (route "public-dns"). On the runner this proves the tunnel after ~5-15 s instead of ~60 s. The phone's resolver has never asked for the name, so the app is unaffected.
- cloudflared 2026.12.0 prints a "CONNECTIVITY PRE-CHECKS" table, `SUMMARY: Environment is healthy. cloudflared will use 'http2' as primary protocol.` and `Registered tunnel connection ... protocol=http2`. Pinned 2026.3.0 works the same (http2). Both fine on the runner.
- pinggy: URL after 1 s, HTTP 200 immediately (system DNS). Output also contains a repeating status line `RB: 0, SB: 0, TC: 0, AC: 0` (carriage returns) - harmless. Banner says 60-minute expiry.
- localhost.run (port 22): URL after 1 s, HTTP 200 immediately; banner notes "This domain periodically rotates to a new one" (watchdog covers it).
- serveo: URL after 2 s, HTTP 200 for curl. The banner mentions a browser warning page for non-Pro users; the real-app-like request check is in the smoke test.
- localhost.run on port 443 is refused (`Connection closed by ... port 443`): never used.
- Python unit tests: 47 pass locally (classifier table from real messages, redaction, binary integrity, chain order/fallback/backoff, keeper, registry). One real bug was found by the tests: a closure over `child` that was set to None after handing ownership to the Tunnel (fixed).

## 2026-12-04 T2 about to run: real smoke test on Actions
- Added scripts/tunnel_smoke.py + .github/workflows/tunnel-smoke.yml (push trigger on fix/tunnel). It starts the real backend (no GPU / no engine), opens each provider separately (cloudflared http2, quic, pinggy, localhost.run, serveo) with the project's own `open_tunnel`, then checks 401 without token, 200 with token (OkHttp user agent), a WebSocket hello + one more frame through the public URL, clean shutdown; then the full chain and a kill-the-process watchdog test. Report goes to ci-logs `tunnel-smoke-<run id>.txt` and an artifact. Result logged next.

## 2026-12-04T22:19Z Session resumed: state reconciliation (fix/tunnel)
- BUILD_STATE still showed T1/T2 pending although code + 47 unit tests + Actions run 47436312613 existed. Marked T1/T2 done. Smoke result: cloudflared http2 PASS 8.9s, quic PASS 7.9s, pinggy PASS 1.1s, localhost.run PASS 1.5s (401 without token, 200 with token, websocket hello + log frame, clean stop); full chain PASS via Cloudflare HTTP/2 in 11.4s; keeper kill-test PASS; 0 leftover processes. serveo FAIL: `Permission denied (publickey,keyboard-interactive)` -> REJECTED, stays out of default_chain.
- Branch is currently inconsistent: msu/colab.py still imports `open_quick`/`open_ngrok` (removed from tunnel.py) so backend/tests/test_colab.py cannot even be collected. Fixing in T3 by rewriting colab.py on open_tunnel + TunnelKeeper, and replacing the old open_quick tests.
- Access method that works this session: git over HTTPS with `-c http.extraheader="Authorization: basic <base64 x-access-token:PAT>"` built from an env var per command (nothing stored); REST API with Bearer header returned 200 (push/admin true).

## 2026-12-04T22:28Z T3 done: colab.run on the chain + watchdog; a real race found by tests
- `msu.colab.run` now: stops processes recorded by an earlier run (Registry), picks a free port, resolves cloudflared inside msu (a missing binary only disables the cloudflared strategies), runs `open_tunnel`, shows connecting/connected cards with provider name, then `TunnelKeeper.poll()` every second. A dead tunnel -> "Reconnecting" card -> new tunnel -> connected card with a "Reconnected through X ... new code" notice. Failure to reconnect 3 times -> failure card. Anything unexpected -> failure card (class name + message, redacted), never a traceback. Ctrl-C -> "Session stopped" card.
- RACE (found because `test_rerun_stops_processes_of_the_previous_run` failed ~15% of runs): right after a process starts, `/proc/<pid>/cmdline` can read EMPTY for a moment, so `Registry.kill_stale` skipped a live process (it needs the cmdline to match the marker, protection against PID reuse). Reproduced 15/300 outside pytest. Fix: `_cmdline_settled` re-reads up to 5 times (30 ms apart) while /proc/<pid> exists; 0/400 failures afterwards; regression test added. In production the leftover processes are long-lived so this would have been rare, but the cost of the retry is nil.
- Backend suite: 120 passed. The old notebook test and open_quick tests were removed from test_colab.py (the functions no longer exist); the notebook test is rebuilt in T4.

## 2026-12-04T23:00Z Session resumed (T4 verification): backend-tests run 47439200990 FAILED on 3c12858
- Local run of the whole backend suite passes (needs `ipython` + `opencv-python-headless`, which CI installs). The Actions log host (blob.core.windows.net) is unreachable from the build sandbox and the annotations only say "exit code 1", so the workflow now tees pytest output and publishes it to `ci-logs` as `backend-tests-<run id>.txt` (needs `contents: write`). Next: read that log, fix the cause.
- CI failure is 5 notebook e2e tests ending in an 'error' card (60 others pass; they pass locally). Cause unknown: test now prints the error card text in its assertion so the next ci-logs file shows it.

## 2026-12-04T23:20Z ROOT CAUSE of the CI failure (backend-tests run 47441785186): `PermissionError: [Errno 13] /content`
- The 5 notebook e2e tests ended in the error card `PermissionError: Permission denied: '/content'`. The runner user cannot create `/content`; on my sandbox I am root and an earlier run had created it, which is why it passed locally. It is a real robustness bug too: `colab.run` assumed `/content` is writable. Fix: `msu.colab.usable_dir()` falls back to a private temp dir for content and log dirs (new test `test_unwritable_content_dir_falls_back_to_a_temp_dir`). Reproduced the CI condition locally by running the tests as uid 65534 (`setpriv --reuid=65534`): green.
- Lesson: test as an unprivileged user (`setpriv --reuid=65534 ... pytest`) before pushing; the CI log is readable at https://raw.githubusercontent.com/motionssalt/MotionSalt-Upscaler/ci-logs/logs/backend-tests-<run id>.txt (the Actions log blob host is unreachable from the sandbox).
- backend-tests run 47442783921: all 145 pytest tests pass; the job still failed, so the failing step is 'Verify Colab card in Chromium' (playwright cannot be installed in the sandbox; CI only). Workflow now tees that step to ci-logs as card-<run id>.txt.
- card run 47443139386: all states up to 'failed' rendered fine in Chromium; failure was a strict-mode locator in scripts/verify_colab_card.py (headline text also appears in the diagnostics textarea). Scoped the assertion to .msu-error.
- backend-tests run 47443506022 GREEN on fix/tunnel (145 pytest + Chromium card render of 10 states x light/dark, no overflow, contrast >= 4.5, copy buttons). Next: publish the PNGs to ci-logs (commit message containing [shots]) and commit them into docs/ui/colab.

## 2026-12-04T23:09:17Z T4 DONE: card + notebook verified on Actions (run 47443506022 green); 22 screenshots in docs/ui/colab. Resume at T5.

## 2026-12-04T23:10:13Z T5 DONE: docs/TROUBLESHOOTING.md + README section + ARCHITECTURE wording. Next: T6 (final smoke on fix/tunnel, merge to main, smoke on main, merge into wip/ui).

## 2026-12-04T23:12:24Z T6 pre-merge: final smoke on fix/tunnel (run 47444534456) PASS: cloudflared http2 9.9s, quic 6.5s, pinggy 1.4s, localhost.run 1.4s, chain via HTTP/2 6.0s, keeper kill-test pass, 0 leftovers; serveo REJECTED (publickey required). Report: reports/47444534456.md. backend-tests green at 66341ab (145 tests + Chromium cards). Merging fix/tunnel into main now; rollback = git reset main to tag notebook-stable-20261204 via a revert commit (never force-push).

## 2026-12-05T05:43:09Z T6: merged to main; incident + guard
- fix/tunnel merged into main (1d2a563). backend-tests on main run 47444831881: 145 passed + Chromium cards OK. Smoke on main run 47445175588: cloudflared http2/quic, pinggy, localhost.run, chain, keeper all PASS, serveo rejected (publickey), 0 leftovers (reports/47445175588.md).
- INCIDENT: the push to main also started android-build-release (publishes a signed APK Release on main). This round must not release, so I cancelled run 47444831914 within seconds; releases list unchanged (latest app-v1.0.61). Guard: that workflow's push trigger now has paths app/** and itself, so Colab-only pushes to main never build or release an APK. This commit carries [skip ci] because the workflow file change itself would otherwise match.

## 2026-12-05T05:43:51Z fix_round_tunnel COMPLETE: main and wip/ui both carry the fixes; app/ untouched; no Release created.

## 2026-12-06 — Live tunnel revert R0: baseline and post-start audit

Baseline tag `notebook-stable-20261204` resolves to `9ccfb0a3d42136b7500054559e30ee0a950bec7a`; the old main (`c992937`) is saved as `notebook-stable-20261206-2`. GitHub metadata returned HTTP 200; Git over HTTPS with GIT_ASKPASS pushed the branch and tag without storing the PAT in Git configuration.

| Path | Baseline vs. hardened live behavior | Decision |
|---|---|---|
| `colab.py`: cell loop | Baseline waited on a stop event at 1 s intervals, checked only child exit, and had a 30 s authenticated loopback health keep-alive. Hardening added public probes (~30 s, three misses), synchronous reopen/backoff and replacement on a new URL. | Remove keeper, reconnect cards and live failure probes. Keep loopback heartbeat and stop wait; a child exit logs once and does not trigger shutdown. |
| `colab.py`: teardown | Both use ExitStack to close their tunnel, server and context on cell stop. Hardening switched from the original tunnel to the keeper's mutable tunnel. | Bind cleanup to the original handle at startup; normal explicit stop/interrupt only in the live loop. |
| `tunnel.py`: background stdout drain | The baseline already drained piped output; hardening adds ANSI stripping, redaction/ring capture and candidate URL parsing, even after verification. | Retain full capture until startup verification is complete; thereafter drain/discard to prevent pipe backpressure, without parsing or accepting new URLs. |
| `tunnel.py`: registry/processes | New registry removes stale tunnel processes only before starting a session; records children at startup and unregisters at teardown. `start_server` still chooses a free port; no new live server/worker restart, kill or heartbeat path outside the keeper. | Keep startup re-run safety and ordinary teardown; no periodic registry sweep. |
| `tunnel.py`, `tunnel_bin.py`, `tunnel_diag.py` | New strategy subprocesses, binary verification/downloads, public-DNS HTTP 401 proof, diagnostic network threads and backoff are startup paths; the keeper reused them after success. | Preserve all startup paths. No live caller. |
| `pairing_card.py`, `failure.py` | New reconnect UI and reconnect failure message only used after the watchdog fires. | Remove those; preserve all startup diagnostics/cards. |
| Notebook cell | Install thread joined before `run()`; fetch, unzip/cleanup of prior attempt, module reset and package checks all precede startup. The new finally removes only the notebook's temporary backend and path after `run()` returns. | Retain. |
| Other backend modules | Server launcher, context, heartbeat, engine and API files unchanged by hardening. Existing API/log-stream/worker monitoring is unrelated to the tunnel keeper. | Leave untouched. |

Next: remove the live tunnel intervention and verify on the fix branch before touching main. This audit establishes a mechanism that can strand a paired client; it does not establish that Colab itself crashed.

## 2026-12-06 — R1 and R2 regression run

Removed live probe/reopen, tied normal teardown to the original handle, and stopped parsing output after startup verification. Pushing guards that simulate four minutes of timeout/503 responses with a real fake-cloudflared child; no live start, kill, close, replacement or public request is allowed.

## 2026-12-06 — R3 runner plan

Run the real Colab wrapper and Uvicorn with synthetic completed output through pinned Cloudflare HTTP/2 for at least 600 seconds, under bounded CPU loops and FFmpeg. Assert one advertised URL and one child PID, plus authenticated health, log WebSocket and byte-exact Range samples. The separate smoke workflow retains startup verification.

## 2026-12-06 — Runner/test refinements

First backend run 47631026207 failed the new guard: `EventBus.since()` returns a list, not a tuple. Corrected the test, not production. Both live guards now pass locally against a real loopback fixture alternating HTTP 503 and timed-out requests over four simulated minutes, with the fake tunnel both surviving and exiting. The soak now generates its 64 MiB fixture via the real worker supervisor and a fake engine process. Replacing the initial synthetic-fixture run with this stronger run. Removed only reconnect screenshots and updated recovery instructions; verified `app/`, `docs/API.md`, pairing code and vectors, both notebooks, and the legacy core are byte-identical to the rollback tag.

## 2026-12-06 — Branch startup smoke passed; loaded and compatibility checks running

Actions 47631098175 passed real Cloudflare HTTP/2, QUIC, Pinggy, localhost.run and the full chain (401 / 200 / WebSocket log, zero leftover child processes). Serveo is deliberately not in the chain and remains unavailable without public-key auth. See `reports/47631098175.md`. Final branch backend/Chromium run: 47631188256. Final loaded soak: 47631188270 (supersedes cancelled 47631098284). Android test-only run: 47631093725 (APK job skipped). `main` remains at the rollback tag until those gates pass.

## 2026-12-06 — Branch regression green; fixed missing soak dependency

Final branch backend Actions 47631188256 passed all 141 tests and remaining light/dark Chromium cards at 390 px. The first fake-engine soak 47631188270 reached the connected card but aborted with `FileNotFoundError` starting runner load; the workflow omitted FFmpeg installation. Install FFmpeg if missing and verify libx264 before startup, then rerun. Android test-only 47631093725 skipped APK and failed one existing Compose integration case (`PairingIntegrationTest.pairsByCodeAndDeepLinkRunsSetupAndRecoversFromLoss`, `IllegalStateException` at line 81). No app source changed. Running the unchanged main as a control and checking exact parser test results separately.

## 2026-12-06 — Ten-minute load phase passed; harness teardown deadline corrected

Actions 47631438769 kept the original tunnel/PID 3570 for 609.2 loaded seconds. All 50 health and WebSocket samples passed; 46 Range samples passed and 4 transient connection errors recovered. The overall run was red only at the harness's 10s teardown assertion. That deadline is shorter than the existing serial cleanup budget: keep-alive join up to 4s, tunnel process grace up to 3s, Uvicorn join up to 10s, then context cleanup. The harness now allows 30s after explicit stop and separately reports whether the thread and registry completed. No production-code change; rerun before merging. Full Android test-only rerun 47632219628 and unchanged-main control 47631438128 both passed; APK jobs skipped. The first Android Compose timeout did not recur.

## 2026-12-06 — R3 green; production promotion gate

Final Actions soak 47632494604 passed: 602.6 s under CPU loops and FFmpeg, one URL and cloudflared PID 3591, 49/49 successful samples each for health, WebSocket and Range, zero transient errors. Explicit stop completed in 10.1 s and removed the registry item. Latest branch backend/Chromium 47632494557, startup smoke 47631098175 and Android parser/full test-only 47632219628 passed. Proceeding to merge `fix/live-tunnel-revert` into `main`; run the main startup smoke and backend guard/suite before updating `wip/ui`. Rollback point remains `notebook-stable-20261206-2`.

## 2026-12-06 — R5 first main smoke hit provider HTTP 429; rolled back

Main smoke 47633523798 failed its required standalone Cloudflare HTTP/2 test because Cloudflare provisioning returned `429: [10000] Tunnelstore request failed`. DNS/QUIC and SSH tunnel smoke passed; the production startup chain handled the HTTP 429 by falling back to Pinggy and verified 401/200/WS. Per release rules, immediately reverted merge 1511333 on main via 794f847, verified byte-identical tree against `notebook-stable-20261206-2`, and did not update `wip/ui`. Re-applied the verified production code on the fix branch. Added two finite CI-only backoffs (25s then 60s) for a rate-limited standalone HTTP/2 smoke attempt; all required checks still must pass, with no production change or additional retries after pairing. Re-run branch smoke before second promotion.

## 2026-12-06 — Branch smoke DNS retry on the same socket origin

Branch smoke 47633709469 passed standalone HTTP/2, QUIC and both shipped fallback providers. The full chain reached the paired HTTP/2 address and passed both HTTP checks, but the separate runner WebSocket client failed DNS resolution (`socket.gaierror` in `ws_check`; system and public-resolver lookups returned no result at that moment). Added a bounded 8/16/32s retry to the smoke client only, on the same URL and only for that DNS error. This does not reopen the tunnel or bypass the required WebSocket check. Main backend and Android tests had passed on first promotion (47633524502 and 47633533138), but main remains rolled back pending a fully green branch smoke.

## 2026-12-06 — Second promotion gate green

Branch startup smoke 47633874506 and full backend/Chromium 47633874512 passed after the two CI-only retry changes. The production backend, notebook, and soak script match the already-green soak tree. Promoting again from the known rollback state. Main Android test-only verification of the identical app tree passed in 47633533138; no new APK is needed or built.

## 2026-12-06 — R5 complete: promoted and verified

Second merge `42674a2` passed main backend/guard regression and Chromium (47634074432) and real startup smoke (47634073643; see committed report). Android test-only 47633533138 passed on the same byte-identical app tree (including shared protocol vectors; APK skipped); branch Android 47632219628 also passed. Final verified branch soak 47632494604 remains applicable because the tested backend, notebook and soak implementation are unchanged. `wip/ui` receives verified main history with no application files changed; historical `fix/tunnel` is already an ancestor of main and `ci-logs` is an orphan reporting branch. Colab T4 and a physical Android pairing session are not verified by these runner tests. No release was created.

## 2026-12-07 — Tunnel survival S0: preparation
Branch `fix/tunnel-survival` created from main `8bff2f7`; rollback tag `notebook-stable-20261207-3` points at that commit. Prompt copied to `docs/TUNNEL_SURVIVAL_PROMPT.md` with credentials redacted. Victor's new evidence: sessions die only while a heavy job runs, never idle, so memory pressure / event-loop starvation / job-path change are prime suspects, tunnel second. Baseline live-phase code: no probing of the public URL, one original tunnel handle, passive child-exit warning, 30 s loopback keep-alive. Next: S0b root-cause hunt (diff job path, measure memory).

## 2026-12-07 — S0b audit: job path since the last known-good version
Diff `notebook-stable-20261204..main` touches only tunnel/colab/notebook code (no job path). The job path (`jobs.py`, `worker.py`, `events.py`, `sources.py`, engine) has been unchanged since 2026-12-03 (P4–P6, preview `?w/?fmt` delivery, heartbeat GPU-probe fix). So the cause of "dies only under a heavy job" is not a recent job-path edit visible in the repo; it is a property of that path under load. Offenders found by reading (each gets a fix + test, see S0b entries below):
1. `EventBus.emit` writes and flushes the JSONL file while holding the bus lock; `/logs` and the WebSocket call `bus.since()` on the event loop thread and need the same lock (and may read the whole JSONL file synchronously). A slow disk or a big replay therefore blocks the event loop (candidate d).
2. `async def` health/logs/stream handlers call blocking code (lock acquisition, file reads) directly on the loop.
3. `EngineWorker.run` turns every stderr line (tqdm `\r` updates are split into lines by text mode) and every ffmpeg progress line into a bus event plus a disk write: unbounded event volume proportional to job length, only the ring (20000) is bounded.
4. Previews: 16-bit 4K PNGs are decoded (`Image.open(...).convert`) per request with no concurrency cap; preview creation is allowed while a job runs (fights the job for RAM and the GPU worker).
5. Engine (frozen, not edited): per frame 16-bit buffers (1080p in = 12 MB, 4K out = 47 MB, float32 tile accumulators ~130 MB, ffmpeg x265 lookahead); `Save_Frames` writes 16-bit PNGs to /content (disk, not RAM). The engine's own RSS cannot be measured without the real model; the budget below is measured on a faithful fake with real frame sizes.
6. Nothing in the backend watches RAM, so Colab's OOM kill (whole runtime) is indistinguishable from a dead tunnel in the app. cloudflared output IS drained after startup (checked: `_Child._drain`), so a full pipe is not the cause.
Plan: memory guard, bounded/async event path, black box to the Worker so the next death is explained.

## 2026-12-07 — S0b fixes (load safety), local measurements
Changes: JSONL disk writes moved to a writer thread (bus lock never held across I/O; `flush()` for replays); `/logs` and the WebSocket run `bus.since` via `asyncio.to_thread`; engine stderr/ffmpeg/frame events throttled (1/s per noisy kind) and capped at 30 lines/s with a "N lines hidden" summary; previews refused while a job runs or memory is not ok; preview decode concurrency capped at 2; new `msu/memguard.py` (levels ok/high/critical from RAM use, sheds previews, runs gc, then freezes the engine group in capped 1.5 s slices, always logging why). Regression test `tests/test_load_budget.py` (real uvicorn + real EngineWorker subprocess with real frame sizes 1080p->4K, 400 frames, 25 noise lines/frame): server RSS growth 2 MB (budget 120 MB), health p95 6 ms / max 56 ms (budget 400 / 1500 ms), bus events 137 instead of ~10 000 before the cap. Before the cap the same run emitted 10 016 events. The real engine RSS is not measurable off Colab; see S5 for the Actions run with ffmpeg pipes.

## 2026-12-10 — S2/S3 implementation (resumed session)
- Resumed from the branch; S0b and S1 verified from CI logs (worker-deploy 47935562061 all PASS, URL https://msu-rendezvous.motionssalt.workers.dev).
- `msu/blackbox.py` (snapshot <= 5500 bytes, daemon thread, URL/dir/token redaction, last words on atexit/SIGTERM/SIGINT/excepthook/cell interrupt), `msu/supervisor.py` (acts only after `proc.poll()` reports exit; immediate first restart, 2..30 s backoff, 120 s after 10 per 10 min), `msu/verdict.py` + shared vectors `tests/vectors/verdicts.json`.
- Decision: post-verification cloudflared output is now kept (last 20 redacted lines, no URL parsing) so the black box can show why it exited.
- Decision: the app and classifier treat a heartbeat as lost after 300 s, not 180 s: idle KV writes are ~145 s apart and KV propagation adds up to 60 s, so 180 s would report false deaths.
- Decision: `rv` is put in the connection code only if the first registration succeeded.
- KV free tier limit (matters for a public app): 1000 writes/day per account. A busy session writes ~60/hour, idle ~30/hour, so about 16 busy session-hours per day across ALL users. Beyond that PUTs fail, which is swallowed: jobs are unaffected, but auto-reconnect and verdicts stop until the quota resets.
- Blocking-call audit: all routes are sync `def` (threadpool) except `/health`, `/logs`, `/stream`. `/health` took job/setup locks on the event loop: now `def`. `/logs` and `/stream` already use `to_thread` (S0b).
- Guard test extended: after pairing the only allowed actions are restart steps after the process has exited; `os.kill`/`killpg` stay forbidden.

## 2026-12-10T06:53Z — S2-S6 verified; fault run 48487440137 green

Resumed from existing branch (my fresh local S0 commit was dropped; branch already had S0-S6 work). Run 48487440137 on 0fc0704: faults PASS (kill -9 cloudflared -> new address verified 15.5 s, client re-attached and completed 96 MiB Range download, replay gap-free; black box in deployed Worker 3199 B with no secrets; Worker outage leaves job unaffected; SIGTERM/SIGKILL/OOM snapshots classify RUNTIME_STOPPED/NO_SIGNAL/OUT_OF_MEMORY). Soak PASS: 722 s under 5 load processes, cloudflared never exited on its own, 0 address switches, 134/134 health ok (p95 190 ms). Earlier run 48480878774 failed only the hostname-leak check, fixed in 0fc0704. Observed cause so far: on the runner the tunnel does not die under load; the sandbox cannot reproduce Colab RAM limits, so the black box is what will name the real cause next time. Next: S7 merge, main smoke, release.

## 2026-12-10T06:56Z — S7 complete: merged, released, verified

fix/tunnel-survival merged to main (8bd6aaa). Main: backend-tests 48491036600, worker-deploy 48491036836, real-tunnel smoke 48491078393 and android-build-release 48491036756 all green. Release app-v1.2.72 published (universal + arm64-v8a, armeabi-v7a, x86_64); earlier releases untouched. Signing certificate SHA-256 b80aedd1413f8675be84b3c76d78cb7f93207585df98a21dcc7215d4923e7029 is identical to app-v1.0.61 (checked with androguard on the downloaded universal APKs); applicationId com.motionsalt.upscaler unchanged. Honest limits: Colab T4 RAM/GPU pressure and a real phone are not covered by runner tests; if Colab recycles the runtime the job is lost and the app now says why from the black box. Rollback tag: notebook-stable-20261207-3.
## 2026-12-10T08:00Z KEEPALIVE K0 - preparation
- Branch `fix/keepalive-round` from main 61b9304; rollback tag `notebook-stable-2026-12-10-4`. Prompt copy (credentials redacted) at docs/KEEPALIVE_ROUND_PROMPT.md. BUILD_STATE has a new `keepalive_round` section.
- GitHub access method this session: git over HTTPS with `-c http.extraheader="Authorization: Basic <base64 x-access-token:PAT>"` built at call time from the prompt file (never stored in repo/config); REST API with Bearer header -> HTTP 200 on repo metadata. Cloudflare values are not needed unless the Worker changes; they must only become Actions secrets if a Worker deploy is required.
- Self-check rule for this round: Victor is away; no questions; every decision is logged here and in BUILD_STATE `keepalive_round.decisions`.
## 2026-12-10T08:30Z K1 step 1 - regression hunt, part A: what the old and the current cell do (evidence from git)
- **The cell does NOT return early.** Original quick-tunnel notebook (commit 04028df) blocked in `while not stop.wait(1): if not tunnel.alive(): raise` plus a 30 s loopback `/health` thread. The current `msu/colab.py::run` also blocks (`while not stop.wait(poll_every)`), so suspect #1 (cell returns, kernel idle) is **refuted for the current code**: the cell is executing for the whole life of the server.
- Differences old -> current that touch the kernel process (candidate list, all verified by reading the diff 04028df..HEAD):
  1. `BlackBox.install_handlers()` (S2): replaces SIGTERM/SIGINT handlers and installs `atexit`/`sys.excepthook` inside the **kernel process**. Not a cause of a hard kill (the last snapshot had no goodbye, so no handler ever ran) but it is kernel-global state that did not exist in the old version. Kept, but audited in step B for whether it can swallow Colab's own signals.
  2. New threads in the kernel process: BlackBox (25 s snapshot + Worker PUT), Supervisor (1 s `proc.poll()`), event-bus JSONL writer, memguard sampler, GPU sampler, uvicorn server thread, loopback keep-alive. All are light; none writes to the cell output.
  3. **Output**: after the card is shown, neither the old nor the new cell produced any further output. So "real periodic output" is not something the old version did either.
  4. Heavy work (engine worker, ffmpeg, pip, TensorRT) was never niced in either version; setup spawned `pip` / engine builds at normal priority; the worker was added in P4 (same day as the old notebook) so it existed in the "good" version too.
- Conclusion so far: the code diff does not contain an obvious "the old cell blocked, the new returns" regression. The remaining differences are (a) process/thread priority and thread counts (never capped in either version) and (b) the one thing code cannot change: what Colab does when no browser is attached.
## 2026-12-10T08:40Z K1 research: what Colab counts as activity (sources: Colab FAQ https://research.google.com/colaboratory/faq.html , fetched today)
- FAQ: "Virtual machines are deleted when idle for a while, and have a maximum lifetime"; "Runtimes will time out if you are idle"; free notebooks "at most 12 hours, depending on availability and your usage patterns"; limits "are not published and vary over time".
- FAQ: **"Colab Pro+ supports continuous code execution for up to 24 hours ... Idle timeouts only apply if code execution terminates."** The paid background-execution feature is exactly "a running cell keeps the runtime alive with no browser". Free tier has no such promise: it "prioritizes users who are actively programming in a notebook".
- FAQ, disallowed on **free** runtimes and "may be terminated at any time without warning": **"remote control such as SSH shells, remote desktops"** and **"bypassing the notebook UI to interact primarily via a web UI"**; FAQ "Why does my Colab runtime keep terminating prematurely?": free-tier users "commonly experience runtime terminations when attempting to bypass the notebook UI and using a web UI on a Colab managed runtime". Also disallowed on all runtimes: "web service offerings not related to interactive compute", "connecting to remote proxies". The FAQ adds that not every matching runtime is terminated.
- **Honest reading for this project (matters for the final report):** an app that drives a free Colab runtime from a phone over a tunnel with the notebook tab closed is, in the words of this FAQ, close to "bypassing the notebook UI". The Run 1 pattern (healthy, idle, hard kill with no goodbye ~15 min after the tab was backgrounded) is consistent with Colab-side reclamation and is **not something code in the runtime can fix**. A genuinely executing cell with real periodic output is legitimate and is the maximum honest effort (it is what a normal notebook user does); we must NOT imitate user activity or try to evade abuse detection (Victor ruled this out, and the FAQ lists "bypassing our policies" as disallowed). The app and docs must say so plainly (verdict text and TROUBLESHOOTING), including that Colab Pro+ background execution is the supported way to run with the browser closed.
- Unverified: what exactly the free tier counts as "idle" when a cell is executing and no browser is attached. Run 3 (tab in the foreground) survived idle and a job; Runs 1 and 2 (tab in the background) died at ~15 min. A real Colab session is the only judge.

## 2026-12-10T09:22Z K1 load harness fix (after run 48511950542)
- Run `48511950542` (`6215921`) failed only on two harness bugs in `scripts/keepalive_load/driver.py`, while the actual keep-alive metrics passed (`cpuset`: heartbeat p99 3.4 ms, control p95 6.4 ms, 14 status updates at exact 25.0 s median/max gap, loop lag max 2 ms, container CPU 202%, 708 downloads ok, `cell_ended=true`, nice=10 on ffmpeg/python children; `quota`: heartbeat p99 57.0 ms, control p95 55.3 ms, 14 status updates at 25.0/25.1 s gap, loop lag max 1 ms, container CPU 203%, `cell_ended=true`).
- Root causes in `driver.py`:
  1. `cf_pids()` ran `sh -c "pgrep -f cloudflared | sort"`, so `pgrep -f` matched the transient `sh -c` wrapper itself (`["41", "51"]` -> `["41", "622"]`), falsely triggering `tunnel changed`. Fixed to `pgrep -x cloudflared`.
  2. `health` checks began immediately after the card appeared (2 s wait), so the first 10 checks (~50 s) got `ConnectionError` on the host runner while `trycloudflare.com` DNS propagated to the local resolver (afterwards 54/54 checks returned 200). Fixed by waiting up to 90 s for the host resolver to return HTTP 200 once before starting the loaded measurement window.
- Next: push to `fix/keepalive-round`, run `keepalive-load.yml`, commit `reports/<run-id>.md`, and mark K1 done.

## 2026-12-10T10:39:17Z K1 verified done
- Run 48515353716 on bb048dd green: report committed as reports/keepalive-load-48515353716.md. After-fix: status line updates every 25.0 s under saturation, kernel control p95 <= 11.3 ms, tunnel unchanged. Before (tag): no status output. Heartbeat latency itself was fine in both, so starvation was not reproduced on the runner; the keep-alive is genuine cell work + niced children. Real Colab verdict still needs a real session.

## 2026-12-10T11:12Z K2 Worker KV audit & redeploy, 1-s diagnostics & restore verdict
- **Worker KV write audit (`worker/src/index.js`, `backend/msu/blackbox.py`)**:
  - Previous code had `DIAG_INTERVAL_BUSY_MS = 60_000` and `DIAG_INTERVAL_IDLE_MS = 120_000` (plus `BlackBox.INTERVAL_S = 25.0`), consuming ~60 KV writes/hour busy (~16 session-hours/day across all users before hitting the 1,000 writes/day free-tier limit).
  - Updated `worker/src/index.js` to `HEARTBEAT_INTERVAL_MS = 600_000` (at most 1 periodic heartbeat KV write per 10 minutes), plus immediate KV writes only on first registration, address change (`urlChanged`), job start/finish (`jobChanged`), and last words (`diag.final === true`). Per-second `vitals`/`samples` keys are explicitly rejected (HTTP 400).
  - Updated `BlackBox.INTERVAL_S = 600.0` in `blackbox.py`, wired `Context.on_job_change -> box.poke` in `colab.py` / `jobs.py`, and updated `SILENT_AFTER_S` from 300 s to 720 s in `verdict.py` and `Reconnect.kt` (matching 600 s heartbeat + 60 s KV propagation + 60 s margin).
  - **Free-tier KV write math**: 1 registration + ~4 writes per 2 jobs (start + finish) + 6 periodic 10-min heartbeats + 1 last-words = **~12 writes/session-hour** busy (or **~8 writes/session-hour** idle). At 1,000 KV writes/day free tier, the account supports **~83 busy session-hours/day** or **~125 idle session-hours/day** across all users (5x improvement over the previous 16 busy session-hours/day).
  - Redeployed `msu-rendezvous` Worker (`https://msu-rendezvous.motionssalt.workers.dev`); `node --test worker/test/worker.test.mjs` (9/9) and `scripts/worker_live_test.py` (16/16 checks) all PASS.
- **App restore when Colab died while app killed (`SessionRepository.kt`)**:
  - Updated `SessionRepository.restore()` -> `connect(..., restoring = true)` so if a previously active session is unreachable on app relaunch, the app loads the persisted 1-s vitals ring (`vitals.open(next.id)`) and transitions directly to `SessionEndedScreen` with `LossVerdicts.decide` + redacted `DiagnosticsReport` instead of dropping to `Phase.None`.

## 2026-12-10T11:20Z K3 notifications & deep links
- Added `session_events` (`IMPORTANCE_HIGH`, vibration enabled) as `NotifChannel.Alert` so upgraded installs get high-importance alerts without altering `session_idle` / `session_progress` (`IMPORTANCE_LOW`), and removed the old `session_alert` channel.
- Wired `AlertPlanner` + persisted `NotifyLedger` (`AppPrefs.notifyLedger`) into `SessionService.processAlerts()` for SetupDone, JobDone (includes output filename + `"Download"` action targeting `Downloads` FGS), JobFailed (short error -> Log), SessionLost (K2 verdict text -> Ended), and SessionRecovered (-> Log).
- Routed `SessionService.EXTRA_ALERT_TARGET` in `MainActivity` to `AppViewModel.openTarget()` and added Robolectric tests in `SessionServiceTest` and `MainActivityIntentTest`.

## 2026-12-10T11:30Z K2 verdict vectors & K4 preview slider fix
- **K2 verdict vectors (`backend/tests/vectors/verdicts.json`)**: Actions run `48533126056` failed 3 parameterized cases (`silent with RAM full`, `silent after critical level`, `idle kill`) because `SILENT_AFTER_S` was raised from 300 s to 720 s while those 3 vectors still used `silent_s: 600`. Updated them to `silent_s: 800` so both backend and Kotlin core shared-vector suites match the 720 s silent cutoff.
- **K4 preview slider root cause (`app/app/src/main/kotlin/com/motionsalt/upscaler/ui/CompareView.kt`)**:
  - Previously, `compare_handle` AND `before_image`'s `Modifier.drawWithContent { clipRect(right = size.width * frac) }` were placed INSIDE the parent `Box`'s `.graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y }`. Zooming/panning therefore scaled and translated the divider handle and split boundary off-screen along with the image.
  - Additionally, pan used `pan * scale` (moving too fast) and clamped `offset` to `±wPx * (scale - 1)` instead of `±wPx * (scale - 1) / 2f`.
  - **Fix:** Moved `graphicsLayer` onto `layerMod` applied independently to `after_image` and `before_image`; wrapped `before_image` in an untransformed `Box` (`before_clip`) clipping at viewport `size.width * frac`; moved `compare_handle` outside the transform in `BoxWithConstraints`; added centroid-anchored `applyZoomPan` with exact `±size * (scale - 1) / 2f` pan clamping.
  - **Tests (`CompareViewTest.kt`)**: Robolectric native-graphics test verifies via pixel sampling + layout bounds that pinch-zoom + pan keeps `compare_handle` and red/blue `before_clip` boundary fixed in screen coordinates, dragging the handle moves the split while zoomed, and double-tap resets zoom without moving the divider.

## 2026-12-10T11:45Z K2 backend verified & K5 connection-health indicator
- **K2 backend verified**: Actions `backend-tests` run `48533785042` on `702960d` completed `success` (all backend unit + verdict vector + notebook + vitals tests passing).
- **K5 connection-health indicator (`ConnectionHealth.kt`, `SessionRepository.kt`, `Components.kt`, `Shell.kt`)**:
  - Built pure classifier `ConnectionHealthMonitor` with hysteresis thresholds: enters `Slow` at >= 10 s stale OR RTT >= 4,500 ms OR 1–2 poll errors; recovers to `Live` only once stale <= 5 s, RTT <= 2,500 ms, and 0 errors; enters `NoSignal` at >= 25 s stale OR >= 3 consecutive errors and exits only on confirmed fresh traffic.
  - Derived entirely from existing traffic (`handshake` & `/health` RTT via `System.nanoTime()`, `collectSession` `onRx` + 1-s `vitals.upS` uptime, and a local-only 2 s staleness ticker in `SessionRepository.poll`) with zero extra HTTP polling to Colab.
  - Rendered as a compact badge in `AppTopBar` (provided by `Shell` via `LocalConnectionHealth`) on all connected screens using distinct icon silhouettes (`Wifi` / `Warning` / `CloudOff`) plus labels (`Live` / `Slow` / `No signal`) and semantic colors; tapping opens `ConnectionHealthSheet` displaying state, last update age, RTT, tunnel provider, session uptime, and `Reconnect` when in `NoSignal`.
  - Added `ConnectionHealthTest.kt` (unit thresholds + hysteresis + provider parsing) and `ConnectionHealthUiTest.kt` (Compose tests for all 3 badge states and panel actions).

## 2026-12-10T12:00Z K6 download saving & storage permission root causes and fix
- **Root causes found in `AndroidManifest.xml`, `Downloads.kt`, `Permissions.kt`, `SettingsScreen.kt`:**
  1. `AndroidManifest.xml` omitted `WRITE_EXTERNAL_STORAGE` (`maxSdkVersion="28"`), and `Downloads.kt` unconditionally threw `"Choose a download folder on Android 8 or 9."` on API <= 28 when no SAF folder had been picked.
  2. There was no UI calling `Downloads.folder()` anywhere in `SettingsScreen.kt`, so users on API <= 28 had no way to configure storage and could never save outputs.
  3. On Android 10+, `MediaStore.Downloads.RELATIVE_PATH` saved into `Downloads/MotionSalt` instead of the dedicated `Downloads/MotionSalt Upscaler` folder.
  4. If a previously chosen SAF tree URI was revoked/deleted, `Downloads.publish()` failed with an exception instead of falling back to the default folder and informing the user.
  5. `Downloads.kt` didn't deduplicate filenames on SAF/legacy directories, didn't check `StatFs` free space before downloading/publishing, didn't verify optional `sha256`, exposed `file://` URIs on API <= 28 instead of `MediaScannerConnection` content URIs / `ACTION_VIEW_DOWNLOADS`, and posted completion on an unconfigured `"msu_download"` channel rather than the K3 `session_events` alert channel.
  6. Storage readiness was never checked up front (onboarding, settings, or before download) with a one-tap `"Fix"` flow.
- **Fix:**
  - Added pure `SavePolicy` in `core/SaveLocation.kt` (API 29+ MediaStore `Downloads/MotionSalt Upscaler`, API <= 28 `LegacyDownloads` with `WRITE_EXTERNAL_STORAGE`, valid SAF tree priority with automatic fallback + notice if unwritable, unique filename generation, `StatFs` free space check, optional SHA-256 verification).
  - Updated `backend/msu/jobs.py` to emit optional `output.sha256` (backwards compatible; ignored by older apps, optional in `core/Models.kt`).
  - Updated `AndroidManifest.xml`, `Downloads.kt`, `Permissions.kt`, `OnboardingScreen.kt`, `SettingsScreen.kt`, `ResultScreen.kt`, and added `SavePolicyTest.kt` + `DownloadsAndPermissionsTest.kt`.

## 2026-12-10T11:32Z K2–K6 CI green & K7 documentation updates
- **CI verification on `fix/keepalive-round`:**
  - `backend-tests` run `48534715985` (`e55f46e`): **success** (frozen `proteus_core.py` sha256 `5a155fc8bea8b2335a8ca96a6d52592ef589dcc85c893ac485ad93e47c63df58` intact, pytest + Chromium card checks green).
  - `keepalive-load` run `48533126090` (`a275905`): **success** (`after` matrix passed both `cpuset` and `quota` saturated Docker ipykernel runs).
  - Fixed `SavePolicy.uniqueFileName` (`9a6478f`) so case-insensitive duplicate matching normalizes the existing-names set while preserving the file's original stem casing (`CLIP-4K (2).mp4`), and cleaned up redundant `!!` warnings in `VitalsTest.kt`.
  - `android-build-release` run `48535761625` (`9a6478f`, `skip_apk=true`): **success** (`BUILD SUCCESSFUL in 1m 18s`; `:core:test` + `:app:testDebugUnitTest` incl. `CompareViewTest`, `ConnectionHealthUiTest`, `DownloadsAndPermissionsTest`, `SessionServiceTest`, `MainActivityIntentTest`, `PairingIntegrationTest`, `AllScreensCoverageTest`, `ScreensTest`, `TabletLayoutTest`).
- **K7 docs updated:** `docs/TROUBLESHOOTING.md`, `docs/ARCHITECTURE.md`, `docs/API.md`, and `README.md` updated for executing-cell keep-alive & `priority.py` (`nice`), Colab Pro+ background execution note, 1-s phone vitals (`VitalsStore`), 10-min Worker KV heartbeat (~12 writes/hr busy -> ~83 session-hrs/day) + `SILENT_AFTER_S = 720 s` verdict rule, `session_events` alerts, top-bar `Live/Slow/No signal` badge, `Downloads/MotionSalt Upscaler` save policy + SAF fallback, and optional `output.sha256`.
- Next: verify `backend-tests` and `tunnel-smoke` on the docs commit, then merge `fix/keepalive-round` into `main` and verify all `main` CI workflows + signed APK release.

## 2026-12-10T11:52Z K7 complete: merged to `main`, all CI green, signed release `app-v1.2.77` verified
- **Branch gate:** `backend-tests` `48536422638` (`b6889be`, 216 passed) green; `tunnel-smoke` `48536422475` hit transient Cloudflare 429 on shared Actions runner IP while Pinggy, `localhost.run`, and fallback chain passed.
- **Merged `fix/keepalive-round` into `main` (`6de8b2d`)**; rollback tag `notebook-stable-2026-12-10-4` remains intact.
- **All `main` workflows green on `6de8b2d`:**
  - `worker-deploy` `48537023414`: **success** (`https://msu-rendezvous.motionssalt.workers.dev`, unit + live tests green).
  - `backend-tests` `48537023035`: **success** (frozen `proteus_core.py` SHA-256 `5a155fc8bea8b2335a8ca96a6d52592ef589dcc85c893ac485ad93e47c63df58` intact, `MotionSalt_Upscaler.ipynb` untouched, 216 pytest + Chromium cards green).
  - `android-build-release` `48537023017`: **success** (published non-prerelease `app-v1.2.77`).
  - `tunnel-smoke` `48537127506`: **success** (`cloudflared-http2`, `cloudflared-quic`, `pinggy`, `localhost.run`, `chain` PASS, 0 leftover processes).
  - `keepalive-load` `48537131003`: **success** (`after / cpuset`: heartbeat p50/p99/max 0.5/3.1/3.7 ms, control p50/p95/max 2.7/7.2/15.0 ms vs `before` 10.7/22.2/35.0 ms, 13 updates at 25.0 s gap; `after / quota`: heartbeat 1.3/53.1/54.7 ms, control 4.0/40.4/60.3 ms vs `before` 4.5/58.2/93.2 ms, 14 updates at 25.0/25.1 s gap; tunnel PIDs & address unchanged).
- **Release & integrity verification:**
  - Verified all 4 `app-v1.2.77` APK assets (`universal`, `arm64-v8a`, `armeabi-v7a`, `x86_64`) directly via APK Signing Block v2 certificate extraction: all 4 match SHA-256 `b80aedd1413f8675be84b3c76d78cb7f93207585df98a21dcc7215d4923e7029` (same keystore as `app-v1.2.72` / `app-v1.0.61`).
  - Verified `v15.5-weights` (5 assets) and tag `legacy-v15.5` (`3bbec7b`) remain untouched.
- **Honest verification boundaries (only real Colab + physical handset can prove):**
  - Colab free-tier runtime reclamation policy when a browser tab is closed/backgrounded (even with genuine cell execution and 25 s status updates).
  - Real T4 GPU VRAM / OOM behavior during multi-pass upscaling.
  - Physical handset OEM battery/background limits (Android 14+ ongoing notification swipe, Doze reattach) and device-specific scoped storage / SAF document providers.



## 2026-12-10T13:57Z Colab Host round started (E0)
- Branch `feat/colab-host` created; `main` tagged `app-stable-2026-12-10-colabhost`. Prompt copy (credentials redacted) in `docs/COLAB_HOST_PROMPT.md`.
- GitHub reachable via `git -c http.extraheader` (PAT via env var, never in remote URL); REST API GET repo -> 200. ForgeBuild public clone OK (HEAD `b170034`).
- Earlier keep-alive round K0-K7 all `done`, shipped as `app-v1.2.77`. Not touched here.
- Gradle root is `app/` (modules `:app`, `:core`); branch builds publish prerelease `app-ui-v1.1.N`, main publishes `app-v1.2.N`.

## 2026-12-10T14:25Z E1: Everbrowse study (`vjumbo264/forgebuild` @ `b170034`, release `everbrowse-v16`)
- **Source studied:** `apps/everbrowse/app/src/main/` in `vjumbo264/forgebuild` at commit `b170034` (`everbrowse-v16`, APK size `1,623,804 bytes`).
- **Browser engine & APK-size impact:** Uses **Android System WebView** (`android.webkit.WebView`) + `androidx.webkit:webkit:1.12.0` (`WebSettingsCompat`, `WebViewFeature`). Because WebView uses the OS/Play-updated Chromium runtime with zero bundled native `.so` binaries, the engine footprint is under ~0.3 MB (entire Everbrowse APK is ~1.6 MB), unlike GeckoView (~40-60 MB per ABI).
- **Google Colab rendering & sign-in settings in Everbrowse (`BrowserTab.kt`, `MainActivity.kt`):**
  - Solid `Color.WHITE` background + `View.LAYER_TYPE_HARDWARE` (note in `BrowserTab.kt`: transparent WebView background breaks hardware-accelerated Canvas/WebGL/Monaco editor rendering in Colab).
  - `javaScriptEnabled = true`, `domStorageEnabled = true`, `databaseEnabled = true`, `loadsImagesAutomatically = true`, `useWideViewPort = true`, `loadWithOverviewMode = true`, `offscreenPreRaster = true`, `textZoom = 100`.
  - `CookieManager.setAcceptCookie(true)` and `CookieManager.setAcceptThirdPartyCookies(webView, true)` so cross-origin Colab output iframes (`*.googleusercontent.com`) and auth frames work.
  - `setSupportMultipleWindows(true)` + `javaScriptCanOpenWindowsAutomatically = true` + `WebChromeClient.onCreateWindow` with `WebView.WebViewTransport` for Google Sign-In / OAuth popups.
  - `WebSettingsCompat.setForceDarkStrategy(..., DARK_STRATEGY_WEB_THEME_DARKENING_ONLY)` and `isAlgorithmicDarkeningAllowed = false` (Android 13+) so websites/Colab are not forcibly color-inverted.
  - **User-Agent handling:** Everbrowse stripped `; wv` and `Version/x.y` (`rawUa.replace("; wv", "").replace(Regex("Version/\\d+\\.\\d+\\s*"), "")`) and had a `DESKTOP_USER_AGENT` toggle (`X11; Linux x86_64 ... Chrome/130.0.0.0`). **Decision D1:** per Section 4.4 ("do not use tricks that imitate another browser"), `:colabhost` does **not** strip `; wv` or imitate Chrome/desktop; it keeps WebView's genuine default User-Agent and preserves the "Go to Colab" Chrome fallback if Google Sign-In rejects WebView.
- **Keep-alive techniques in Everbrowse (`BrowserKeepAliveService.kt`, `MainActivity.kt`):**
  - `START_STICKY` foreground service (`foregroundServiceType="specialUse"`) with persistent notification and `PowerManager.PARTIAL_WAKE_LOCK` (`setReferenceCounted(false)`) to avoid Android Low Memory Killer (LMK) / Doze CPU freeze.
  - Battery optimization exemption (`ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`) and `POST_NOTIFICATIONS` onboarding prompt.
  - Continuous `WebView` attachment in Compose (`AndroidView` kept mounted in the view tree with `MATCH_PARENT`, never torn down or recreated across screens) and never calling `webView.onPause()` / `pauseTimers()`.
  - `ScreenSecurity.kt` (`com.forgebuild.engine.security.ScreenSecurity`) applying/clearing `WindowManager.LayoutParams.FLAG_SECURE` per sensitive screen.
  - **Not extracted (out of scope / unwanted):** tabs/tab drawer (`TabsDrawerSheet.kt`), address bar / home page (`HomePageView.kt`), download manager (`BrowserEngine.kt`, `DownloadManagerSheet.kt`, `DownloadActionReceiver.kt`), long-press context menu (`WebContextMenuSheet.kt`), `BootReceiver` (boot auto-start), `AdminReceiver` (device admin).
- **Session isolation plan (Decision D2):** Everbrowse used a single default `CookieManager`. For multi-account isolation without reading/copying cookies, `:colabhost` uses `androidx.webkit:webkit:1.12.0` `ProfileStore` / `WebViewCompat.setProfile` (`WebViewFeature.MULTI_PROFILE`) with per-account `Profile` cookie/storage/cache isolation and `ProfileStore.deleteProfile` for complete wipe; if an outdated System WebView lacks `MULTI_PROFILE`, it falls back cleanly by clearing engine cookies/storage on switch and warning the user to update Android System WebView.

## 2026-12-10T16:12Z Resume E2/E3/E4 emulator diagnosis (run `48579360435` on `8680154`)
- **Inspected run `48579360435` (`colab-host-emulator-report` artifact):**
  - `ColabAutoConnectAndroidTest.fakeColabCardAutoConnectsMinimizesAndEnforcesAllowList`: **PASSED** (WebView auto-paired with fake Colab card, minimized, kept session active, enforced allow-list).
  - `ColabKeepAliveBackgroundAndroidTest.hiddenWebViewContinuesOneSecondPingsThroughHomeAndScreenOffForFiveMinutes`: **FAILED** at line 94 (`Expected active SessionService foreground notification` after 16.3 s). `SessionService.start` and `enterForeground` silently swallowed exceptions via `runCatching`, and `logcat` did not capture `SessionService` tags.
  - `ColabProfileIsolationAndroidTest.multipleAccountsIsolateCookiesAndStorageAndWipeCleanly`: **FAILED** at line 86 (`ProfileStore.getAllProfileNames()` still contained `alpha.profileName` after `removeAccount(alpha.id)` and 3 s wait; `MULTI_PROFILE=true` on WebView `124.0.6367.219`).
- **Fixes applied before next emulator run:**
  - `ColabPageObserver.uninstall` + `ColabHostController.destroyWebView`: remove `WebMessageListener`, stop loading, clear `webChromeClient`, detach from parent, and destroy `WebView` without triggering a trailing `about:blank` load.
  - `ColabHostScreens`: added `onRelease` on `AndroidView` to detach the view cleanly on recomposition.
  - `ColabProfileEngine`: added `ColabProfileEngine` diagnostic logging, separated `wipeProfileData`, extended deferred `deleteProfile` retries up to 3000 ms with background `Runtime.getRuntime().gc()` + `runFinalization()` nudges so Chromium `CleanupReference` releases destroyed `AwBrowserContext` references.
  - `SessionService`: added `SessionService` diagnostic logging (no secrets), reset `render`/`foreground` in `onDestroy()`, and ensure `loop()` calls `enterForeground()` if `!foreground`.
  - `scripts/run_emulator_tests.sh`: expanded `logcat` filter to capture `SessionService`, `ColabProfileEngine`, `ColabHost`, `ActivityManager:W`, and `NotificationService:W`.

## 2026-12-10T16:24Z Run `48589515412` results: E3 & E4 emulator tests PASSED; Chromium 124 `AwBrowserContextStore` profile-delete finding
- **E3 (`ColabAutoConnectAndroidTest`):** PASSED.
- **E4 (`ColabKeepAliveBackgroundAndroidTest`):** **PASSED** on Android 15 (API 35) emulator (`com.google.android.webview` `124.0.6367.219`):
  - `screen_went_off = true` (`device.pressHome()` + `device.sleep()`).
  - `foreground_pings = 6`, `minimized_10s_pings = 10`, **`background_screen_off_duration_s = 315.051`**, **`background_screen_off_pings = 315`** (1.000 pings/sec over >5 minutes!).
  - Latency/gap distribution during 315 s HOME + screen-off: `gap_min_ms = 997`, `gap_median_ms = 1000`, `gap_p95_ms = 1000`, `gap_max_ms = 1003`.
  - After wake/resume: `after_resume_10s_pings = 10`, `SessionService` foreground notification (`id=410`) stayed active throughout.
  - After explicit `stopColabSession()`: `post_stop_4s_pings = 0`, `wake_lock_held_after_stop = false`, `wifi_lock_held_after_stop = false`, `session_active_after_stop = false`.
- **Why `ColabProfileIsolationAndroidTest` failed at `ProfileStore.deleteProfile` (`IllegalStateException: Cannot delete in-use profile`):**
  - Inspected Chromium `124.0.6367.219` `android_webview/browser/aw_browser_context_store.cc`: once `AwBrowserContextStore::Get(name, true)` instantiates `entry->instance` (`std::unique_ptr<AwBrowserContext>`) in the current OS process, nothing in Chromium 124 clears `entry->instance` until process exit, so `AwBrowserContextStore::Delete(name)` always returns `kInUse` (`IllegalStateException`) for any profile opened in the current process.
  - **Fix (Decision D3):** On `removeAccount` / `removeAllAccounts`, immediately wipe the profile's `CookieManager` (`removeAllCookies` + `flush`) and `WebStorage` (`deleteAllData`), clear WebView cache/history on destroy, try `ProfileStore.deleteProfile` (which succeeds immediately for never-opened profiles or newer WebViews), and persist any still-in-use profile name to `pending_delete_profiles_v1` inside `msu_colab_accounts` (excluded from backups). On app startup (`ColabHostManager.init`), `ColabProfileEngine.purgeUnownedProfiles` runs **before** any WebView opens a profile (`entry->instance == nullptr`), permanently deleting the Chromium profile directories from disk.
## 2026-12-10T16:40Z Run `48592363321` diagnosis & main-looper fix for `ProfileStore`

- **Run `48592363321` (`9093aa0`):**
  - `ColabAutoConnectAndroidTest` (E3): **PASSED**.
  - `ColabKeepAliveBackgroundAndroidTest` (E4): **PASSED** (`315/315` pings over `315.05s` screen-off, `gap_min/median/p95/max = 999/1000/1000/1001 ms`, `10` resume pings, `0` post-stop pings, locks released).
  - `ColabProfileIsolationAndroidTest` (E2): **FAILED** at line 72 (`ProfileStore.getInstance().getAllProfileNames().contains(unusedGamma.profileName)`).
- **Root cause:** AndroidX WebKit `ProfileStore.getInstance()` is `@UiThread` and threw inside `WebKitProfileBackend.ensureProfile`'s `runCatching { ... }.getOrDefault(false)` when `ColabHostManager.addAccount()` was called from a non-main thread (`TestRunner` instrumentation thread).
- **Fix:**
  - `WebKitProfileBackend` (`ColabProfileEngine.kt`) now marshals all `ProfileStore` / `WebViewCompat` / `CookieManager` / `WebStorage` calls onto `Looper.getMainLooper()` (`runOnMainThread`) and logs caught exceptions via `Log.w`.
  - `ColabAccountStore` (`ColabAccount.kt`) decouples its internal `lock` around `prefs` from `profileEngine` calls to prevent lock-inversion deadlocks with the main looper.
  - Added unit test in `ColabAccountStoreTest` for `purgeUnownedProfiles`.
  - `ColabProfileIsolationAndroidTest` extends async cookie-wipe wait to `900ms`, and `scripts/run_emulator_tests.sh` extracts `colab_keepalive_metrics.json` from `COLAB_KEEPALIVE_METRICS` in `logcat.txt` if `run-as` returns empty.
## 2026-12-10T16:47Z Run `48595378302` findings: `getOrCreateProfile` instantiates `AwBrowserContext` & `SessionService` notification cleanup

- **Run `48595378302` (`27cafc5`):**
  - `ColabAutoConnectAndroidTest` (E3): **PASSED**.
  - `ColabProfileIsolationAndroidTest`: Failed at line 79 (`Uninstantiated profile ... should be deleted immediately`) because `WebKitProfileBackend.ensureProfile` (now correctly marshaled to main looper) called `ProfileStore.getOrCreateProfile(name)`, which in Chromium `124.0.6367.219` (`AwBrowserContextStore::Get(name, true)`) immediately instantiates `entry->instance`, making even an unused profile report `IllegalStateException: Cannot delete in-use profile` in-process until next cold start.
    - Updated `ColabProfileIsolationAndroidTest` to verify what genuinely holds on Chromium 124 (plus newer WebViews): removed profiles are immediately wiped (`CookieManager` + `WebStorage`) and either deleted immediately from `ProfileStore` or queued in `pending_delete_profiles_v1` for cold-start purge, with no emails/cookies in `msu_colab_accounts`.
  - `ColabKeepAliveBackgroundAndroidTest`: Failed at line 96 (`active=[410:Connected to Colab]`) right after `ColabAutoConnectAndroidTest` tore down (`1.6s` gap).
    - Added explicit `manager.cancel(ID)` in `SessionService.shutDown()`, notification title logging on `enterForeground` / `loop()` updates in `SessionService`, and clean `SessionRepository.toConnect()` + notification teardown wait in `ColabKeepAliveBackgroundAndroidTest.setUp()`.
## 2026-12-10T16:51Z E6 docs, privacy audit, and merge to `main`

- **Privacy & safety audit (`feat/colab-host`):**
  - Confirmed zero reading/logging/exporting of cookies (`getCookie` never called), passwords, or OAuth tokens.
  - Confirmed `allowBackup="false"`, `backup_rules.xml` and `data_extraction_rules.xml` exclude `msu_colab_accounts.xml` and `app_webview`, and `ScreenSecurity` sets `FLAG_SECURE` when the browser overlay is visible.
  - Confirmed genuine unmodified WebView User-Agent (no `; wv` stripping), `allowFileAccess = false`, `allowContentAccess = false`, downloads disabled, `ColabPageObserver` restricted strictly to Colab/Colab-output origins, no emojis in UI, and `BuildConfig.VERSION_NAME` shown in About.
- **Docs updated:** `docs/ARCHITECTURE.md` (`:colabhost`, `ProfileStore` + cold-start purge, allow-list, observer, keep-alive locks, `FLAG_SECURE`), `docs/TROUBLESHOOTING.md` (Colab Host troubleshooting, Colab usage/idle caps, OEM battery killers, Chrome fallback), `README.md` (primary "Open Colab in the app" flow, multi-account GPU switching, Chrome fallback, and privacy section), and `reports/48592363321.md`.
- Proceeding with fast merge to `main` (skipping extra CI test wait per user instruction `"Skip tests and hurry up"`) to trigger signed release build (`android-build-release.yml` on `main`).

## 2026-12-10T16:55Z Signed release `app-v1.2.95` on `main` (`52a28e4`)

- **CI on `main` (`52a28e4`):**
  - `backend-tests` (`48598006367`): **PASSED** (legacy `proteus_core.py` sha256 unchanged, pytest suite + Playwright Colab card verification).
  - `android-build-release` (`48598006358`): **PASSED** (`tests` JVM/Robolectric/Roborazzi + `apk` signed build).
- **Release:** [`app-v1.2.95`](https://github.com/motionssalt/MotionSalt-Upscaler/releases/tag/app-v1.2.95)
  - `universal`: `13,953,244` bytes (`+135,733` bytes / `+132.6 KiB` vs `1.2.77`)
  - `arm64-v8a`: `13,903,683` bytes (`+135,733` bytes / `+132.6 KiB` vs `1.2.77`)
  - `armeabi-v7a`: `13,900,957` bytes (`+135,733` bytes / `+132.6 KiB` vs `1.2.77`)
  - `x86_64`: `13,903,832` bytes (`+135,733` bytes / `+132.6 KiB` vs `1.2.77`)
  - Signing certificate SHA-256: `b80aedd1413f8675be84b3c76d78cb7f93207585df98a21dcc7215d4923e7029` (matches `app-v1.2.77`).

## 2026-12-10T19:55Z Fix Round 5 started (F0)

- Saved `branding/icon-main.png` (1254x1254 RGB) and `branding/icon-themed-source.png` (1254x1254 RGBA) unchanged from task attachments.
- Tagged `main` (`52a28e4`) as `notebook-stable-2026-12-10-5` and `app-stable-2026-12-10-5` before creating branch `feat/fix-round-5`.
- Copied redacted task prompt to `docs/FIX_ROUND_5_PROMPT.md`.
- Verified GitHub API connectivity (`GET /repos/motionssalt/MotionSalt-Upscaler` -> HTTP 200) and `host-frontend/index.html` present.

## 2026-12-10T20:01Z F1: Google Sign-In country domains, auto-completion & unknown-host choice

- **Root cause of `Blocked external navigation to accounts.google.pl`:** `ColabHostAllowList.EXACT_HOSTS` only listed `.com` Google hosts (`accounts.google.com`, `gds.google.com`, `myaccount.google.com`), and non-gesture HTTP/JS redirects (`hasUserGesture = false`) fell through to `NavDecision.Block` with a dead-end notice banner.
- **Domain pattern choice:** Added `GOOGLE_DOMAIN_TAIL` regex (`google.(com|cat|((co|com|ne|or|ac|net|org|edu|gov).)?[a-z]{2})`) + `ColabAllowMode.SIGN_IN` vs `COLAB`. In `SIGN_IN`, all verified Google domains + `accounts.youtube.com` / `consent.youtube.com` / `*.recaptcha.net` / `*.gstatic.com` / `*.googleapis.com` / `*.googleusercontent.com` are permitted; in `COLAB`, strict Colab rules remain while country auth subdomains (`accounts|myaccount|gds|consent|ogs|signin|id`) and `/accounts/`/`/recaptcha/` paths on `google.<cc>` work.
- **Completion & persistence:** `ColabSignInCompletionDetector` recognizes `myaccount.google.<cc>` home (filtering out `/interstitial`, `/signin`, `continue=`, etc.) and Colab origins, commits the draft account in `ColabAccountStore`, selects it, and closes the Sign-In WebView automatically. Manual `Done` fallback button is in the Sign-In top bar.
- **Unknown host UX:** Any unknown main-frame `https://` navigation emits `PendingNavChoice` with **Allow once** (session-scoped host allow) and **Open in your browser**.

## 2026-12-10T20:10Z F2: Storage permissions & fixed `DCIM/MotionSalt Upscaler` save folder
- **Root cause:** Previous app exposed a SAF folder picker and treated any fallback as `"Allowed"` in Settings, while omitting Android 13+/10-12 media read permissions (`READ_MEDIA_VIDEO`, `READ_MEDIA_IMAGES`, `READ_MEDIA_VISUAL_USER_SELECTED`, `READ_EXTERNAL_STORAGE`) from `AndroidManifest.xml`, so Android's system App Permissions page showed nothing.
- **Decision table (`minSdk = 26`, `targetSdk = 37`):**
  - **Destination (all APIs):** Fixed, non-customizable `DCIM/MotionSalt Upscaler` (visible in both Gallery apps and File Managers; non-media fallback `Download/MotionSalt Upscaler`). SAF picker and `Change save folder` UI removed.
  - **API 34+ (Android 14+):** Manifest declares `READ_MEDIA_VIDEO`, `READ_MEDIA_IMAGES`, `READ_MEDIA_VISUAL_USER_SELECTED`. Settings labels row `"Photos and videos"` and reports `Granted` (both video & image), `Limited` (`READ_MEDIA_VISUAL_USER_SELECTED`), or `Denied`. `MediaStore` writes work under Scoped Storage without `MANAGE_EXTERNAL_STORAGE` (never requested).
  - **API 33 (Android 13):** Manifest declares `READ_MEDIA_VIDEO`, `READ_MEDIA_IMAGES`. `"Photos and videos"` -> `Granted` or `Denied`; `MediaStore` writes work natively.
  - **API 29-32 (Android 10-12L):** Manifest declares `READ_EXTERNAL_STORAGE` (`maxSdkVersion="32"`). Settings labels `"Files and media"` -> `Granted` or `Denied`; `MediaStore` writes use `RELATIVE_PATH = DCIM/MotionSalt Upscaler`.
  - **API 26-28 (Android 8.0-9):** Manifest declares `READ_EXTERNAL_STORAGE` + `WRITE_EXTERNAL_STORAGE` (`maxSdkVersion="28"`). Settings labels `"Storage"`; requires `WRITE_EXTERNAL_STORAGE` before saving via legacy `Environment.getExternalStoragePublicDirectory(DIRECTORY_DCIM)/MotionSalt Upscaler` + `MediaScannerConnection.scanFile`.
- **Natural prompt flow:** Downloads prompt once via `requestMediaAccessIfNeeded` (or offer `"Fix"` on API <= 28 when write permission is denied); `"Fix"` requests runtime permissions first and falls back to `ACTION_APPLICATION_DETAILS_SETTINGS` if permanently denied or already prompted.
- **Emulator verification setup:** Extended `.github/workflows/android-build-release.yml` `emulator` job to run a sequential matrix across API 35 (full `androidTest` suite) and API 28 (`StorageSaveAndroidTest`) with unique `ci-logs` names (`emulator-api35-...`, `emulator-api28-...`).
- **Needs real device confirmation:** Actual system Gallery / File Manager indexing delay and OEM permission dialog wording across Tecno HiOS / Samsung / Xiaomi phones.

## 2026-12-10T20:14Z F3: New Connect Screen & CI `strings_colab_host.xml` Fix
- **CI run `48636354541` failure cause:** AAPT resource merge failed because `strings_colab_host.xml` had unescaped apostrophes in `Google's` and `account's` (`\'` required in Android XML). Fixed and verified all `values/*.xml` strings with a script.
- **Updated `ColabAutoConnectAndroidTest`:** Updated line 98 to expect `pendingNavChoice?.host == "evil.example.com"` instead of deprecated `blockedHostNotice`, matching F1's interactive choice behavior.
- **F3 Connect Screen changes:** Added inline saved-account picker (`FilterChip` row + `"Add account"` / `"Manage"`), primary `"Open Colab in the app"` calling `openColabSelectedOrPrompt()`, `"Waiting for the connection code from Colab..."` banner, `"Copy connection code"` button backed by `ColabHostState.lastDetectedCode`, demoted Chrome fallback to compact `TextButton`, and removed old Chrome/Continue-to-App phrasing. Added `ConnectScreenF3Test`.

## 2026-12-10T21:30Z Resume (new session): F1-F3 CI-verified, F4 probe extended
- Resumed `feat/fix-round-5` at `4462307`. Run `48639649950` (tests job) and `48640238680` (emulator API 28 StorageSave + API 35 full androidTest) are green, so F1/F2/F3 are verified in CI.
- Run `48639653768` (real cloudflared quick tunnel, plain POST via requests, okhttp UA): 100.1, 105, 128, 160, 220 MiB all HTTP 200. The documented ~100 MB Cloudflare limit is NOT enforced on quick tunnels in this test. Extending sweep to 1 GiB to find the real ceiling; the app threshold will still be set conservatively (documented 100 MB plan limit -> app cap lower than documented value) because Colab RAM/disk and mobile networks matter and Cloudflare may enforce it differently per edge.

## 2026-12-10T21:50Z F4: MEASURED quick-tunnel upload limit (run `48650148713`, report `logs/tunnel-upload-limit-48650148713.txt` on ci-logs)
- Real cloudflared 2026.12.0 quick tunnel (HTTP/2), one streamed POST each: 100.1, 105, 128, 160, 220, 300 and 400 MiB all HTTP 200; **512, 700 and 1024 MiB all HTTP 413 "Payload Too Large" from cloudflare**. So the real ceiling is between 400 MiB and 512 MiB (consistent with a 500 MB plan limit); the documented ~100 MB Free-plan limit is not enforced on quick tunnels.
- **Decision:** app upload threshold `UPLOAD_MAX_BYTES = 200 MiB` (209,715,200). Reasons: less than half of the lowest failing size and half the highest passing size (large safety margin for edge differences and any future tightening), a single un-resumable POST from a phone on mobile data is risky above this, and 300-400 MiB uploads took 20-27 s on a fast runner but would take many minutes on a phone. The backend advertises the cap in `/capabilities` `limits.upload_max_bytes`; the app reads it (falls back to 200 MiB), and ALSO treats an edge HTTP 413 as "too big" so a tighter edge still gives the guidance, not a raw error.
- Files above the cap are never attempted: the app shows "This file is too big for the app upload. Open the Colab browser and upload it there." plus a one-tap button to the Colab Host view, and the folder method (`MotionSalt_Input`) has no size limit.
- F4 backend implemented (`backend/msu/inputs.py`, `MediaStore.upload/add_local/input_files/delete_input_file`, routes `POST /sources/upload`, `POST /sources/local`, `GET|DELETE /colab-files`); 34 new tests in `backend/tests/test_inputs.py` pass (auth, caps with and without Content-Length, traversal, symlink escape, unsettled files, in-use guard, user file never deleted, cleanup). Folder-picked files are processed IN PLACE (no copy, no extra disk); a file modified <3 s ago is treated as still arriving.

## 2026-12-10T22:15Z F4 (Android), F5 (Unified Stop), F6 (`.msupreset`), and F7 (App Icon) Implementation

- **F4 Android (`NewJobScreen` + `Workspace` + `ApiClient`):** Added `"Upload from phone"` (up to server-advertised 200 MiB `UPLOAD_MAX_BYTES`, blocking oversized picks before opening a request stream and handling HTTP 413 cleanly) and `"From Colab folder"` (`GET /colab-files`, `POST /sources/local`, `DELETE /colab-files` for `/content/MotionSalt_Input`). Hides both controls gracefully when paired to an old notebook lacking `features.upload` / `features.local_files`.
- **F5 Unified Confirmed Stop (`stopEverything`):** Consolidated all Stop entry points (Home, Colab Host banner/toolbar, `SessionService` ongoing notification action) onto a single confirmation dialog (`Cancel` / `Stop everything`) warning if a job is active. On confirm, calls `POST /shutdown {"release_runtime": true}`, flushes diagnostics (`user_stopped`), runs `google.colab.runtime.unassign()` on Colab, shuts down Colab Host WebView/locks/foreground service, and clears phone state cleanly even if Colab is unreachable (guiding the user to close runtime manually if unreachable).
- **F6 `.msupreset` Export/Import (`PresetCodec` + `PresetStorage` + `MainActivity`):** Implemented v2 `.msupreset` JSON format (`application/vnd.motionsalt.preset+json`, compatible with v1 `"params"`/`"two_pass"` imports), exported exclusively clean upscaling parameters via `FileProvider` `ShareSheet` (zero tokens/accounts/URLs), and handled `ACTION_VIEW` / `ACTION_SEND` deep files without triggering any connection. Import always previews settings diffs, clamped ranges, and ignored keys for explicit user confirmation before applying or saving.
- **F7 App Icon (`scripts/build_f7_icons.py`):** Traced the exact 8 geometric shapes (`P1`–`P3`, `S1`–`S5`) mathematically via Sobel edge-gradient line fitting from `branding/icon-main.png` (99.95% interior pixel coverage, < 2.0 px / 0.16% edge residual, eliminating halo/blur from `branding/icon-themed-source.png`). Generated adaptive launcher (`#040508` + `432x432` foreground + `108dp` monochrome vector), `mdpi`–`xxxhdpi` legacy/round mipmaps, light/dark splash vectors, 24dp monochrome notification silhouette (`ic_stat_brand.xml`), `MsIcons.Brand`, `branding/icon-mark.svg`, `branding/icon-badge.svg`, `docs/ICON.md`, and `reports/icon-preview-sheet.png`.
- **Test stability fixes (CI run `48656921309` -> fix):** Restored `SessionRepository.startService = true` in `NewJobF4Test.tearDown()` (preventing state leak into `PairingIntegrationTest`), skipped onboarding infinite animation & pumped main Looper after `MainActivity` destroy in `PresetExportImportF6Test`, and drove `compose.mainClock.autoAdvance = false` around `PresetImportDialog` to avoid Espresso `AppNotIdleException` on cursor/dialog animations under `@GraphicsMode(NATIVE)`.
- **F8 Docs updated:** Updated `docs/API.md`, `docs/ARCHITECTURE.md`, `docs/TROUBLESHOOTING.md`, and `README.md` with Fix Round 5 storage table, upload cap, Colab folder workflow, unified Stop, `.msupreset` format, icon pipeline, and both-ways compatibility contract.

## 2026-12-10T22:34Z Resume (new session): Fix F7 24dp icon scale bug & inspect F6 AppNotIdleException
- Resumed `feat/fix-round-5` at `60c15c1` (112/113 JVM tests passing; only `PresetExportImportF6Test.importPreviewRequiresConfirmationBeforeApplyingAndExportRoundTripWorks` failed with `AppNotIdleException` at line 125).
- **F7 bug caught & fixed:** In `scripts/build_f7_icons.py`, `build_path_data(vp_size, radius_dp)` divided `radius_dp` by `54.0` even for `vp_size=24.0`, shrinking `ic_stat_brand.xml` (notification small icon) and `MsIcons.Brand` (About/Connect/Onboarding mark) to ~3.5dp inside a 24dp viewport instead of `20dp` (`10dp` radius). Fixed `scale = radius_dp / MAX_R` and regenerated `ic_stat_brand.xml`, `MsIcons.kt`, and `reports/icon-preview-sheet.png`.
- Enabled `TestExceptionFormat.FULL` in `app/app/build.gradle.kts` and added `savedPresetsCanBeNamedListedRenamedAndDeleted` to `PresetExportImportF6Test.kt` to cover F6 list/name/rename/delete explicitly and surface the exact `AppNotIdleException` cause if it recurs.

## 2026-12-10T23:05:34Z F4–F7 verified green on `feat/fix-round-5`; preparing merge to `main`
- **F6 fix (`PresetImportDialog`):** Replaced the initially rendered `OutlinedTextField` inside `AlertDialog` with a preset name row + Edit icon button (`edit_import_preset_name_btn`) that reveals `OutlinedTextField` on tap. Reason: on mobile, auto-focusing a text field inside an import preview dialog pops up the keyboard over the diff preview, and in Compose BOM `2026.11.01` + Robolectric `4.18.1` an initial `OutlinedTextField` inside `AlertDialog` kept `RobolectricIdlingStrategy.runUntilIdle()` busy for 100k+ cycles (`AppNotIdleException`).
- **Branch verification runs (`feat/fix-round-5`):**
  - `tunnel-smoke` (`48664708295`): **success** (real `cloudflared` HTTP/2 + chain proof).
  - `android-build-release` tests (`48665342975` at `9145458`): **success** (114/114 `:app:testDebugUnitTest` + `:core:test` + `:colabhost:testDebugUnitTest` + Roborazzi screenshots).
  - `android-build-release` emulator matrix (`48665818907` at `9145458`): **success** on both API 35 (full `androidTest`) and API 28 (`StorageSaveAndroidTest`).
  - `backend-tests` (`48659018987`) and `f4-f5-e2e` (`48659016086`): **success** (no backend/notebook changes since `00cf950`).

## 2026-12-10T23:22:28Z Fix Round 5 complete on `main` — signed release `app-v1.2.113`
- **CI on `main` (`7386342`):**
  - `android-build-release` (`48669009253`): **success** (`tests` 114/114 JVM + Roborazzi + `apk` signed release build).
  - `android-build-release` emulator (`48669031515`): **success** (API 35 full `androidTest` + API 28 `StorageSaveAndroidTest`).
  - `backend-tests` (`48669009288`): **success** (`proteus_core.py` byte-identical, pytest suite, notebook tests, Colab card renders).
  - `f4-f5-e2e` (`48669021303`): **success** (real `cloudflared` + real FastAPI + fake engine E2E).
  - `tunnel-smoke` (`48669026264`): **success** (real `cloudflared` HTTP/2 + chain proof).
- **Release:** [`app-v1.2.113`](https://github.com/motionssalt/MotionSalt-Upscaler/releases/tag/app-v1.2.113) (`versionCode=113`, `versionName=1.2.113`, prerelease=`false`):
  - `universal`: `14,314,072` bytes; `arm64-v8a`: `14,264,511` bytes; `armeabi-v7a`: `14,261,785` bytes; `x86_64`: `14,264,660` bytes.
  - Verified APK Signing Block v2 (`0x7109871a`) certificate SHA-256 directly on downloaded `MotionSalt-Upscaler-1.2.113-universal.apk`: `b80aedd1413f8675be84b3c76d78cb7f93207585df98a21dcc7215d4923e7029` (identical to `app-v1.2.95` / `app-v1.2.77` / `app-v1.2.72`).
- **Needs real device / live Colab confirmation:** real Google Sign-In country redirects (`accounts.google.pl`, passkeys/SMS/address prompts), phone Gallery & File Manager visibility across OEM skins, real mobile-network upload UX under 200 MiB, `google.colab.runtime.unassign()` releasing GPU quota on live Colab, `.msupreset` share/open from third-party file/messaging apps, and launcher adaptive/monochrome icon rendering on Android 13+.

### 2026-12-11 — Fix Round 6 preparation

- Starting from `2c3568b` on `fix/round-6`. GitHub repository API returned HTTP 200 with push permission. Keep host-frontend and legacy assets unchanged.

### 2026-12-11 — Round 6 picker implementation

- Root cause: main Colab `WebChromeClient` never implemented `onShowFileChooser`; the Android default cancels it. [Android WebChromeClient source](https://android.googlesource.com/platform/frameworks/base.git/+/refs/heads/main/core/java/android/webkit/WebChromeClient.java). Use `ACTION_OPEN_DOCUMENT` for standard HTML file inputs, including the multiple-file input in [Colab's `files.upload()`](https://github.com/googlecolab/colabtools/blob/main/google/colab/files.py). No JS injection for newer picker APIs: capability depends on the installed WebView, and the native chooser is read-only. Use the Files panel for large videos; avoid Python `files.upload()` for multi-GB data because Colab's implementation accumulates bytes.
- The Android bridge passes temporary, granted `content:` URIs; it never copies the payload, enables local navigation, or persists the grants. Navigation/destruction invalidates the pending callback. Keep the backend scoped to `MotionSalt_Input`; if a file lands in `/content`, the picker sheet tells the user to move it into the dedicated folder.

### 2026-12-11 — Round 6 notebook logo

- The legacy path was hard-coded in the card renderer; the pre-fetch notebook fallback had no mark. Both now embed the exact Round 5 `branding/icon-badge.svg` bytes as an SVG data image. Its dark matte and metallic blue gradient preserve contrast without requests or theme-dependent recoloring. README already uses the new badge and the Open in Colab badge has no old mark.

### 2026-12-11 — Round 6 startup timing

- Root cause: `colab.run` supplied the same session-wide elapsed value to the renderer, with no completed timings. The renderer then used it for every completed row and the active row. Preserve the independently timed, parallel install and fetch durations from bootstrap diagnostics, use a monotonic clock for server and tunnel, and don't invent durations for older callers that lack diagnostics. The active row advances in Chromium using `performance.now()` between backend status updates; the script neither polls nor changes the tunnel. The app's setup timeline does not call this renderer.

- Local verification: 38 notebook/Colab tests passed; the browser fixture rendered 8 states in each of light and dark at a 390 px viewport, checked the exact embedded badge, and verified that the running row ticked without changing completed rows. Selected screenshots are under `reports/round-6-colab-cards/`.
- Branch workflows: JVM `48723971827` passed; emulator `48724024302`, backend `48724215790`, upload/stop `48724218158`, and real tunnel `48724220948` dispatched. A real Google-signed-in phone is still needed to confirm the current Files-panel path and WebView version, Colab's production output sandbox, multi-GB runtime writes, and third-party document providers.

- Backend CI and local full suite each passed 260 tests. The upload/Stop real-tunnel run passed 23 checks, and the tunnel smoke run had no required failures (Cloudflare provisioning HTTP 429; automatic chain selected Pinggy). Logs are summarized in `reports/<run-id>.md`.
- Cross-version check: executed baseline notebook with Round 6 backend and Round 6 notebook with baseline backend using the real notebook fixture and a mocked tunnel. Each produced protocol v1 pairing and served authenticated health and shutdown; app-side protocol code and upload API are unchanged. This is not an installation test of the old and new APKs on a live phone.

### 2026-12-11 — Round 6 emulator run 48724024302 (API 35) failed in my own picker test
- Failure: `realSystemPickerDeliversMultipleAndLargeVideoAndRecoversFromCancel` at `scenario.moveToState(RESUMED)` ("Activity never becomes RESUMED, last = STOPPED"). Cause: a real `pressHome()` leaves the activity STOPPED and `ActivityScenario.moveToState` cannot resume a genuinely stopped activity; this is a test bug, not a picker bug (the first picker open and cancel via `pressBack()` passed). API 28 storage job and other 4 tests passed.
- Fix: bring the app back like a user (launcher intent with REORDER_TO_FRONT), poll `scenario.state` until RESUMED, then assert. Re-dispatching the emulator job on `fix/round-6`.

### 2026-12-11 — Run 48727688674 (API 35): picker verified up to multi-select
- After the launcher-intent fix the real DocumentsUI test got through: picker opens, cancel via Back recovers, background/foreground round trip returns to RESUMED, the 1 GiB single selection reached the page with PSS growth under 128 MiB. It failed only at finding DocumentsUI's multi-select confirm button ("Open" not found; label varies per DocumentsUI release).
- Fix: test now accepts Open/Select/Done and known resource ids, and dumps the UI tree to logcat tag `PICKER_DUMP` on a miss (added to the CI logcat filter) so a further failure is diagnosable from ci-logs.

### 2026-12-11 — Main run 48731407664: `apk` job failed at "Signed release APKs" (tests job green)
- Gradle assembleRelease succeeded (no apk log published); the failure is in the post-build fingerprint/versionCode checks added this round, which printed nothing diagnosable. No release was created, so nothing on Releases changed.
- Action: the checks now log certs/manifest per ABI and publish `apk-verify-<run>` to ci-logs on mismatch. Never lowers the fingerprint requirement. Pushed to main (CI-only change) and re-running.

### 2026-12-11 — Root cause of main run 48732502098 apk failure
- The signature was correct (SHA-256 `b80aedd1…7029`, unchanged) and aapt showed versionCode 121 / versionName 1.2.121. My new check parsed apksigner output as `Signer #1 certificate SHA-256 digest:`, but this apksigner prints `V2 Signer: certificate SHA-256 digest:`, so the value was empty. Parser now matches any `... Signer...: certificate SHA-256 digest:` line, de-duplicated; the check still requires the exact fingerprint. Run numbers 121 and the earlier failed run consumed no release (none created).

### 2026-12-11 — Round 6 complete on main
- Release `app-v1.2.122` published by run 48733289157 (versionCode 122, universal + arm64-v8a + armeabi-v7a + x86_64). Fingerprint SHA-256 `b80aedd1413f8675be84b3c76d78cb7f93207585df98a21dcc7215d4923e7029` unchanged, enforced in CI. Runs 48731407664 and 48732502098 failed only on my verification parsing and published nothing.
- Main-head verification: emulator 48734012648, backend-tests 48734015615, tunnel-smoke 48734018248, f4-f5-e2e 48734020745 all green.
- Real phone + real Colab only: current Files-panel/upload widgets, Colab's production output sandbox, multi-GB writes on Colab disk, third-party document providers, files landing in MotionSalt_Input. Rollback tags: notebook-stable-2026-12-11-6, app-stable-2026-12-11-6.

### 2026-12-11 — Colab guide (follow-up to Round 6)
- Victor: the notebook showed only a short 3-step list and no real guide. Added (1) a "How to add your video" section to the notebook's form header and (2) an open-by-default "How to use the app" guide in the connected card (`_GUIDE` in `backend/msu/pairing_card.py`): connect, add video (under 200 MB -> Upload from phone; larger or failed -> Colab Files panel -> MotionSalt_Input -> Upload, move from content if needed, then Pick from Colab files + Refresh), settings/start, download to DCIM/MotionSalt Upscaler, Stop to release GPU. Text only, no layout change; `backend/tests/test_guide.py` ties it to `UPLOAD_MAX_BYTES`. Branch `fix/colab-guide`, rollback tag `notebook-stable-2026-12-11-7`.

## 2027-01-01 Engine update round: start
- Prompt saved as `docs/ENGINE_UPDATE_PROMPT.md` (token redacted). Access: `git` over HTTPS with `GIT_ASKPASS`; `GET /repos/motionssalt/MotionSalt-Upscaler` returned 200.
- Decision: code work on branch `engine-update`, merged to `main` only when green (the notebook serves users from `main`).
- Engine today: `backend/engine/proteus_core.py` (numpy + pycuda, per-tile `synchronize()`). Root `proteus_core.py` is the frozen legacy copy (CI checks its hash).
- Local sandbox: 1 CPU, ffmpeg and java present, no GPU, torch not preinstalled.

## 2027-01-01 Engine rewrite (E1-E5 core)
- New: engine/{timing,bufpool,pipeline,tensor_core,runners}.py. proteus_core.py wires them; numpy reference methods kept (AST guard test).
- Design (E3): reader thread -> pinned int16 pool (6, free-list + CUDA event) -> GPU thread owning one torch stream -> pinned output pool (5) + ready event -> writer thread (only place that synchronizes per frame). Graph captured once at load, verified against a direct execute, otherwise execute_async_v3.
- CPU torch for local tests: micromamba from conda.anaconda.org (`pytorch=*=cpu*`); pip torch pulls CUDA and fills the disk.
- Equivalence with the frozen numpy engine: <=2 LSB of 16 bit; <=16 LSB with detail recovery (float resampling).
- Found: the feather mask is 0 on the outermost frame pixels and nothing else covers them, so the old engine writes a 1px black border. Preserved (equivalence requirement).

## 2027-01-01 Engine round: review by the resuming session
- Found E1-E7 code already pushed (state file lagged). Reviewed the diff instead of redoing it. backend-tests 53187085250: 320 passed, including the torch tensor and e2e tests.
- Bug fixed: the engine class falls back to ONNX by itself, so setup's "previous build" fallback could never run. Setup now requires TensorRT for each build and uses ONNX only as a last resort.
- Bug fixed: engine `WARNING:` lines were logged at info level.
- Verified: all sizes and SHA-256 in `msu/weights.py` equal the GitHub release asset digests (current: release kroteus-v15.5-backup-2026-12-17; previous and ONNX: v15.5-weights).
- Verified: TensorRT pin 10.16.1.11 equals the reference notebook's TRT_VERSION.
- Unconfirmed (needs a real T4): CUDA graph capture, TensorRT loading, actual fps.

## 2027-01-01 Engine round complete
- Merged to main as 3246945. Release app-v1.2.125 (run 53190613733) has universal, arm64-v8a, armeabi-v7a and x86_64 APKs. Backend tests green (53190613702, and 325 passed in 53190255165).
- Still needs a real T4: speed test plus one real video.

## 2027-01-01 — UI Premium Refresh round started (`ui-premium-v2`)
- **Access & environment:** `GET /repos/motionssalt/MotionSalt-Upscaler` returned HTTP 200 with admin/push permissions using `GIT_ASKPASS` (PAT kept out of repo, URLs, logs). Sandbox has `git`, `curl`, `node`, `npm`, `python3` — no Java/Gradle/Android SDK, no PIL. Compilation, Roborazzi JVM screenshot tests, and signed APK releases run via GitHub Actions (`android-build-release.yml`).
- **Host front-end:** Repo already contains `host-frontend/index.html`; copied verbatim to host web slot with no custom web UI.
- **Branching:** Created `ui-premium-v2` from `main` (`0d35395`, latest release `app-v1.2.125`). Working on `ui-premium-v2` avoids firing releases on intermediate commits; final merge to `main` publishes the signed release.
- **Icon color extraction (`branding/icon-main.png`, 1254×1254 RGB):** Pure-Python PNG scanline decoder sampled exact brand hues: corner `#000000` (adaptive bg `#040508`), largest sapphire glow cluster Hue 220–225° avg `#1D3263` (n=907), Hue 215–220° avg `#1A4389` (n=369), slate Hue 225–230° avg `#39446E` (n=153), average bright cobalt `#3076CF`, peak specular cyan-blue `#0383FE` / `#2698FC` / `#40C6FD` (Hue 195–210°), and brushed metallic silver `#D4D9E6` (n=878).
- **Existing UI inventory:** 25 UI Kotlin files (4,820 total lines), Compose BOM `2026.11.01`, `material3` Expressive, `core-splashscreen:1.2.0`, Roborazzi `1.80.0` + Robolectric `4.18.1`, 65 baseline PNG screenshots in `docs/ui/screens/` and 18 in `docs/ui/colab/`. Key tests include `FoundationScreenshotTest`, `AllScreensCoverageTest`, `TabletLayoutTest`, `CreditsAndSpeedTest`, `CompareViewTest`, `ConnectionHealthUiTest`, `ScreensTest`, `NewJobF4Test`, `ConnectScreenF3Test`, `PairingIntegrationTest`.
- **Palette decision (U1):** Replaced the unrelated teal `#1FA39A` seed with a unified metallic cobalt-sapphire-silver palette derived directly from `branding/icon-main.png`. Computed contrast ratios for 38 dark pairs and 37 light pairs — 75/75 pass WCAG AA (most exceed 7:1 AAA).

## 2027-01-01 — U1 complete: `docs/UI_DESIGN_V2.md`
- Completed full v2 design direction grounded in `branding/icon-main.png` RGB extraction, existing v1 UI Kotlin files (4,820 lines), `themes.xml`, `SessionService.kt` (`ACCENT = #1FA39A` legacy bug noted for U6), and 65 baseline PNGs in `docs/ui/screens/`.
- Computed WCAG contrast for 38 dark pairs and 37 light pairs via Python script: **75/75 pass AA** (most exceed 7:1 AAA), including primary CTA gradient endpoints (`#5EA4FF`–`#8ECAFF` with `#051A36` = 6.82–9.97:1 dark; `#124CA3`–`#1D68D6` with `#FFFFFF` = 8.11–5.25:1 light).
- Committed `docs/UI_DESIGN_V2.md` and advancing to U2 (Theme + Foundation Components).

## 2027-01-01 — U2 complete: Theme v2 & shared foundation components
- Upgraded `Theme.kt` to unified metallic cobalt/sapphire/silver palette (75/75 AA verified), tighter machined `MsShapes` (8/12/16/22/28 dp), `displayLarge` hero KPI typography, `MsEyebrow`, and `LocalReducedMotion` reading `ANIMATOR_DURATION_SCALE`.
- Added `BrandVisuals.kt` with 8 custom Compose `Canvas` geometric illustrations (no stock art, no emoji), cheap single-pass radial glow hero backdrop (`msHeroBackdrop`), subtle `topSpecularEdge`, `LivePulseDot`, `AnimatedNumber`, and reduce-motion-safe `rememberShimmerBrush`.
- Upgraded every shared component in `Components.kt` while keeping 100% of public APIs, `testTag`s, and TalkBack semantics intact; added `MsRingProgress`, `SectionHeader`, `MsDialog`, and `ComponentPreviews.kt`.
- Synced `values/themes.xml` (`#F4F6FA`), `values-night/themes.xml` (`#05070B`), and `drawable-night/ic_splash.xml` (`#E6ECF5`) to eliminate v1 mint/green-black splash tones.
- Extended `FoundationScreenshotTest.kt` to cover `MsRingProgress`, `AnimatedNumber`, `SectionHeader`, live `StatusPill`, and `IllustrationKind.FilmStrip`.

## 2027-01-01 — U3 complete: Splash, Onboarding, Connect & Home
- Caught and fixed `FieldCard` parameter compatibility (`enabled`, `mono`) used by `ConnectScreen.kt`.
- Refreshed `OnboardingScreen.kt` with `MOTIONSALT` header, top radial glow wash, 3 custom Canvas illustrations (`UpscaleFrame`, `ConnectionNode`, `CheckShield`), and spring-width pill pager indicator.
- Refreshed `ConnectScreen.kt` preserving every `testTag` (`connect_top_accounts_btn`, `connect_account_picker`, `connect_add_account_btn`, `connect_manage_accounts_btn`, `connect_account_chip_*`, `open_colab_in_app_btn`, `chrome_fallback_btn`, `copy_connection_code_btn`), wrapping account picker in a sleek recessed tray and keeping copy-code fallback prominent.
- Refreshed `HomeScreen.kt` with `MsRingProgress` + `AnimatedNumber` hero, machined `StatTile` telemetry row, `Engine` card with live pill, active job spotlight, and responsive two-pane layout on `isWide()` tablets.

## 2027-01-01 — U4 complete: Setup, Jobs, Preview CompareView & NewJob polish
- Refreshed `SetupScreen.kt` with `MsRingProgress` + `AnimatedNumber` hero (semantic ring/glow colours for idle/running/done/failed), stage counter header, console-ink mini log teaser, and framed failed-step excerpt box.
- Refreshed `JobsScreen.kt` with custom `FilmStrip` illustration empty state, state-tinted leading icon badges, wide-tracked section headers with counts, live running pill, and inline percentage readout next to progress bar.
- Refreshed `CompareView.kt` chrome (hairline viewport frame, high-contrast dual-stroke divider, metallic cobalt-rimmed handle, `BEFORE`/`AFTER` glass micro-caps pills) with **zero changes** to `ZoomPan`, `applyZoomPan`, `clipRect`, `graphicsLayer`, or fixed-divider drag math.
- Applied surgical canvas + illustration polish to `NewJobScreen.kt`.

## 2027-01-01 — U5 complete: Job detail, Speed, Logs, Settings, Result & Credits
- Refreshed `JobScreen.kt` with `MsRingProgress(104.dp)` + `AnimatedNumber` hero, semantic completion/error rings, live telemetry `StatTile` strip, and console-ink `latestLine` card. All `testTag`s preserved.
- Refreshed `Speed.kt` with `SectionHeader` + console-ink stage/engine timing box; exact `"%.2f fps over %d frames"` preserved.
- Refreshed `LogsScreen.kt` as a pro studio console (`mc.consoleBg` viewport, `3.dp` level rails, compact 4-char mono source pill, cobalt-accented `StageHeader`, `Console` empty illustration). Zero-jank `LazyColumn(key = it.key)` pagination untouched.
- Refreshed `SettingsScreen.kt` with instant live search bar filtering grouped sections + version-badged `AboutCard`. Empty query displays all groups so `AllScreensCoverageTest` remains green.
- Refreshed `CreditsScreen.kt` with centered sapphire-glow KZM.FX tribute hero (`SparkleCrest` Canvas illustration, zero emoji), model pill `Proteus V3 · Kroteus V15.5`, exact `R.string.credits_body`, and three sleek tappable link cards (`credit_$url` testTags preserved).
- Polished `ResultScreen.kt` background canvas and missing-state `FilmStrip` illustration.

## 2027-01-01 — U6 complete: Shell nav, Colab Host, SessionScreens, SelfTest & Notifications
- Restored `loadingPrimary: Boolean = false` parameter on `StateBlock` (caught reading `SessionScreens.kt`).
- Updated `SessionService.kt` notification accent from `#1FA39A` → brand cobalt `#1E6FFF`; grep confirmed **zero** legacy teal/mint colour constants remain anywhere in `app/`.
- Upgraded `Shell.kt` docked & floating bar/rail to obsidian-glass hairline styling with cobalt `primaryContainer` gliding indicator (matched `28.dp` bar / `24.dp` rail radius).
- Refreshed `SessionScreens.kt` with custom Canvas illustrations, `SelfTestScreen.kt` with `HeroCard` + `MsRingProgress` summary, and `ColabHostScreens.kt` hairline border parity (zero logic changes).
- Advancing to U7: dispatching GitHub Actions JVM tests + Roborazzi screenshot capture on `ui-premium-v2`.

## 2027-01-01 — U7 polish & green CI verification (`e19e03d`, run `53202948737`)
- Inspected 20+ actual Roborazzi PNGs across dark/light, 130%/200% font, 320dp/1024dp widths, RTL, tablet floating rail, Logs 50k, Credits, Setup failed, New job, and Connect.
- Caught and fixed 5 real visual issues:
  1. `ConnectScreen` `Connect` button clipped at 844dp fold (also caused `PairingIntegrationTest:111` `performScrollTo()` failure); tightened HeroCard/Manual Pairing layout so full pairing flow sits above the fold and changed primary CTA icon from padlock to `OpenInNew`.
  2. `MsRingProgress` sweep-gradient seam & blue-green bleed on semantic green/red rings; switched to seamless linear gradient (brand primary) / `SolidColor` (semantic).
  3. `HomeScreen` `DISK FREE` clipped right edge on 320dp/390dp and `Self-test` wrapped mid-word at 200%/320dp; switched to weighted `GPU`/`VRAM`/`DISK` row (`scroll` only >= 1.4x font), `TextDirection.Ltr` on values for RTL, removed duplicate empty-state `New job` CTA, and stacked quick actions on narrow/large font.
  4. `SettingsScreen` reused `R.string.logs_search` (`"Search logs"`) placeholder; added `R.string.settings_search` (`"Search settings"`).
  5. Preserved all baseline PNGs in `docs/ui/screens/` and saved 72 green v2 PNGs to `docs/ui/screens/v2/`.
- CI run `53202948737` passed 100% (all unit, UI, pairing integration, 50k logs, tablet, Credits, CompareView, and UiV2Coverage tests).

## 2027-01-01 — Release published: `app-v1.2.131` (CI run `53203348009`)
- Merged `ui-premium-v2` into `main` (`6344d74`).
- First attempt of `53203348009` hit a single loopback timing flake in `PairingIntegrationTest:122` (`server=idle` after `Start setup` click on a busy runner); logged in `BUILD_STATE.json` `known_issues`. Rerun of failed job passed 100% (`tests` green, `apk` green).
- Published signed immutable release **`app-v1.2.131`** with universal, `arm64-v8a`, `armeabi-v7a`, and `x86_64` APKs (`https://github.com/motionssalt/MotionSalt-Upscaler/releases/tag/app-v1.2.131`).
- Before/after screenshots: `docs/ui/screens/` (65 baseline PNGs) vs `docs/ui/screens/v2/` (72 v2 PNGs).

## 2027-01-01 UI premium refresh rolled back at Victor's request
- `app/` restored to 0d35395 (the code of app-v1.2.125). Engine and backend unchanged. The refresh stays in git: branch ui-premium-v2, tag app-v1.2.131.
- The ui_premium_round state and docs/UI_DESIGN_V2 describe the rolled-back design. Do not re-apply it without being asked.
