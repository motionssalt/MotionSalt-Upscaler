# UI rebuild verification — `wip/ui`

This is an evidence log separating automated JVM / headless-Chromium verification from physical Android hardware + live Colab T4 checks (`awaiting_device` in [DEVICE_ACCEPTANCE.md](DEVICE_ACCEPTANCE.md)).

## Automated CI evidence

| Area | Automated evidence verified | Open physical-hardware checks (`awaiting_device`) |
| --- | --- | --- |
| Foundation & navigation | Run [47255102715](https://github.com/motionssalt/MotionSalt-Upscaler/actions/runs/47255102715) (71/71 passed, 65 PNGs): light/dark/200% font gallery, clean `MainActivity` launch & deep-link `onNewIntent` test (`MainActivityIntentTest`), `NavigationRail` & `FloatingNavRail` at `w840dp-h480dp-mdpi` (`TabletLayoutTest`), `NavStyle.Floating` pill bar & Settings toggle (`AllScreensCoverageTest`) | TalkBack physical walkthrough and OEM gesture/display-cutout verification |
| Pairing, setup, disconnect | Loopback `PairingIntegrationTest` verified onboarding -> code pairing -> home -> setup start -> quiet/failed -> retry -> done -> disconnect -> deep-link reconnect (to Home, not stale Setup) -> session ended -> back to Connect | QR camera hardware scan, Android Brave -> app deep-link dispatch, cold-start timing |
| Source & preview | Backend regression for bounded 8-bit PNG previews; `ScreensTest` verified Ready (`BeforeAfter` visible), loading spinner, decode error retry, and source Cancel (`clearSource`) | Real Colab T4 frame preview playback, pinch-zoom & double-tap reset on phone |
| Jobs & notification | `NotificationModel` unit tests, `SessionServiceTest` Android 14+ live `ACTION_REPOST` vs post-disconnect silence, unsupported pause control hidden via `/capabilities` | Physical SystemUI swipe repost on Android 14+/HiOS, Doze/background survival, process-death restart recovery |
| Logs viewer | 50,000-line SQLite pagination, search, heartbeat collapsing, and export/copy unit & UI tests (`logs-50k.png`, `logs-errors.png`, `logs-empty.png`) | Large-log scroll smoothness on phone hardware |
| Result, temp link, settings, About | State mapping & UI renders for idle/uploading/ready/failed temp link, Settings (`settings-dark/light/200pct`, `settings-floating-toggle`), and `AboutCard` (`legend2008`/Proteus V3 credit, version, license) | Real Media3 playback of x264/x265/ProRes/FFV1 outputs, MediaStore/SAF download & resume transfers |
| Notebook Colab card | Backend/Chromium CI run [47253643380](https://github.com/motionssalt/MotionSalt-Upscaler/actions/runs/47253643380) (63+ pytest tests + 390px Chromium renders, zero horizontal overflow, light/dark parity, 10 PNGs in `docs/ui/colab`) | Live Colab T4 cell startup time measurement |
| Release | Signed APK builds verified via `apksigner` (universal + arm64-v8a, armeabi-v7a, x86_64); legacy `proteus_core.py` sha256 and `MotionSalt_Upscaler.ipynb` unchanged | On-device install/upgrade verification from GitHub Release |

## Quality bar checklist (`docs/UI_DESIGN.md` §10)

- [x] **1. Spacing on the 4/8dp grid** — Compact `16dp` margins, `12dp` card gaps, `20dp` card inner padding (`24dp` HeroCard).
- [x] **2. Touch targets >= 48dp** — Enforced across `MsButton` (`48dp`/`56dp`), `MsIconButton` (`48dp`), `MsSegmented` (`48dp`), `NavBar`/`FloatingNavBar`/`FloatingNavRail` slots (`>= 48dp`), and Colab card controls (`>= 48px` verified in Chromium).
- [x] **3. Contrast >= 4.5:1 text, 3:1 UI** — M3 tokens (`MsLight`/`MsDark`/`MsColors`) and automated Colab card CSS contrast checks in Chromium.
- [x] **4. Font scale 200% (`fontScale = 2f`)** — Roborazzi captures verified without crashes or clipping on Foundation, Connect, Home, Job, Settings, and Floating Nav Bar (`*-200pct.png`).
- [x] **5. TalkBack & semantics** — `heading()` on card titles/onboarding, `a11y_status` on pills, `LiveRegionMode.Polite` on errors/liveness/setup heartbeat, `"Page %1$d of %2$d"` on onboarding pager, `Role.Tab` + `selected` on floating tabs, `a11y_back`/`a11y_copy`/`a11y_expand`/`a11y_collapse`.
- [x] **6. Landscape & tablet layouts** — `w840dp-h480dp-mdpi` tests verify `NavigationRail` and `FloatingNavRail` (`home-tablet-landscape.png`, `home-tablet-floating-landscape.png`), centered `640dp` max width (`CenteredColumn`).
- [x] **7. Dark & light themes** — Every major screen and Colab card state captured in both themes (`*-dark.png`, `*-light.png`).
- [x] **8. Reduced motion** — Colab card honors `prefers-reduced-motion`; wavy progress pauses flat when paused/failed.
- [x] **9. Edge-to-edge with insets** — `WindowInsets.safeDrawing` on all Scaffolds + `navigationBars` insets on `FloatingNavBar`; `Bottom` padding on lists.
- [x] **10. Every state exists** — First-run, loading/skeleton, empty, populated, error, unstable/offline, session-ended, in-progress, done all implemented and captured in `docs/ui/screens/` (65 PNGs) and `docs/ui/colab/` (10 PNGs).
- [ ] **Hardware acceptance (`awaiting_device`)** — Physical Android 14+/HiOS + Brave + live Colab T4 verification tracked in [docs/DEVICE_ACCEPTANCE.md](DEVICE_ACCEPTANCE.md).
