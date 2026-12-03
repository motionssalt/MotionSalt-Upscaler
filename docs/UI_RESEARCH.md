# UI research (U1), 2026-12-03

Legend: **[V]** verified today by fetching the source (URL given). **[M]** from memory, unverified; treat as a hypothesis and re-check at the first CI build. Nothing here is copied from other apps; only principles are adopted.

## 1. Material 3 Expressive in Compose: what exists today

Sources: developer.android.com/jetpack/androidx/releases/compose-material3 (md.txt) [V]; m3.material.io/blog/compose-material-3-is-stable [V]; developer.android.com/blog/posts/jetpack-compose-november-2026-release [V]; developer.android.com/develop/ui/compose/components/progress [V]; setproduct.com M3E guide [V, secondary].

Findings
- `androidx.compose.material3:material3:1.5.0` went **stable on 2026-11-18** with Compose 1.13. Almost all expressive APIs graduated: `MaterialExpressiveTheme` / expressive colour schemes, shape scale additions, the spring-based `MotionScheme`, `ButtonGroup`, `ToggleButton` family, `SplitButton`, `FloatingToolbar`, FAB menu, expressive `ListItem`/`SegmentedListItem`, expressive menus, flexible top/bottom app bars, wavy progress indicators, `TextField` rounded/tonal styling, shape-morphing chips.
- Still **experimental** in 1.5.0 (needs `@OptIn(ExperimentalMaterial3ExpressiveApi::class)`): `LoadingIndicator`, `ContainedLoadingIndicator`, `MaterialShapes` with `toShape()`, `AppBarWithSearch`, the standalone static `BottomSheet`. Opt-in is a compile-time annotation only, so using them on a stable artifact is safe; the risk is a source change in a later release, which we accept and isolate behind our own wrapper composables (`MsLoading`, `MsShapes`).
- Latest alpha is 1.6.0-alpha02 (2026-12-02): adds nothing we need, so we do not use alphas.
- Wavy indicator names: docs page uses `LinearWavyProgressIndicator` / `CircularWavyProgressIndicator`; the 1.5.0 notes print `WavyLinearProgressIndicator`. **Unconfirmed**; the first CI compile decides, and our wrapper `MsProgress` hides the choice.
- BOM `2026.11.01` (Compose 1.13) needs Kotlin 2.2+, AGP 9 and **compileSdk 37.1** [V]. The runner offers `platforms;android-37.1` and `build-tools;37.0.0` [V, CI probe].
- Slider API changed in 1.5.0: stateful `Slider(state = SliderState(...))` with `onValueChange` now a required lambda; the stateless overloads are deprecated [V].
- Wavy progress: the wave animates even when determinate unless `waveSpeed = 0.dp`; the wave increases track height [V].

Decision: **build on stable material3 1.5.0 + Compose BOM 2026.11.01**, use the expressive theme, motion scheme, wavy progress, button groups, toggle buttons, expressive list items, floating toolbar where useful; use `LoadingIndicator`/`MaterialShapes` behind opt-in wrappers.

## 2. Design kits and guidance (colour, type, shape, layout, adaptive, accessibility)

Sources: m3.material.io (colour roles, type scale, shape, adaptive layout) [M]; Material Theme Builder [M]; Android Developers "Material Design 3 in Compose" [M]; github.com/hamen/material-3-skill notes on Google I/O 2026 (8dp spacing system, expressive layout) [V, secondary].

Findings (own words)
- Colour is a set of roles generated from a seed; `dynamicColor` on Android 12+ derives it from the wallpaper. A brand app should offer dynamic colour as a toggle but default to its own brand scheme so screenshots, the Colab card and the icon agree [M].
- Type scale: display / headline / title / body / label x large-medium-small, plus emphasized variants in the expressive set. A single brand family can be applied across the scale at once via the new `Typography(defaultFontFamily=...)` constructor [V].
- Shape: expressive adds larger radii (`largeIncreased`, `extraLargeIncreased`, `extraExtraLarge`) and shape morphing on press/selection [V].
- Layout: 4dp base grid, 8dp rhythm, 16dp compact margins, 24dp on medium; window size classes compact/medium/expanded; navigation bar on compact, rail on medium+ [M].
- Accessibility: 48dp targets, 4.5:1 text contrast, font scaling to 200%, meaningful content descriptions, no colour-only status [M].

Decision: custom brand scheme (seed chosen in UI_DESIGN) with a dynamic-colour toggle default OFF; `NavigationSuiteScaffold` is not needed, we hand-build bar/rail switch with `WindowSizeClass` to avoid an alpha dependency (navigation-suite 1.6.0-alpha02 is the only published pairing).

## 3. Reference implementations
Now in Android, Material 3 Compose samples, Pixel/Files/Photos apps [M]. Principles taken: single source of truth UI state holders, stateless composables with previews, large tonal surfaces with generous radii, one primary action per screen, motion that confirms rather than decorates. Not copied: any assets, branding, code.

## 4. Task/progress apps: status hero, stepper, live activity
Pattern [M]: one large status surface at the top (state word, determinate progress, key numbers), a vertical stepper below with per-step state icons (pending/running/done/failed), the latest log line as a small peek that opens the full log, and a visible "alive" signal. Our "alive" signal is a heartbeat dot + "updated Ns ago" derived from backend events, because the old debug line (`last output 22s ago`) proved users need liveness but not raw text.
Adopt: hero card + stepper + log peek + liveness chip. Reject: raw status strings, tiny segmented bars.

## 5. Loading states
Findings: determinate wavy progress for known fractions; `LoadingIndicator` (morphing shape) for short indeterminate waits [V, docs]; skeleton/shimmer placeholders for content that will have a known layout (history list, capability settings); never leave a tapped control without immediate pressed + disabled + spinner feedback [M].
Catalogue is in UI_DESIGN section "Loading system".

## 6. Log viewer
Pattern [M]: monospace 12sp, one line per row, level shown by a 3dp colour bar plus a letter (not colour alone), timestamps relative to start, stage headers pinned, repeated heartbeat lines collapsed into one counter row, `LazyColumn` with stable keys and `contentType`, filter chips, search with match count, "jump to latest" FAB that appears only when scrolled away from the tail, copy/share/export via the system share sheet, a SQLite-backed store so history loads in pages.
Performance: 50,000 rows are fine in `LazyColumn` if rows are single `Text` with pre-formatted `AnnotatedString` cached outside composition, no per-row state, and filters applied in the data layer. Verified by JVM test on the filter/search pipeline; on-device scrolling is unverified (cannot run a phone here).

## 7. Before/after comparison
Pattern [M]: a single image area with a draggable divider and two clipped layers (`drawWithContent` + `clipRect`), pinch-zoom and pan applied to both layers via one transform (`detectTransformGestures`), handle with 48dp touch target, labels "Original" / "Upscaled", double-tap to reset zoom. Accessibility: a `Slider`-semantics fallback (progress range) so TalkBack can move the divider.

## 8. Result video player
Media3 `PlayerView` inside `AndroidView` (existing dependency), controller auto-hide, Download and Create temp link as a button group below. [M]

## 9. Onboarding and permissions
Pattern [M]: 3 short pages (what it is, how pairing works, keep-alive permissions), each permission explained before the system prompt, status chips (Granted/Needed), "Skip for now" always available, state persisted so onboarding shows once.

## 10. Foreground-service notification design
Sources: developer.android.com/develop/background-work/services/fgs/timeout [V]; notification progress style docs [M].
- Android 15+ limits dataSync/mediaProcessing FGS to 6h per 24h in the background, then `onTimeout` must stop the service [V]. Decision: session service uses `specialUse` (sideloaded app, no Play review) with the required subtype property; the Downloads service keeps `dataSync` and implements `onTimeout`.
- Two channels: `session_idle` (IMPORTANCE_LOW, silent) and `session_progress` (IMPORTANCE_LOW, only-alert-once) plus `session_alert` (DEFAULT) for done/lost. Ongoing, `setOngoing(true)`, category PROGRESS, `setOnlyAlertOnce(true)`, determinate bar, `setSubText` for GPU, actions Open / Cancel job / Disconnect. Android 13+: POST_NOTIFICATIONS runtime permission; Android 14+: users can swipe away ongoing FGS notifications, so we re-post on `onTaskRemoved`/`deleteIntent` [M].
- Android 16 "progress-centric" `Notification.ProgressStyle` is optional; we stay on `NotificationCompat` for minSdk 26 [M].

## 11. Splash, icon, predictive back, edge-to-edge, haptics
- `androidx.core:core-splashscreen:1.2.0` is stable [V, Maven metadata]. Use brand background, animated icon optional, `setKeepOnScreenCondition` until session state restored.
- Adaptive icon with a `<monochrome>` layer for themed icons (API 33+) [M].
- Predictive back: `android:enableOnBackInvokedCallback="true"`, Compose `BackHandler`/`PredictiveBackHandler`; Material sheets/dialogs already animate [M].
- Edge-to-edge is mandatory for targetSdk 35+; use `enableEdgeToEdge()` and `WindowInsets.safeDrawing`/`navigationBars` per screen [M].
- Haptics: `HapticFeedbackType.ContextClick` for toggles/steps, `Confirm`/`Reject` for success/failure (API 30+ constants via Compose) [M].

## 12. Motion
Use `MaterialTheme.motionScheme` (spring-based, expressive) for all state transitions: `defaultSpatialSpec()` for movement/size, `defaultEffectsSpec()` for colour/alpha [V that motion scheme is stable]. Container-transform between history item and result is implemented with `AnimatedContent`/shared transitions only where it costs little (Jobs -> Result); otherwise fade-through.

## 13. Dark/light polish, large font, TalkBack
Tonal surface containers instead of shadows; test 200% font in screenshot tests (`fontScale = 2f`); every icon-only control has a content description; progress exposes `progressBarRangeInfo`; live regions for status text [M].

## 14. Colab card
Findings [M]: Colab renders cell output in a sandboxed iframe; inline `<style>` and `<script>` work, external assets are blocked; `prefers-color-scheme` follows the browser/OS, while Colab's own theme may differ, so we also set `color-scheme: light dark` and style from CSS variables with a `data-theme` override read from `document.documentElement` background luminance; clipboard needs `navigator.clipboard.writeText` with a `document.execCommand('copy')` fallback via a hidden textarea; deep links use an `<a href="motionsalt-upscaler://connect?code=...">` plus an `intent://` fallback with `S.browser_fallback_url`; animation by CSS only, honouring `prefers-reduced-motion`.
Decision: hero "Continue to App" 56px-tall filled button; code chip with copy button and "Copied" feedback; QR inside a collapsed `<details>` "Pair another device" at 168px, because scanning a QR from the same phone is impossible.

## Adopt / Reject

| Item | Decision | Reason |
|---|---|---|
| material3 1.5.0 stable + BOM 2026.11.01 | Adopt | Expressive APIs stable |
| material3 1.6.0 alpha | Reject | No needed feature, API churn |
| LoadingIndicator / MaterialShapes (experimental) | Adopt behind wrappers | Isolates churn |
| Dynamic colour | Adopt as toggle, default off | Brand consistency |
| NavigationSuiteScaffold | Reject | Needs alpha artifact; hand-built bar/rail is small |
| Navigation 3 / navigation-compose | Reject | Six top-level destinations; a sealed-class back stack in a ViewModel is enough, fewer dependencies |
| Coil / image loading lib | Reject | Preview is one bitmap decoded with `BitmapFactory`; no dependency |
| Material icons extended artifact | Reject | Large; ship ~30 Material Symbols as `ImageVector` source in code |
| Shimmer library | Reject | 25 lines of custom `Brush` animation |
| specialUse FGS for session | Adopt | No 6h timeout; sideloaded |
| dataSync FGS for downloads + onTimeout | Adopt | Correct type, handled timeout |
| core-splashscreen 1.2.0 | Adopt | Stable, official |
| Emoji anywhere | Reject | Spec |
| Raw status/debug lines in UI | Reject | Replaced by designed activity indicator |
| Web fonts in Colab card | Reject | Blocked in iframe; system font stack |

## Unverified claims to re-check at first build
1. Wavy indicator composable names in 1.5.0.
2. `MaterialExpressiveTheme` signature (`colorScheme`, `motionScheme`, `shapes`, `typography`).
3. Whether `platforms;android-37.1` install satisfies AGP 9.1.1 (AGP may require an exact `compileSdk = 37` + `compileSdkMinor`); fallback in FINDINGS if not.
