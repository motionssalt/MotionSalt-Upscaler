<p align="left"><img src="branding/icon-badge.svg" width="56" height="56" alt="MotionSalt Upscaler icon"></p>

# MotionSalt Upscaler

## Credits

The upscaling model, Proteus V3 (Kroteus V15.5), was created by KZM.FX. All credit for the model goes to her and her team. MotionSalt Upscaler is an independent app built by MOTIONSALT around it. [Telegram](https://t.me/kzm_fx_upscaler) · [TikTok](https://www.tiktok.com/@kzm.fx) · [Links](https://guns.lol/kzm.fx) · [docs/CREDITS.md](docs/CREDITS.md)

## How to use the Android app

[![Open the app notebook in Colab](https://colab.research.google.com/assets/colab-badge.svg)](https://colab.research.google.com/github/motionssalt/MotionSalt-Upscaler/blob/main/notebooks/MotionSalt_Upscaler_App.ipynb)

This is the Android-controlled replacement for the Gradio interface. The app connects to your own Colab runtime; it does not upscale on the phone. See [GitHub Releases](https://github.com/motionssalt/MotionSalt-Upscaler/releases) for a signed `app-v1.2.*` APK when available. App builds labeled **prerelease** have not completed physical-device and GPU verification. The `v15.5-weights` release is not an app.

1. Install the universal APK on Android 8 or later. Android may ask you to allow installs from the browser you used. Open **MotionSalt Upscaler** and tap **Open Colab in the app** (add or pick a saved Google account—each gets an isolated on-device browser profile so switching accounts on GPU limits takes one tap), or use **Open Colab in Chrome** under manual options as a fallback.
2. Sign in to Google (country domains and verification prompts are handled in-app, auto-returning once Sign-In finishes), then choose **Runtime → Change runtime type → T4 GPU → Save**. Tap the single cell's Run button. The cell starts the API and tunnel, then shows a pairing card. The connection target is about 30 seconds; fresh-runtime timing is not yet verified.
3. In the in-app Colab Host, the app detects the connection card, switches to **Waiting for the connection code from Colab...** / **Connecting**, and pairs automatically while keeping Colab alive under the foreground service (**Copy connection code** is shown as a one-tap fallback on Connect). Use the unified **Stop** button (confirmed) on Home, Colab Host, or the notification to cancel jobs, release the Colab GPU runtime (`runtime.unassign()`), and close everything cleanly. Treat the code like a password. For unattended browserless runs, Google supports background execution on Colab Pro+.
4. In **Setup**, tap **Start setup**. This is the slow part: it prepares packages and downloads the models. Use **Logs** to see progress and **Retry this step** if a step fails. For the first T4 run, tap **Run Colab self-test** after setup succeeds.
5. In **New job**, choose one of three inputs: (a) **Upload from phone** (up to **200 MiB** direct over the tunnel), (b) **From Colab folder** (pick any larger file uploaded in browser to `/content/MotionSalt_Input`, with no size limit), or (c) **From link** (public URL, Drive file set to **Anyone with the link**, or hosted video). Choose a frame and tap **Preview**, drag the comparison slider (pinch to zoom, double-tap to reset), tune settings or **Share / Import `.msupreset` presets**, and tap **Start job**.
6. In **Jobs**, open the completed result and tap **Download**. Outputs save directly into **`DCIM/MotionSalt Upscaler`** (visible in both Gallery apps and File Managers; Android 10+ uses Scoped Storage, Android 8–9 prompts for Storage permission). The app checks free space, resumes partial transfers with `Range`, and verifies file size + SHA-256. If you need a browser-accessible URL, tap **Create temp link** and confirm. That deliberately sends the result to a third-party file host; anyone with the URL can access it until expiry.

| Problem | What to do |
|---|---|
| No GPU | Switch the Colab runtime to T4 and rerun the cell. Free Colab may not allocate a GPU. CPU processing is much slower and the included CPU-compatible weights are 2× only. |
| Continue to App does not open | Paste the complete `MSU1.` code, or scan the QR code on another screen. |
| Drive link is private or returns HTML | Set the specific file to Anyone with the link, not a Drive folder; then load the link again. |
| Hosted download fails | Use a direct public file link or public Drive copy. Hosted sites can impose rate, region, or bot restrictions. |
| Connection badge turns Slow or No signal | Tap the top-right badge (`Live` / `Slow` / `No signal`) to inspect latency, last update age, and tunnel provider, or tap **Reconnect**. |
| Connection ended | Start a new Colab session and pair again. The ended screen explains the likely cause from Colab's last words, the 10-minute rendezvous check, and the last 15 minutes of 1-s phone vitals (`Copy diagnostics`). Jobs and unsaved files from a terminated runtime may be lost. |
| Notification stops | Allow notifications (including the `Session events` high-priority channel for setup/job/disconnect alerts) and see the manufacturer-specific battery guidance in **Settings**. On Android 14+, a swipe can dismiss the ongoing notification; the app attempts to repost it while the session is active. Use **Stop** (confirmed) to release Colab and stop monitoring. Closing the app does not cancel the remote job. |
| Result will not play or save | Some phone codecs cannot play FFV1 or ProRes—tap **Download** to save the file. Files save to `DCIM/MotionSalt Upscaler`. If Android 8/9 blocks saving, tap **Fix** on the download card or check permission status in **Settings**. |
| Temporary upload failed | Use **Download** while the runtime is alive; the app never uploads a result automatically. |

Colab free-tier GPU allocation, idle timeouts, runtime length (up to ~12 h), and network throughput are not guaranteed. Use an interactive session for your own jobs, not as a persistent service or public file host. The notebook’s executing status loop and loopback health check do not bypass Colab limits; Colab Pro+ background execution is the supported option for browserless runs. Review the [Colab FAQ and usage restrictions](https://research.google.com/colaboratory/faq.html), including restrictions on how the free tier is used. Do not rely on Colab storage as your only copy.

See [Architecture](docs/ARCHITECTURE.md), [API contract](docs/API.md), and [build history](https://github.com/motionssalt/MotionSalt-Upscaler/actions).

7. In **Settings → Appearance**, pick **Dark / Light / System**, toggle **Dynamic colour** (Android 12+), and switch **Navigation bar** between **Docked** and the spring-animated **Floating** pill bar (vertical floating rail on tablets/landscape). Under **Save folder on this phone**, view the fixed **`DCIM/MotionSalt Upscaler`** destination, permission status, and quick link to Android App Settings.

## If the Colab connection fails

The cell takes no input: press play and wait about 30 seconds. It tries several account-free tunnel methods by itself and shows which one connected. If it cannot connect it shows a card with the real reason, steps to fix it and a **Copy diagnostics** button (no token or code inside). Details for every message are in [docs/TROUBLESHOOTING.md](docs/TROUBLESHOOTING.md).

| Situation | What the card shows | What to do |
|---|---|---|
| Tunnel did not open | "Could not connect" with the reason (for example Cloudflare rate limit, network blocked, no address in time) | Wait 1 to 10 minutes and run the cell again; if it repeats, **Runtime > Disconnect and delete runtime**, reconnect, run again; then tap **Copy diagnostics**. |
| Address announced but the app cannot connect | "Connected" card | Use the **complete** `MSU1.` code and check that the cell is still running. If the tunnel process stopped, run the cell again and pair with the new code. |
| No GPU | A note "No GPU found", the cell continues on CPU | **Runtime > Change runtime type > T4 GPU > Save**, run again. |
| Session ended | "Session stopped" or the app says the connection ended | Run the cell again and pair with the new code. |
| App deep link blocked | **Continue to App** does nothing | Use **Copy code** and **Paste** in the app, or scan the QR code. |

## If the connection drops

The app now finds a restarted tunnel by itself and re-attaches to the running job. To do this the notebook sends the session's current address and small diagnostics to a MotionSalt rendezvous service (a Cloudflare Worker). It stores a hash of your session token, never the token, and deletes the entry after 24 hours. If Colab itself recycles the runtime the job is lost, and the app says why as far as it can tell. Details: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

## App previews

Representative JVM captures (all 65 renders in [`docs/ui/screens/`](docs/ui/screens)): [Connect](docs/ui/screens/connect-idle-dark.png), [Home](docs/ui/screens/home-ready-dark.png), [Floating pill bar](docs/ui/screens/shell-floating-dark.png), [Tablet floating rail](docs/ui/screens/home-tablet-floating-landscape.png), [Preview comparison](docs/ui/screens/newjob-preview-ready.png), [Job progress](docs/ui/screens/job-running.png), [Log viewer](docs/ui/screens/logs-50k.png), and [Settings & About](docs/ui/screens/settings-dark.png). See also the [Colab card captures](docs/ui/colab), [UI verification log](docs/UI_VERIFICATION.md), and [Physical device acceptance checklist](docs/DEVICE_ACCEPTANCE.md).

## Colab Host privacy & accounts

- **Passwords and sessions stay on your phone:** Sign-in happens in Google's own page inside Android System WebView. MotionSalt never sees, stores, logs, exports, or transmits your Google password, cookies, or OAuth tokens.
- **Isolated profiles & wipe:** Each saved account only stores a user-chosen nickname and random ID locally (`msu_colab_accounts.xml`) and uses its own isolated WebView `ProfileStore` storage. **Remove** / **Remove all accounts** wipes cookies, site storage, cache, and queued Chromium profile directories. Profiles are excluded from Android backups (`allowBackup=false`, `data_extraction_rules.xml`), and the browser overlay sets `FLAG_SECURE` so screenshots/recents previews cannot capture signed-in pages.
- **Media storage & presets:** MotionSalt never requests all-files access (`MANAGE_EXTERNAL_STORAGE`), saves finished upscales only to `DCIM/MotionSalt Upscaler` using standard scoped storage / media permissions, and `.msupreset` exports contain only upscaling parameters and preset names (never URLs, tokens, filenames, accounts, or device data).
- **Fallback:** Everything works with Chrome if you prefer not to sign in inside the app.

## Legacy (Gradio)

[![Open In Colab](https://colab.research.google.com/assets/colab-badge.svg)](https://colab.research.google.com/github/motionssalt/MotionSalt-Upscaler/blob/main/MotionSalt_Upscaler.ipynb)

The original single-cell Gradio notebook and engine are unchanged. See [`legacy/README.md`](legacy/README.md) and tag `legacy-v15.5`.

---

[![Open In Colab](https://colab.research.google.com/assets/colab-badge.svg)](https://colab.research.google.com/github/motionssalt/MotionSalt-Upscaler/blob/main/MotionSalt_Upscaler.ipynb)

Anime / video upscaling in Google Colab with a one-click Gradio UI — **2× super-resolution** with quality presets, per-pass detail/noise/halo/sharpen controls, and multiple pro encoders (x264, x265 8/10-bit, ProRes 4444 12-bit, FFV1 16-bit lossless).

## Credit & origin

**This project is a rebuild/fork of "Proteus V3" (V15.5), an open-source Google Colab upscaler released publicly by its original creator.** All credit for the underlying model, inference pipeline, tiling strategy, temporal processing, and encoder recipes goes to the original Proteus V3 author (identifiable from the released files as Hugging Face user [`legend2008`](https://huggingface.co/legend2008), whose public model bucket hosts the original TensorRT engines).

MotionSalt's contribution is limited to:

- a new **Gradio `Blocks` web interface** (the original shipped as bare Colab form fields),
- **permanent re-hosting** of the model weights as GitHub Release assets (the original relied on Dropbox / HF bucket links surviving),
- **self-hosted startup pip cache**: the original's speed trick (a pip wheel cache hosted as a Hugging Face dataset) is preserved but now points at MotionSalt's **own** dataset [`motionssalt/proteus-v3-pip-cache`](https://huggingface.co/datasets/motionssalt/proteus-v3-pip-cache) with MotionSalt's **own read-only** token — zero dependency on the original creator's HF account,
- this documentation and packaging.

> ⚖️ **License note:** the original released files contain **no explicit license**. They were published publicly as "OpenSource Codes" with public, tokenless weight links, so this fork proceeds in good faith under the **MIT License**, which covers MotionSalt's added code. Rights to the original Proteus V3 model and method remain with the original creator; if you are the creator and want anything changed or removed, open an issue and it will be addressed promptly.

## Usage

1. [![Open In Colab](https://colab.research.google.com/assets/colab-badge.svg)](https://colab.research.google.com/github/motionssalt/MotionSalt-Upscaler/blob/main/MotionSalt_Upscaler.ipynb) — opens the notebook directly in Google Colab (https://colab.research.google.com/github/motionssalt/MotionSalt-Upscaler/blob/main/MotionSalt_Upscaler.ipynb). Select a GPU runtime: *Runtime → Change runtime type → GPU*.
2. Run the single code cell. It installs dependencies, downloads the model weights from this repo's [Releases](../../releases), and launches the UI.
3. The cell prints both an inline UI and a public `*.gradio.live` link — the public link opens the same interface full-screen in a new tab while it keeps using the Colab GPU in the background.
4. Upload a video **or** paste a direct video URL, adjust parameters, press **Run**.
5. When finished you get: an in-UI video preview, a direct download button, and a temporary share link (auto-uploaded to a free temp host; expiry shown in the UI).
6. Inputs and outputs are always written under `/content/` (`/content/input_uploads`, `/content/outputs`) so they remain recoverable from Colab's file browser even if the Gradio tab is closed.

## Parameters

| Parameter | Options / Range | Default | Notes |
|---|---|---|---|
| Scale | `1x`, `2x` | `2x` | 1x enhances without changing size |
| Quality Preset | `Custom`, `V1 Anime 1 Pass`, `V2 Anime 2 Pass`, `V3 Anime High Quality 2 Pass` | `Custom` | Presets override the sliders |
| Speed (precision) | `ON` (FP16), `OFF` (FP32) | `ON` | FP16 faster; FP32 max precision |
| Anti-Alias & Deblur | −100 … 100 | 50 | Clears blur and jagged edges |
| Reduce Noise | 0 … 100 | 17 | Removes grain/artifacts |
| Recover Details | 0 … 100 | 100 | Restores fine detail |
| Dehalo | 0 … 100 | 10 | Removes white edge outlines |
| Sharpen | 0 … 100 | 20 | Edge sharpness |
| Revert Compression | 0 … 100 | 100 | Fixes compression artifacts |
| Recover Original Details | 0 … 100 | 0 | Blends original high-freq detail back |
| Input Video Resolution | `1080p`, `1440p`, `2160p`, `No Resize` | `1080p` | Pre-resize before AI |
| Input Image Resolution | `1080p`, `1440p`, `2160p`, `No Resize` | `1440p` | Pre-resize for images |
| Output Video Resize | `Original AI Output`, `1080p HD`, `1440p 2K`, `2160p 4K` | `1440p 2K` | Post-resize after AI |
| Image Format | `PNG 8bit`, `PNG 16bit`, `TIFF 10/12/16bit` | `PNG 8bit` | For image inputs |
| Encoder | `x264 8bit`, `x265 8bit`, `x265 10bit`, `ProRes 4444 12bit`, `FFV1 16bit Lossless` | `x265 8bit` | FFV1/ProRes are high-bit-depth/lossless |
| Save Frames | `ON`, `OFF` | `OFF` | Save every frame as 16-bit PNG |
| Quality | 0 … 51 | 16 | Lower = higher quality (13 = lossless) |

## Model weights

Mirrored as GitHub Release assets (tag `v15.5-weights`) so the project no longer depends on the original Dropbox/HF links:

- `prob-v3-fgnet-fp16-576x672-1x.trt` / `-2x.trt` — TensorRT FP16 engines (fast path)
- `prob-v3-fgnet-fp32-576x672-1x.trt` / `-2x.trt` — TensorRT FP32 engines (precision path)
- `prob-v3-fgnet-fp32-576x672-2x.onnx` — ONNX FP32 (CPU/portable fallback)

> **GPU compatibility:** `.trt` engines only run on a GPU matching the one they were compiled for, and Colab assigns different GPUs per session (T4, L4, A100…). At model-load time the notebook initializes a CUDA context on the inference thread and **smoke-tests the TensorRT engine on the actual GPU**; if anything fails, it automatically falls back to the portable `.onnx` model via ONNX Runtime (CUDA/CPU execution providers). No manual choice needed.

## License

MIT — see [LICENSE](LICENSE). Applies to MotionSalt's additions; the original Proteus V3 code/model remain the original creator's work (no explicit license was provided with the open-source release).
