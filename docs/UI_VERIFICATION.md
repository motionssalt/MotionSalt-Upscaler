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

## Premium UI Refresh (v2) — Verification (`ui-premium-v2`)

CI run: [53202948737](https://github.com/motionssalt/MotionSalt-Upscaler/actions/runs/53202948737) (`e19e03d`, **completed / success**). Before baselines remain intact in `docs/ui/screens/` (65 PNGs); after renders live in `docs/ui/screens/v2/` (72 PNGs).

### Additional v2 checks verified visually & via Roborazzi
- [x] **Icon-derived cobalt-sapphire-silver palette & contrast** — 75/75 dark & light pairs computed >= WCAG AA (`docs/UI_DESIGN_V2.md`). Zero legacy teal `#1FA39A` left in `app/`.
- [x] **MsRingProgress seam-free arcs** — Verified visually: pure emerald ring on `home-ready-dark.png` / `home-ready-light.png`, pure crimson ring on `setup-failed-screen.png`, seamless cobalt linear gradient on active/working rings (`v2-home-narrow-320dp.png`, `v2-home-wide-1024dp.png`).
- [x] **Above-the-fold Connect layout** — Verified visually (`connect-idle-dark.png`, `connect-idle-light.png`) and end-to-end (`PairingIntegrationTest > pairsByCodeAndDeepLinkRunsSetupAndRecoversFromLoss` green). HeroCard, account picker, Open Colab CTA (clean open-in-new icon), and full Manual Pairing card incl. `Connect` button fit inside `390×844dp`.
- [x] **Font scale 130% & 200%** — `v2-home-130pct.png`, `home-ready-200pct.png`, `connect-200pct.png`, `job-running-200pct.png`, `settings-200pct.png`, `shell-floating-200pct.png`, `foundation-dark-font-2.0.png`, `foundation-controls-dark-font-2.0.png`. Quick-action buttons stack cleanly with zero mid-word wrapping; telemetry tiles scroll horizontally only at >= 1.4x font scale.
- [x] **Narrow (320dp) & large tablet (1024dp) widths** — `v2-home-narrow-320dp.png` (all 3 telemetry tiles fit without clipping) and `v2-home-wide-1024dp.png` (balanced two-pane hero + telemetry/engine/job/actions).
- [x] **RTL mirroring** — `v2-home-rtl.png` mirrors layout cleanly; `StatTile` enforces `TextDirection.Ltr` so `4.0 / 15 GB` / `64 GB` / `38%` read correctly.
- [x] **Reduced motion** — `v2-connect-reduced-motion.png` honors `LocalReducedMotion`.
- [x] **Settings search & Credits** — Fixed Settings search placeholder (`"Search settings"`, verified in `home-tablet-floating-landscape.png`); `v2-credits-dark.png` & `v2-credits-light.png` verified visually with KZM.FX attribution and all 3 official link cards.
- [ ] **Physical device checks (`awaiting_device`)** — Still pending physical Android 14+/HiOS phone: live Colab T4 startup & preview playback, Media3 playback & SAF download, SystemUI swipe-repost notification survival, TalkBack walkthrough, QR camera hardware scan, and animation frame pacing at 60/120Hz.
