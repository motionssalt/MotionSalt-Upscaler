# MotionSalt Upscaler: UI design specification (U2)

Status: authoritative. Implementation (U3 onward) must follow this file; deviations are recorded in FINDINGS. Research basis: `docs/UI_RESEARCH.md`. API contract: `docs/API.md`.

## 1. Principles and personality
Premium, calm, confident, fast; a tool for video people. One primary action per screen. Large tonal surfaces, generous radii, spring motion that confirms an action. Status is always visible, never raw. No emoji anywhere; icons are Material Symbols (Rounded, weight 400, fill 0 resting / 1 selected), shipped as in-code `ImageVector`s (no icon artifact). Every async action shows feedback within 100 ms.
Voice: short, plain, second person, no jargon in headings ("Your GPU is ready", not "Engine: ready").

## 2. Design tokens

### 2.1 Colour
Seed `#1FA39A` (a salt-water teal: distinct from the old mint, reads well on video-editing dark UIs, passes AA with the generated roles). Scheme generated with the Material colour utilities (TonalSpot, contrast 0). Default **dark**; "System" follows the OS. Dynamic colour toggle: **off by default**; on Android 12+ the toggle switches to `dynamicDark/LightColorScheme`; below 12 it is hidden.

| role | light | dark |
|---|---|---|
| primary | #1D6A64 | #9CD1CA |
| onPrimary | #E1FFFB | #0E4844 |
| primaryContainer | #A8F0E8 | #265B56 |
| onPrimaryContainer | #035C56 | #B8EEE7 |
| secondary | #4A6461 | #B0CCC8 |
| onSecondary | #E2FFFA | #2C4542 |
| secondaryContainer | #CCE8E4 | #27403D |
| onSecondaryContainer | #3D5654 | #A9C5C1 |
| tertiary | #36657A | #DAF1FF |
| onTertiary | #F3FAFF | #2E5E73 |
| tertiaryContainer | #B7E6FF | #B7E6FF |
| onTertiaryContainer | #25556A | #25556A |
| error | #A83836 | #FA746F |
| onError | #FFF7F6 | #490006 |
| errorContainer | #FA746F | #871F21 |
| onErrorContainer | #6E0A12 | #FF9993 |
| background / surface | #F6FAF8 | #0A0F0E |
| onBackground / onSurface | #2A3433 | #DCE8E5 |
| surfaceVariant | #D9E5E2 | #1D2826 |
| onSurfaceVariant | #566160 | #A2ADAB |
| outline | #727D7B | #6D7876 |
| outlineVariant | #A9B4B2 | #3F4A48 |
| surfaceContainerLowest | #FFFFFF | #000000 |
| surfaceContainerLow | #EEF5F3 | #0E1514 |
| surfaceContainer | #E7F0ED | #131B1A |
| surfaceContainerHigh | #E1EAE8 | #192120 |
| surfaceContainerHighest | #D9E5E2 | #1D2826 |
| surfaceBright | #F6FAF8 | #242E2D |
| inverseSurface | #0A0F0E | #F6FAF8 |
| inverseOnSurface | #999E9C | #515655 |
| inversePrimary | #B3FBF3 | #346763 |

Semantic extras (own roles, `MsColors`): `success` #1B7F4B / #7FD6A2, `onSuccess` #FFFFFF / #00391C, `successContainer` #BDEFD3 / #0F5132; `warning` #8A5A00 / #F2C46B, `warningContainer` #FFDDA3 / #4A3000. Log level bar colours: debug = outline, info = primary, success = success, warn = warning, error = error.
Rule: status is never colour-only; each status pill has an icon and a word.

### 2.2 Typography
Family: system default sans (Roboto Flex on most devices) via `Typography(defaultFontFamily = FontFamily.SansSerif)`; no downloads. Mono: `FontFamily.Monospace`, 12sp, line height 16sp, for logs and the connection code.
Scale (sp size / line height / weight): displaySmall 36/44/600 (hero numbers: percent); headlineMedium 28/36/600; headlineSmall 24/32/600; titleLarge 22/28/600; titleMedium 16/24/600; titleSmall 14/20/600; bodyLarge 16/24/400; bodyMedium 14/20/400; bodySmall 12/16/400; labelLarge 14/20/600; labelMedium 12/16/600; labelSmall 11/16/600. Emphasized variants use weight 700. Tabular figures (`fontFeatureSettings = "tnum"`) on all changing numbers.

### 2.3 Shape
Radii (dp): extraSmall 8, small 12, medium 16, large 24, extraLarge 32, full 50%. Cards 24 (large). Hero cards 32. Buttons: pill (full) with shape morph to 12dp on press (expressive). Chips 12. Inputs 16 (rounded tonal text field). Sheets top 32. Preview image 16. Log row 0.

### 2.4 Spacing and layout
4dp grid; scale 4, 8, 12, 16, 24, 32, 48. Compact window: horizontal margin 16, vertical gap between cards 12, card inner padding 20. Medium (>= 600dp): margin 24, rail replaces bar, content max width 640 centred; Expanded (>= 840dp): two panes where specified. Minimum touch target 48x48. All screens use `WindowInsets.safeDrawing` (status bar, cutout, nav bar); lists add bottom content padding = nav bar + 88 when a bottom bar or FAB exists.

### 2.5 Elevation
No drop shadows except menus/sheets. Depth is tonal: page = surface, cards = surfaceContainer (hero = primaryContainer or surfaceContainerHigh), nested tiles = surfaceContainerHigh, bottom bar = surfaceContainer.

### 2.6 Motion
Use `MaterialTheme.motionScheme` (expressive): spatial specs for size/position/shape morph, effects specs for alpha/colour. Screen change inside the shell: fade-through (effects, 210ms in / 90 out) with 8dp vertical shared axis; bottom sheet and dialog use library motion; list item insert/remove `animateItem()`. Progress: wavy indicator with `waveSpeed` 8dp/s while running, 0 when paused/failed. Press: buttons morph radius; cards scale 0.98. `Reduce motion` (animator duration scale 0) disables waves, shape morphs and shimmer.

### 2.7 Haptics
`ContextClick` on toggle/segment/step change and scrubber detents; `Confirm` on success (connected, setup done, job done, link ready, download saved); `Reject` on failure and on invalid input; `LongPress` on copy. Never on scroll or heartbeat.

### 2.8 Iconography
24dp icons, 20dp inside chips, 18dp in log rows. Names used: bolt (GPU), memory, hard_drive, link, content_paste, qr_code_scanner, rocket_launch, check_circle, error, warning, sync, pause, play_arrow, stop, download, share, content_copy, folder, history, terminal, home, add_circle (New job), tune, settings, info, logout, refresh, search, filter_list, arrow_downward, dark_mode, light_mode, battery_alert, notifications, open_in_new, movie, image, compare, timer, speed.

## 3. Navigation
Structure: `Onboarding` (first run only) -> `Connect` (no session) -> `Shell` (session active) with five destinations: **Home**, **New job**, **Jobs**, **Logs**, **Settings**. Compact: bottom `ShortNavigationBar`-style bar (5 items, labels always shown, 80dp). Medium and up: navigation rail with the same five. One row only; no tab chips anywhere. Setup is a full-width card on Home and a full screen `Setup` pushed from Home (back returns). `Job detail` and `Result` are pushed screens from Jobs/New job. Disconnect is in Settings and in the Home overflow; confirmation is a modal bottom sheet. Back behaviour: pushed screens pop with predictive back; on a top-level destination back goes to Home, then exits. State holder: one `AppNavigator` (sealed `Route` back stack in a ViewModel, saved with `SavedStateHandle`). The session-ended state replaces the Shell content with the `SessionEnded` screen and keeps the bar hidden.

### 3.1 Navigation bar style option (Docked vs Floating)
- **Setting**: `Settings` -> `Appearance` -> `Navigation bar` (`Docked` | `Floating`), persisted in `AppPrefs.navStyle` (default `Docked`).
- **Docked** (default): standard Material 3 `NavigationBar` on compact (`< 600dp`) and `NavigationRail` on expanded (`>= 600dp`).
- **Floating** (fluidly animated floating pill bar):
  - Compact (`< 600dp`): detached `64dp`-high capsule (`RoundedCornerShape(32.dp)`, `surfaceContainerHigh`, `shadowElevation = 8.dp`, `1dp` `outlineVariant` hairline border at 35% alpha) inset `16dp` horizontally and `10dp` above `navigationBars` insets.
  - Active indicator: a `secondaryContainer` capsule (`RoundedCornerShape(28.dp)`) glides between tab slots using expressive spring physics (`Spring.DampingRatioLowBouncy`, `Spring.StiffnessMediumLow`) while the active icon scales to `1.12x` and icon/label colors cross-fade (`onSecondaryContainer` vs `onSurfaceVariant`).
  - Expanded (`>= 600dp`): detached vertical `FloatingNavRail` (`RoundedCornerShape(28.dp)`) with a vertically gliding spring pill indicator.
  - Accessibility & 200% font scale: `Role.Tab` selectable semantics, `48dp+` touch targets, single-line ellipsised labels (`maxLines = 1`) so tabs never wrap or clip the capsule.

## 4. Loading and progress system (no async action shows nothing)

| Situation | Treatment |
|---|---|
| Any button tap that starts work | Instant pressed morph, button becomes disabled with a 20dp indeterminate circular indicator replacing the icon, label changes to the progressive verb ("Connecting", "Loading link", "Rendering preview", "Starting job") |
| App launch restoring session | System splash with brand icon until `SessionState` is known (max 1.2s), then `ConnectingScreen` if a saved session exists |
| Connecting / reconnecting | `LoadingIndicator` (morphing shape, 48dp) in the status hero + text, linear indeterminate wavy under the app bar |
| Capabilities / settings loading | Skeleton rows (shimmer) with the final layout |
| Jobs history, first load | 4 skeleton cards; subsequent refresh is silent |
| Source download | Determinate wavy linear progress with bytes, speed, ETA, plus "Cancel" |
| Source probing | `LoadingIndicator` + "Reading video details" |
| Frame thumbnail loading | Shimmer rectangle at the frame's aspect ratio |
| Preview rendering | Image area shows original frame dimmed with centred `LoadingIndicator`, elapsed seconds and "Rendering preview on your GPU" |
| Setup | Overall determinate wavy hero, per-step: pending (outline icon), running (spinner + determinate bar), done (check), failed (error + retry) |
| Job start | Button spinner, then navigate to Job screen showing skeleton tiles until first progress |
| Job running | Big determinate wavy progress; if percent unknown, indeterminate wavy |
| Logs history loading | Skeleton lines for the first page; "Loading earlier lines" row on scroll-up |
| Download | Determinate progress in the result card + notification |
| Temp link uploading | Determinate wavy bar with speed; "Uploading to <host>" |

Liveness: a `LivenessChip` (dot + "Live" / "Quiet 48s" / "Stalled" / "Offline") is derived from heartbeat and watchdog events; it never shows raw log text.

## 5. Components (all in `com.motionsalt.upscaler.ui.components`, each with `@Preview` and a screenshot test)
- `MsButton` (filled/tonal/outlined/text, sizes S/M/L, loading state, leading icon); `MsButtonGroup` (connected group for segmented choices such as Dark/Light/System; uses `ToggleButton`).
- `MsCard` (container color, 24dp radius, optional onClick, 20dp padding), `HeroCard` (primaryContainer, 32dp radius).
- `StatusPill` (icon + label, tones: neutral/success/warning/error/info).
- `StepperRow` (state icon, title, subtitle, trailing percent, optional expandable sub-steps).
- `MsProgress` (wrappers: determinate wavy linear, indeterminate wavy linear, circular, `LoadingIndicator`; paused state flattens the wave).
- `Skeleton` (shimmer box/line/circle, 1200ms linear sweep).
- `MsSnackbar` host (bottom, above bar, action button, 4s; errors 8s).
- `MsSheet` (modal bottom sheet with drag handle, title, body, button row).
- `MsDialog` (only for destructive confirm when a sheet is unsuitable).
- `StateBlock` (icon 48dp in tonal circle, title, message, primary and secondary action) used for empty, error, offline, session-dead.
- `LogRow`, `StageHeader`, `HeartbeatSummaryRow` (see section 8).
- `BeforeAfter` (compare slider with pinch zoom/pan), `FrameScrubber` (time slider with 48dp thumb, tick marks per second, current time chip, step buttons +/- 1 frame), `StatTile` (icon, value, label; fps, ETA, GPU, VRAM).
- `FieldCard` (labelled rounded tonal text field with leading icon and trailing paste/clear).
- `SettingRow` (choice = dropdown in a tonal field; toggle = switch with supporting text; slider = labelled `Slider(state)` with value chip) and `SettingGroup` (collapsible card, chevron rotates, spring height).
- `CodeChip` (monospace, middle-ellipsised connection code, copy icon button with `Copied` snackbar and haptic).
- `AppTopBar` (title, optional subtitle with GPU name, overflow).

## 6. Screens
Wireframes are ASCII; `|` frame, `[ ]` button, `( )` chip, `###` progress.

### 6.1 Onboarding (first run; 3 pages, `HorizontalPager`, page dots, Skip top-right)
Page 1, title "Upscale video on your phone's schedule", body "MotionSalt runs the heavy work on a free Colab GPU. You control everything from here." Button [Next]. Page 2, title "Pair in three taps", body "Open Colab, run one cell, tap Continue to App. Nothing is uploaded from your phone." Page 3, title "Keep it running in the background", rows with StatusPill: Notifications ("Needed" / "Allowed") button [Allow notifications]; Battery ("Recommended" / "Unrestricted") button [Allow background activity]; helper text from the OEM guide. Primary [Get started] (always enabled), secondary text button [Skip for now]. Persist `onboarded=true`. Haptic `Confirm` on Get started.
```
|                      Skip |
|        (  illustration  ) |   illustration = 160dp tonal circle with brand mark
|  Upscale video on your... |
|  body (2-3 lines)         |
|          o  .  .          |
|  [        Next         ]  |
```
Accessibility: pager announces "Page 1 of 3"; Skip has label "Skip introduction".

### 6.2 Connect (no active session)
Top: brand mark 40dp + "MotionSalt Upscaler" (titleLarge), subtitle "Free video upscaling on Colab".
Hero card (primaryContainer): title "Start a Colab session", body "Open the notebook, run the cell, then tap Continue to App.", primary L [Go to Colab] (open_in_new). Below the button a 3-step guide (numbered circles 1-3): "Open the notebook in your browser", "Run the cell and choose a T4 GPU if asked", "Tap Continue to App, or paste the code below".
Card "Paste your connection code": FieldCard (label "Connection code", placeholder "MSU1...", leading link icon, trailing paste icon), row [Paste] (tonal) [Scan QR] (tonal), primary [Connect] (disabled until the field is non-blank). Error text under the field in error colour with an icon.
Card "Recent session" (only when `saved` exists): title "Last session", subtitle masked host (first 6 chars of tunnel host + "..."), [Reconnect] and a text button [Forget].
States: idle; `connecting` (Connect button spinner "Connecting", hero shows LoadingIndicator under the title); `error` (Snackbar plus inline message: invalid code "That code is not valid. Copy the whole MSU1 code from Colab."; insecure "Colab must use a secure link. Re-run the cell."; unreachable "Could not reach Colab. Check your internet and that the cell is still running."; wrong session "That code is from a different Colab session. Copy a fresh code."; unauthorised "Colab rejected the code. Copy a new one."; version "Update the app to 1.0.0 or later." / "Re-run the notebook, it is out of date."); `deep link received` auto-connects and shows the connecting state with "Opening session from Colab".
Compact wireframe:
```
| [mark] MotionSalt Upscaler |
| ┌ Start a Colab session ──┐|
| │ body                    │|
| │ [   Go to Colab   ]     │|
| │ 1 Open  2 Run  3 Tap    │|
| └─────────────────────────┘|
| Paste your connection code |
| [ link  MSU1...   paste ]  |
| [Paste] [Scan QR]          |
| [        Connect        ]  |
| Last session  [Reconnect]  |
```

### 6.3 Home (session)
App bar: title "Home", subtitle GPU name (e.g. "Tesla T4"), `LivenessChip`, overflow (Self-test, Disconnect).
1. **Status hero** (HeroCard). Headline by state: connecting "Connecting to Colab"; setup needed "Finish setting up"; setup running "Setting up your GPU"; ready "Ready to upscale"; job running "Upscaling"; dead "Session ended". Subline: "Tesla T4 · 15 GB" (from `/health.gpu`). Right: 48dp `LoadingIndicator` when busy else check/warn icon. Primary action button by state: [Finish setup] / [View setup] / [New job] / [View job].
2. **Stat tiles row** (3 tiles, horizontally scrollable on narrow): GPU load % ("GPU"), VRAM "x.x / 15 GB", Disk "xx GB free". Skeleton while health missing.
3. **Engine card**: StatusPill (Not loaded / Loading / Ready / Failed) + mode ("TensorRT" / "ONNX") + message.
4. **Active job card** (only if `active_job`): thumbnail, stage title, percent wavy bar, ETA, tap opens Job.
5. **Quick actions** (ButtonGroup): [New job] [Logs] [Self-test].
Empty (no jobs, ready): StateBlock "Nothing running" / "Add a video link to start your first upscale." [New job].
Error (health failing but session alive): banner card (warning) "Connection unstable. Retrying..." with `Reconnecting` pill; after 20 failures navigate to SessionEnded.

### 6.4 Setup (pushed from Home)
Top bar "Setup" with back. **Overall hero**: percent (displaySmall), label "Step 3 of 7 · Installing dependencies", determinate wavy progress, `LivenessChip` plus text "Working · 18s since last output" derived from heartbeat (`since_output_s`) and watchdog state: working "Working", quiet "Still working (quiet for Ns)", stalled "No activity for Ns. You can retry this step.", dead "Colab worker stopped". Speed/current action line: "Downloading weights · 12.4 MB/s · 41%".
**Steps list** in order with titles: Detect GPU, Warm pip cache, Install dependencies, Verify FFmpeg, Download weights, Check engine, Warm up model. Each is a `StepperRow` card; the dependencies step expands to sub-steps (NumPy, OpenCV, TensorRT CUDA 12, TensorRT, ONNX Runtime GPU, Utilities, PyCUDA). Done rows show "took 0.04s"; skipped rows show "Skipped".
**Log peek** card: last 3 non-heartbeat lines (mono 12sp) and [Open full log].
**Actions**: [Start setup] (state idle), none while running, [Retry step] (failed; passes failed step id), [Retry from start] (text) .
Failed step: card turns errorContainer, shows `error.message`, an expandable "Last output" (log_excerpt, mono), [Retry step] primary.
Done: hero becomes success tone, "Your GPU is ready", [New job].

### 6.5 New job
Top bar "New job". Sections as cards:
1. **Link**: FieldCard "Public video or image link", helper "Google Drive, direct links and most video sites work. Nothing is uploaded from your phone.", [Paste] [Load link]. States: idle; loading "Loading link" (button spinner); invalid "Enter a link that starts with http." inline.
2. **Source card** (when a source exists): filename, StatusPill (Queued/Downloading/Reading details/Ready/Failed), during download: wavy determinate bar, "48.2 of 120 MB · 6.1 MB/s · 12 s left", [Cancel] (DELETE source). Ready: meta chips "1280 x 720", "30 fps", "0:42", "h264", "24.8 MB", audio icon if `has_audio`. Failed: errorContainer + message + [Try again].
3. **Frame and preview card** (video ready): `FrameScrubber` (0..duration - 1 frame; debounced 240ms thumbnail fetch; shimmer while loading), time chip "0:12.40". Image area 16:9 max height 280dp (aspect of the source). [Preview this frame] (tonal L, icon compare). While rendering: dim + LoadingIndicator + "Rendering preview on your GPU" + elapsed. Done: `BeforeAfter` with labels "Original" / "Upscaled", caption "Preview rendered in 3.2 s · 1920 x 1080", API `notes` as a small info row with an info icon. Failed: StateBlock inline "Preview failed", message from API or load error (HTTP status or "Image could not be decoded"), [Try again]. Pinch zoom up to 6x, pan, double-tap resets, divider handle 48dp.
4. **Settings card group** built from `/capabilities.groups`: each group a `SettingGroup` (first expanded, others collapsed). Preset row on top: dropdown "Preset" listing user presets, [Save preset] opens a sheet with name field + Save, long-press or overflow on a preset: Rename / Delete (confirm sheet). [Reset to defaults] text button. Controls follow `visible_when`, `enabled_when` and `applies_to` rules; help text from the schema shown as supporting text; `preview` = "no"/"encoder_only" shows an info icon with tooltip "Only affects the final file".
5. Bottom bar (sticky above nav): [Start upscaling] L filled, enabled when source ready and setup done (else disabled with supporting text "Finish setup first" and a link to Setup). Loading: spinner "Starting job"; success navigates to Job detail.
Capabilities loading: 4 skeleton groups. Capabilities error: StateBlock with [Retry].

### 6.6 Jobs (history)
List of job cards newest first (poll 2 s while visible, cached copy shown first): thumbnail 72dp rounded 12, title = source filename, line 2 "Completed · 0:42 · 1920 x 1080", StatusPill, trailing chevron; running card shows wavy bar + ETA. Overflow per card: Delete (sheet). Empty: StateBlock "No jobs yet" / "Your finished upscales will appear here." [New job]. Loading: 4 skeletons. Error: banner with cached list.

### 6.7 Job detail (running/queued/failed/cancelled)
Top bar: filename, back. **Hero**: stage title ("Pass 1 of 2 · Upscaling"), big percent (displaySmall), wavy determinate progress (paused: flat), line "Frame 312 of 1,260". **Stage stepper** from `job.stages` (state icon, title, pct, took). **Tiles**: FPS, ETA ("about 4 min"), Elapsed, GPU (util + temp), VRAM. **Activity indicator**: `LivenessChip` + sentence from watchdog (working/quiet/stalled/dead) with since-output seconds; stalled shows warning card with [View log]. **Latest log line** card (mono, single line, tap opens Logs). **Controls**: [Pause] only if `features.pause`, [Cancel job] (confirm sheet "Cancel this upscale? Work done so far is lost."), [Resume] when paused. Queued: "Waiting in line · position 2". Failed: errorContainer with `error.message` and [Copy details] [View log]. Cancelled: neutral StateBlock "Job cancelled" [New job].

### 6.8 Logs
See section 8.

### 6.9 Result (job completed)
Top bar "Result". **Player** (Media3 `PlayerView` 16:9 streaming `/jobs/{id}/output` via OkHttp data source with the bearer header; image results use a zoomable image). Skeleton + spinner while buffering; on playback error a StateBlock "Preview unavailable" [Retry]. **Summary card**: filename, size, resolution, duration. **Actions** ButtonGroup: [Download] primary, [Create temp link] tonal. Download states: idle; running (determinate wavy, "Downloading 41%", [Cancel]); interrupted ("Download interrupted" [Resume download]); saved ("Saved to Downloads/MotionSalt" [Open] [Share]); failed (message). **Temp link card** (appears after tapping Create): states per API `TempLink`: idle (explanation "Creates a public link that expires. Nothing is uploaded until you tap Create."), uploading (host, wavy determinate, speed), ready (URL in `CodeChip`, "Expires in 72 hours", [Copy] [Share]), failed (error text, [Try again], [Use other host] = `force=true`). Download folder row: "Save to: Downloads/MotionSalt" [Change folder] (SAF).

### 6.10 Settings
Cards: **Appearance** (ButtonGroup Dark / Light / System; Dynamic colour switch on Android 12+), **Background** (two rows with StatusPill: Notifications Allowed/Needed [Allow]; Battery Unrestricted/Restricted [Allow background activity]; OEM guide text per vendor, in an expandable "Phone-specific tips"), **Session** (Connected to <GPU>, [Run self-test], [Disconnect]), **Storage on Colab** (free space; [Clean old sources]), **About** (MotionSalt Upscaler, "Version 1.0.N", "A MOTIONSALT project by Victor", "Upscaling model: a rebuild of Proteus V3 (V15.5) by legend2008 on Hugging Face. All credit for the model design goes to the original author.", "Free and open source. See the LICENSE file in the repository.").
Self-test opens a full-screen sheet with checks (title, state icon, message, took) and a summary; loading = running spinners.

### 6.11 Disconnect / Pair a different session
Modal bottom sheet "Disconnect from Colab?" body "Your Colab session keeps running. You can reconnect later with the same code while the cell is running." Buttons [Disconnect] (error-tone tonal) and [Stay connected]. Option row (switch) "Also stop the Colab session" which calls `/shutdown`. On confirm: sheet shows spinner "Disconnecting", then end state screen `Disconnected`: StateBlock "Disconnected" / "Your session was closed on this phone." [Pair a new session] (to Connect) [Reconnect] (if saved). Haptic Confirm.

### 6.12 Session ended (colab died or tunnel gone; recovery)
StateBlock with warning icon: title "Colab session ended", message "The cell stopped or the connection was lost. Your finished results on this phone are safe." Actions: [Try to reconnect] (spinner "Reconnecting", 3 attempts then message "Still can't reach Colab"), [Open Colab] , [Pair a new session]. Also shown on `watchdog=dead`, 20 consecutive health failures or HTTP 530/502/503/504/404.

## 7. Notifications (persistent session notification, requirement 6.9)
Service `SessionService` (`foregroundServiceType="specialUse"`, subtype property "pairs with a user-started Colab session and keeps the connection and job progress alive"). Started in `SessionRepository.connected`, stopped on disconnect or session end. Channels: `session_idle` "Colab session" (LOW, no badge), `session_progress` "Job progress" (LOW, onlyAlertOnce), `session_alert` "Job finished or lost" (DEFAULT). Small icon: monochrome brand mark (24dp vector), accent colour = seed #1FA39A, ongoing, `setOnlyAlertOnce(true)`, `setShowWhen(false)`, visibility private, public version "MotionSalt Upscaler".
States (title / text / progress / actions):
- Idle: "Connected to Colab" / "Tesla T4 · Ready" / none / [Open] [Disconnect].
- Setup running: "Setting up · Install dependencies" / latest non-heartbeat log line (<= 80 chars) / determinate overall % / [Open].
- Job running: "Upscaling · 47%" / "Pass 1 of 2 · 12.4 fps · ETA 4 min" with BigText latest log line / determinate / [Open] [Cancel job] [Disconnect].
- Reconnecting / lost: "Colab connection interrupted" / "Retrying... last update 34 s ago" / indeterminate / [Reopen]; after final failure post alert "Colab session ended" and stop foreground.
- Done: alert channel "Upscale finished" / "Tap to view and download your result" / [Open]; foreground returns to idle.
Update cadence: state recomputed on each health poll (2.2 s) and event batch; text always includes "updated Ns ago" only in lost state. Partial wake lock only while a job is running. Notification permission and battery exemption are requested in onboarding and Settings. Android 14: user may swipe the ongoing notification; `deleteIntent` re-posts. Re-attach: on process restart the service reads the saved pairing, resumes the log cursor from SQLite `seq`, and restores the selected job. Mapping function `NotificationModel.from(SessionSnapshot)` is pure and unit tested.

## 8. Logs screen and viewer
Top bar "Logs" with search icon (expands inline field, shows "3 of 41" match count and up/down), overflow (Copy visible, Share, Export file, Clear view, Show heartbeats). Filter chips row (scrollable): Level (All / Info / Success / Warn / Error), Source (All, Setup, Pip, Download, Engine, FFmpeg, GPU, System), Stage (from data), toggle "Heartbeats". Chips use `FilterChip` with shape morph.
Row anatomy (single line, wraps on tap to expand): 3dp level bar | time "12:04:31" (mono 11sp, onSurfaceVariant) | source chip (4-letter code, 10sp) | message (mono 12sp, onSurface). Long messages ellipsise at 2 lines; tap toggles full text; long-press copies the line with haptic.
`StageHeader`: when `stage` changes, a pinned sticky-header row "Install dependencies" with elapsed.
Heartbeat collapsing: consecutive `kind=heartbeat` events become one `HeartbeatSummaryRow` "38 heartbeats · GPU 31% · last 4 s ago" (hidden when Heartbeats toggle off).
Jump to latest: small FAB (arrow_downward) appears when not at tail; auto-follow when at tail; pausing follow on user scroll.
Copy/share/export: copy = visible filtered lines; share = `Intent.ACTION_SEND` text (<= 200 KB else file); export = SAF `CREATE_DOCUMENT` `.txt` using `SessionLogs.write`.
Loading: skeleton lines then pages of 500 via `SessionLogs.page` with `before` cursor (older lines load when scrolling to the top). Empty: StateBlock "No log lines yet" / "Lines appear here as soon as Colab reports something." Filtered empty: "No lines match" [Clear filters].
Performance: `LazyColumn(key = seq, contentType)`, precomputed `AnnotatedString` cache, filters applied in SQL, in-memory window of at most 2,000 rows around the viewport; 50,000-line JVM test for pagination/filter/search pipeline.
Persistence: SQLite store per session id (existing).

## 9. Colab connect card spec
Self-contained HTML/CSS/JS, system fonts, inline SVG, width 100% (max 480px), `color-scheme: light dark`, CSS variables mapped to the app tokens, dark default when the output background luminance < 0.5 else light.
States:
1. **Starting**: card title "Starting MotionSalt", a checklist of 4 steps (Install API dependencies, Fetch backend, Start server, Open secure tunnel) with spinner / check; each step has elapsed seconds.
2. **Connecting tunnel**: same list with the last step active, text "Opening a secure tunnel (usually 5 to 15 seconds)".
3. **Connected**: green check header "Connected. Keep this cell running." Primary full-width **[Continue to App]** (56px high, filled, radius 28px) linking to `motionsalt-upscaler://connect?code=...` with `intent://` fallback attempted via a small text button **Open directly** if the first link does nothing after 1.5s (no popups). **CodeChip**: monospace middle-ellipsised code + **[Copy code]** button which shows "Copied" for 2s (clipboard API, execCommand fallback, and select-all fallback text field). Collapsible `<details>` **Pair another device** containing the QR at 168px with caption "Scan from another phone running the app". Hint text "If the button does nothing, copy the code and paste it in the app." fully visible (wraps).
4. **Error**: errorContainer card, message (tunnel failed, deps failed), **[Retry]** hint "Re-run this cell" and "Show details" `<details>` with the last 20 log lines.
Accessibility: buttons are real `<a>`/`<button>` with 48px+ targets, focus rings, `aria-live="polite"` for state changes, contrast >= 4.5:1, honours `prefers-reduced-motion`.
Programmatic checks (headless browser in Actions at 390px, light and dark): no horizontal overflow, primary button height >= 48 and is the largest tap target, contrast ratios, all four states render.

## 10. Accessibility and quality bar (checklist per screen; ticked in `docs/UI_VERIFICATION.md`)
1. Spacing on the 4/8dp grid; margins 16 (compact). 2. Touch targets >= 48dp. 3. Contrast >= 4.5:1 text, 3:1 UI. 4. Font scale 200% screenshot (`fontScale = 2f`) without clipping, buttons wrap. 5. TalkBack: every icon button labelled, progress has range info and a spoken percent, status pills read "Status: running", live region for step changes, heading semantics on card titles. 6. Landscape and tablet (rail, max width 640 / two-pane on expanded). 7. Dark and light. 8. Reduced motion. 9. Edge-to-edge with insets (no text under bars). 10. Every state exists: first-run, loading, empty, populated, error, offline, session-dead, in-progress, done.
Verification plan: Roborazzi/Robolectric screenshot tests render every screen and state in light, dark, and 2x font on the JVM in Actions, committed under `docs/ui/screens/`; JVM unit tests for state holders (connect, setup events, preview loader, notification mapping, log filter/search); Compose UI tests via Robolectric for control wiring; manual review of rendered PNGs when viewable. Device-only items (real scrolling performance, Doze behaviour, OEM kill behaviour) are listed as unverified.

## 11. Preview bug (design input to U6)
Old code swallowed every failure when loading preview images (`runCatching{...}.getOrNull()`), decoded full-resolution PNGs without bounds (an upscaled frame can be tens to hundreds of MB, which fails or is refused by the canvas), showed nothing while loading, and used a 34 s read timeout on a quick tunnel. New `PreviewRepository`: explicit `Result` with typed errors (Http(status), Timeout, Decode, OutOfMemory), `inSampleSize` bounded to 4096 px on the long side and <= 64 MB, up to 3 retries with backoff, progress and error surfaced in UI, and the dimensions logged to the app log. Regression test serves a fake backend and asserts the image state becomes `Ready(width,height)` and that failures become `Failed(reason)` rather than silence. Root cause on device remains unconfirmed until a phone run; the candidates above are all defects in the old code.
