# MotionSalt Upscaler — UI Design System v2 (Premium Refresh)

**Status:** Active design spec for `ui-premium-v2` (U1 complete; drives U2–U7).  
**Brand:** MOTIONSALT (Nigeria) — free mobile anime video upscaler powered by Proteus V3 (Kroteus V15.5) by **KZM.FX**.  
**Target feel:** High-end mastering console / pro video & audio tool (think DaVinci Resolve, Topaz Video AI, Linear dark precision) — deep obsidian ink, brushed metallic silver, electric sapphire-cobalt focal accents, hairline geometry, restrained glow, zero clutter, zero emoji.

---

## 1. "Before" Critique (v1 Baseline — `docs/ui/screens/`, 65 PNGs)

Grounded in the existing `Theme.kt`, `Components.kt`, screen Kotlin sources, `themes.xml`, and `SessionService.kt` against the 65 baseline captures in `docs/ui/screens/` and 18 in `docs/ui/colab/`:

1. **Disconnected brand palette:** The v1 app uses a minty teal seed (`#1FA39A`) with green-tinted obsidian (`#0A0F0E`) and mint-tinted light surfaces (`#F6FAF8`), while the redesigned launcher icon (`branding/icon-main.png`) is a **metallic silver "M" on `#040508` with a sapphire-cobalt diagonal glow**. The app feels unrelated to its own icon, and the notification accent (`#1FA39A`) reinforces the mismatch.
2. **Flat, boxy container hierarchy:** Cards sit on `surfaceContainer` with no hairline edge, no inner top highlight, and uniform `24 dp` rounded corners everywhere. In dark mode, low-contrast teal-gray containers melt into the background without the crisp machined separation of pro software.
3. **Hero restraint & focal drama missing:** `HeroCard` uses a flat solid `primaryContainer` block (`#265B56`) instead of a deep sapphire layered surface with subtle radial glow, specular top hairline, and bold typographic contrast. On `JobScreen` and `SetupScreen`, numbers don't command the screen.
4. **Inconsistent brand mark rendering:** `BrandMark` paints a flat icon inside a teal square (`primaryContainer`), losing the signature deep-ink metallic presence of `branding/icon-main.png`.
5. **Understated Credits & About:** `CreditsScreen` renders KZM.FX inside a plain single `MsCard` with stacked tonal buttons and raw URLs below — functional, but not respectful or prominent enough for the model creator.
6. **Splash & chrome polish:** `values-night/themes.xml` uses green-black `#0A0F0E` instead of matching the obsidian `#040508`/`#05070B` icon field, and `values/themes.xml` uses mint `#F6FAF8`.
7. **Component density & empty states:** Empty states (`StateBlock`) use a plain tinted circle + Material vector instead of custom Compose vector/Canvas compositions; `JobsScreen` rows lack visual rhythm (progress bar preview for active jobs, metadata chips, refined status pills); `LogsScreen` can feel much more like a pro studio console with refined level rails, mono typography hierarchy, and subtle stage dividers.

**What stays strong from v1 (preserved verbatim):**
- Exact functional contracts, routes, ViewModel flows, `SessionService` foreground types, `testTag` hooks, and accessibility semantics.
- Before/after compare slider where divider stays fixed on screen while only the two images zoom & pan.
- Network-health indicator top right of `AppTopBar` opening the detail bottom sheet.
- Docked vs Floating navigation bar/rail preference (`AppPrefs.navStyle`).
- Dark default, Light, and System themes; dynamic colour OFF by default (brand consistency) and toggleable in Settings.
- All 4/8 dp spacing discipline, >= 48 dp touch targets, TalkBack roles/live regions, and 50,000-line SQLite log pagination.

---

## 2. Palette — Derived from `branding/icon-main.png`

Pure-Python scanline sampling of `branding/icon-main.png` (1254 × 1254 RGB) established the exact icon DNA:
- **Outer / adaptive field:** `#040508` (near-black ink)
- **Deep sapphire glow cluster (dominant hue 220–225°):** `#1D3263` (avg), `#1A4389` (hue 215–220°)
- **Cool steel slate (hue 225–230°):** `#39446E`
- **Electric metallic cobalt (avg bright blue):** `#3076CF` / `#237CE8`
- **Peak specular blue-ice (hue 195–210°):** `#0383FE`, `#2698FC`, `#40C6FD`
- **Brushed metallic silver:** `#D4D9E6`

**Decision:** Replace the unrelated `#1FA39A` teal seed completely with **Metallic Cobalt-Sapphire** (primary), **Brushed Silver-Slate** (secondary), and **Specular Ice-Cyan** (tertiary, used sparingly for active GPU/live data). Keep semantic success/warning/error roles distinct and always paired with icon + word.

### 2.1 Dark Theme Roles (`MsDark` — default)

| Role | Hex | Paired With | Computed Contrast | WCAG |
| --- | --- | --- | --- | --- |
| `background` | `#05070B` | `onBackground` `#E6ECF5` | **16.97 : 1** | AAA |
| `surface` | `#070A10` | `onSurface` `#E6ECF5` | **16.68 : 1** | AAA |
| `surfaceContainerLowest` | `#030407` | `onSurface` `#E6ECF5` | > 17 : 1 | AAA |
| `surfaceContainerLow` | `#0B1018` | `onSurface` `#E6ECF5` | **16.05 : 1** | AAA |
| `surfaceContainer` | `#101622` | `onSurface` `#E6ECF5` | **15.24 : 1** | AAA |
| `surfaceContainerHigh` | `#161E2D` | `onSurface` `#E6ECF5` | **14.06 : 1** | AAA |
| `surfaceContainerHighest` | `#1D273A` | `onSurface` `#E6ECF5` | **12.60 : 1** | AAA |
| `surfaceVariant` | `#1D273A` | `onSurfaceVariant` `#9BA8BE` | **6.23 : 1** | AA+ |
| `onSurfaceVariant` | `#9BA8BE` | `surface` `#070A10` | **8.24 : 1** | AAA |
| `onSurfaceVariant` | `#9BA8BE` | `surfaceContainer` `#101622` | **7.53 : 1** | AAA |
| `onSurfaceVariant` | `#9BA8BE` | `surfaceContainerHigh` `#161E2D` | **6.95 : 1** | AA+ |
| `primary` | `#70B5FF` | `surface` `#070A10` | **9.19 : 1** | AAA |
| `primary` | `#70B5FF` | `surfaceContainer` `#101622` | **8.40 : 1** | AAA |
| `onPrimary` | `#051A36` | `primary` `#70B5FF` | **8.07 : 1** | AAA |
| `primaryContainer` | `#11294A` | `onPrimaryContainer` `#D8EBFF` | **11.98 : 1** | AAA |
| `secondary` | `#C8D2E3` | `surface` `#070A10` | **13.00 : 1** | AAA |
| `onSecondary` | `#141C2A` | `secondary` `#C8D2E3` | **11.21 : 1** | AAA |
| `secondaryContainer` | `#1B2436` | `onSecondaryContainer` `#DCE5F5` | **12.25 : 1** | AAA |
| `tertiary` | `#64D2FF` | `surface` `#070A10` | **11.51 : 1** | AAA |
| `onTertiary` | `#032133` | `tertiary` `#64D2FF` | **9.62 : 1** | AAA |
| `tertiaryContainer` | `#0D2F45` | `onTertiaryContainer` `#CBEFFF` | **11.48 : 1** | AAA |
| `error` | `#FF8A85` | `surface` `#070A10` / `container` `#101622` | **8.70 / 7.95 : 1** | AAA |
| `onError` | `#3D0307` | `error` `#FF8A85` | **7.60 : 1** | AAA |
| `errorContainer` | `#4E1418` | `onErrorContainer` `#FFD8D5` | **11.16 : 1** | AAA |
| `outline` (UI) | `#5D6C85` | `surface` / `container` | **3.73 / 3.40 : 1** | AA UI |
| `outlineVariant` | `#243044` | Hairline decorative divider (not essential text) | — | Deco |
| `inverseSurface` | `#EEF3FA` | `inverseOnSurface` `#111824` | **15.96 : 1** | AAA |
| `inversePrimary` | `#1555B8` | `inverseSurface` `#EEF3FA` | **6.23 : 1** | AA+ |

**Dark Semantic Extras (`MsDarkExtras`):**
| Role | fg | onFg | container | onContainer | fg/surface | onCont/cont |
| --- | --- | --- | --- | --- | --- | --- |
| `success` | `#5EDB9E` | `#042B18` (8.87:1) | `#0D3522` | `#C6F5DC` | **11.42 : 1** | **11.29 : 1** |
| `warning` | `#F5C663` | `#2F1D00` (10.13:1) | `#3F2904` | `#FFE6AE` | **12.40 : 1** | **11.23 : 1** |
| `info` | `#68B9FF` | `#051A36` | `#102844` | `#D4EAFF` | **9.41 : 1** | **12.07 : 1** |

**Dark Gradient & Chrome Tokens:**
- Primary CTA gradient: `#5EA4FF` → `#8ECAFF` (with `onPrimary` `#051A36`: **6.82 : 1** to **9.97 : 1** — AAA-grade legibility across entire button!).
- Hero card surface gradient: linear `#11223E` (top-left) → `#0B1322` (mid) → `#090E18` (bottom-right), plus subtle radial sapphire glow `#2456A8` at 24% alpha in top-right corner.
- Hairline border: `1.dp` `#9EB8E0` at 12% alpha (cards) / `#7AB9FF` at 22% alpha (hero & focused cards) / top inner specular edge `#D8EBFF` at 14% alpha.
- Card sheen: subtle vertical gradient from `#FFFFFF` 3.5% alpha (top 1 px) fading to transparent.

### 2.2 Light Theme Roles (`MsLight`)

| Role | Hex | Paired With | Computed Contrast | WCAG |
| --- | --- | --- | --- | --- |
| `background` | `#F4F6FA` | `onBackground` `#101724` | **16.59 : 1** | AAA |
| `surface` | `#F4F6FA` | `onSurface` `#101724` | **16.59 : 1** | AAA |
| `surfaceContainerLowest` | `#FFFFFF` | `onSurface` `#101724` | **17.95 : 1** | AAA |
| `surfaceContainerLow` | `#EDF1F7` | `onSurface` `#101724` | **15.83 : 1** | AAA |
| `surfaceContainer` | `#E6ECF4` | `onSurface` `#101724` | **15.10 : 1** | AAA |
| `surfaceContainerHigh` | `#DEE6F1` | `onSurface` `#101724` | **14.27 : 1** | AAA |
| `surfaceContainerHighest` | `#D4DFEC` | `onSurface` `#101724` | **13.30 : 1** | AAA |
| `onSurfaceVariant` | `#445066` | `surface` `#F4F6FA` / `container` `#E6ECF4` | **7.51 / 6.83 : 1** | AAA/AA+ |
| `onSurfaceVariant` | `#445066` | `containerHigh` / `containerHighest` | **6.46 / 6.02 : 1** | AA+ |
| `primary` | `#1454B5` | `surface` `#F4F6FA` / `#FFFFFF` | **6.55 / 7.08 : 1** | AA+/AAA |
| `onPrimary` | `#FFFFFF` | `primary` `#1454B5` | **7.08 : 1** | AAA |
| `primaryContainer` | `#D7E8FF` | `onPrimaryContainer` `#0A2E66` | **10.58 : 1** | AAA |
| `secondary` | `#3D4B63` | `surface` `#F4F6FA` | **8.14 : 1** | AAA |
| `onSecondary` | `#FFFFFF` | `secondary` `#3D4B63` | **8.80 : 1** | AAA |
| `secondaryContainer` | `#DDE4F0` | `onSecondaryContainer` `#1E293B` | **11.45 : 1** | AAA |
| `tertiary` | `#03628A` | `surface` `#F4F6FA` | **6.23 : 1** | AA+ |
| `onTertiary` | `#FFFFFF` | `tertiary` `#03628A` | **6.74 : 1** | AA+ |
| `tertiaryContainer` | `#CBEFFF` | `onTertiaryContainer` `#05364F` | **10.52 : 1** | AAA |
| `error` | `#B0262A` | `surface` `#F4F6FA` | **6.15 : 1** | AA+ |
| `onError` | `#FFFFFF` | `error` `#B0262A` | **6.65 : 1** | AA+ |
| `errorContainer` | `#FFDAD8` | `onErrorContainer` `#680E12` | **9.80 : 1** | AAA |
| `outline` (UI) | `#66738A` | `surface` `#F4F6FA` | **4.43 : 1** | AA UI |
| `inverseSurface` | `#0E141F` | `inverseOnSurface` `#EFF4FA` | **16.68 : 1** | AAA |
| `inversePrimary` | `#7AB9FF` | `inverseSurface` `#0E141F` | **8.97 : 1** | AAA |

**Light Semantic Extras (`MsLightExtras`):**
| Role | fg | onFg | container | onContainer | fg/surface | onCont/cont |
| --- | --- | --- | --- | --- | --- | --- |
| `success` | `#126E40` | `#FFFFFF` (6.31:1) | `#C8F5DC` | `#07381F` | **5.83 : 1** | **11.01 : 1** |
| `warning` | `#855100` | `#FFFFFF` (6.62:1) | `#FFE5B0` | `#3F2600` | **6.11 : 1** | **11.48 : 1** |
| `info` | `#1454B5` | `#FFFFFF` | `#D7E8FF` | `#0A2E66` | **6.55 : 1** | **10.58 : 1** |

**Light Gradient & Chrome Tokens:**
- Primary CTA gradient: `#124CA3` → `#1D68D6` (with `#FFFFFF`: **8.11 : 1** to **5.25 : 1** — passes AA across entire surface!).
- Hero card surface gradient: `#FFFFFF` (top-left) → `#EAF2FF` (bottom-right) with subtle cool radial `#6AAEFF` at 14% alpha.
- Hairline border: `1.dp` `#142642` at 9% alpha (cards) / `#1454B5` at 18% alpha (hero).

---

## 3. Depth, Borders, Gradients & Glow Recipe (No Blur Jank)

- **Zero real-time blur** on cards/lists so mid-range phones run at locked 60/120 fps even on 50,000-line logs.
- **Machined tonal layering:**
  1. Canvas (`background`: `#05070B` dark / `#F4F6FA` light)
  2. Standard card (`surfaceContainer` + `1.dp` hairline border + subtle top-edge inner highlight stroke `#FFFFFF` 5% dark / 70% light)
  3. Elevated card / sheet / floating nav (`surfaceContainerHigh` + `1.dp` hairline border + crisp shadow on floating capsule only)
  4. Hero card (1 per screen max!): subtle directional gradient + soft off-center radial sapphire glow drawn in `drawBehind` (single cheap GPU radial gradient pass!) + `1.dp` luminous accent hairline border.
- **Glow restraint:** Only the **one hero element per screen** (e.g., active progress ring, hero card backdrop, primary CTA sheen, brand emblem) carries a subtle glow (`<= 24%` alpha). Zero neon halos, zero rainbow borders.

---

## 4. Typography & Licences

- **At most 2 font families**, bundled/platform — **zero runtime network downloads**:
  - **Primary UI family:** `FontFamily.SansSerif` (Android Roboto / OEM Variable Sans with tabular figures `fontFeatureSettings = "tnum"`). Ships with every Android device (Apache 2.0 / zero APK bloat / crisp variable weights 400–700).
  - **Technical / Log / Code family:** `FontFamily.Monospace` (Android Roboto Mono / Droid Sans Mono, Apache 2.0) for log console rows, connection codes, hashes, and frame metrics.
- **Scale & hierarchy (confident display, tight tracking, generous body leading):**
  - `displayLarge` (hero KPI numbers: percent, fps): `48sp / 52sp`, Bold (700), `-1.2sp` tracking, `tnum`.
  - `displaySmall`: `36sp / 42sp`, SemiBold (600), `-0.8sp` tracking, `tnum`.
  - `headlineMedium`: `28sp / 34sp`, SemiBold (600), `-0.5sp` tracking, `tnum`.
  - `headlineSmall`: `24sp / 30sp`, SemiBold (600), `-0.3sp` tracking.
  - `titleLarge`: `20sp / 26sp`, SemiBold (600), `-0.2sp` tracking.
  - `titleMedium`: `16sp / 22sp`, SemiBold (600), `-0.1sp` tracking.
  - `titleSmall`: `14sp / 20sp`, SemiBold (600), `0sp`.
  - `bodyLarge`: `15sp / 23sp`, Normal (400), `0.05sp` (generous 1.53× leading).
  - `bodyMedium`: `14sp / 21sp`, Normal (400), `0.05sp`.
  - `bodySmall`: `12sp / 17sp`, Normal (400), `0.1sp`.
  - `labelLarge`: `14sp / 18sp`, SemiBold (600), `0.1sp`.
  - `labelMedium`: `12sp / 16sp`, SemiBold (600), `0.2sp`.
  - `labelSmall`: `11sp / 14sp`, SemiBold (600), `0.4sp` (caps micro-headers use `0.9sp` letter spacing).
  - `MsMono` (`12sp / 17sp`, Normal) and `MsMonoSmall` (`11sp / 15sp`, Normal) for console logs and pairing code.

---

## 5. Shape & Spacing

- **4 dp grid:** `4, 8, 12, 16, 20, 24, 32, 48 dp`.
- Compact (`< 600 dp`): `16 dp` outer margin, `12 dp` card gap, `18–20 dp` card inner padding (`24 dp` HeroCard).
- Medium (`>= 600 dp`): `24 dp` outer margin, side navigation rail, content max width `680 dp` centered.
- Expanded (`>= 840 dp`): `28 dp` margin, two-pane layouts where appropriate (Home, Jobs+Detail, NewJob+Preview).
- **Corner radii:**
  - `extraSmall`: `8 dp` (badges, micro tags, log source chip)
  - `small`: `12 dp` (chips, pressed button morph target, inner stat tiles)
  - `medium`: `16 dp` (text inputs, preview viewport, inline rows)
  - `large`: `22 dp` (standard cards — slightly tighter than v1's puffy 24 dp for a sleeker pro-hardware silhouette)
  - `extraLarge`: `28 dp` (HeroCard, bottom sheet top corners)
  - `full`: pill (`50%`) for primary CTAs, status pills, floating nav capsule, active indicator.
- Minimum touch target: **`48 × 48 dp`** everywhere.

---

## 6. Motion & Haptics

- Uses `MaterialExpressiveTheme` + `MotionScheme.expressive()`.
- **Reduce motion helper (`rememberReducedMotion()`):** Reads `Settings.Global.ANIMATOR_DURATION_SCALE == 0f` (safely returning `false` on test/fallback contexts if unavailable). When true: disables shimmer sweeps, heartbeat pulse, wavy progress motion, count-up tweening, and spring overshoot.
- **Signature motion language:**
  - **Progress ring & bar:** Smooth animated sweep with subtle metallic specular shimmer while `active = true` (static flat track when paused/done/failed/reduce-motion).
  - **Heartbeat pulse:** Calm breathing ring halo (`1800 ms` sine ease) on live connected status dot and active hero badge only.
  - **Count-up numbers (`AnimatedNumber`):** Smooth tabular interpolation for percent, fps, and progress figures (`320 ms` FastOutSlowIn; instant under reduce motion).
  - **Screen transitions:** Fade-through (`220 ms` in / `90 ms` out) with subtle `8 dp` vertical shared-axis shift.
  - **Press feedback:** Subtle `0.985f` scale on clickable cards, corner morph on `MsButton` press (`28 dp → 14 dp`).
- **Haptics** (matching `docs/UI_DESIGN.md` §2.7):
  - `ContextClick`: toggle, segment, step change, scrubber detents.
  - `Confirm`: connected, setup done, job done, temp link ready, download saved, Get started.
  - `Reject`: failure, invalid input.
  - `LongPress`: copy line / code.
  - Never on scroll or heartbeat tick.

---

## 7. Shared Components (`ui/components/Components.kt` + `BrandVisuals.kt`)

Every component respects Dark & Light, 200% font scale, TalkBack semantics, and Reduce Motion:
1. **`BrandMark`** — Obsidian-sapphire metallic squircle with radial diagonal glow + crisp vector `MsIcons.Brand` in brushed silver (`#E6ECF5`), hairline inner highlight.
2. **`HeroCard`** — One focal hero per screen; radial sapphire glow (`drawBehind`), subtle gradient fill, `1.dp` luminous accent hairline, `28.dp` radius, optional pulse edge when live.
3. **`MsCard`** — Layered `surfaceContainer` with `1.dp` hairline border + subtle top-edge sheen, `22.dp` radius, press scale `0.985f` when clickable.
4. **`MsButton`** — `Filled` (metallic cobalt gradient with subtle top specular sheen!), `Tonal` (sapphire-tinted glass), `Outlined` (hairline), `Text`; sizes S/M/L; danger variant; loading spinner + progressive verb; press radius morph.
5. **`StatusPill`** — Compact pill with leading `10–14.dp` vector icon (or breathing dot when `live = true`), word label, low-alpha tinted surface + `1.dp` matching border (status is never colour-only).
6. **`MsProgress` / `MsRingProgress` / `MsLoading`** — Determinate linear bar with subtle metallic shimmer when active, circular precision gauge (`MsRingProgress`) with hero center slot and subtle sapphire glow arc, indeterminate bar & morphing loader.
7. **`StatTile`** — Micro-header uppercase label (`labelSmall` wide tracking) + tabular bold value (`titleLarge` / `headlineSmall`) + optional muted unit/subtitle + hairline border.
8. **`AnimatedNumber`** — Tabular count-up formatter for percentages, fps, counts.
9. **`SkeletonCard` / `SkeletonLine` / `SkeletonBox`** — Smooth sapphire-tinted shimmer sweep (`1200 ms`, respects reduce motion).
10. **`StateBlock` + custom Compose illustrations** — Clean geometric vector illustrations drawn directly in Compose `Canvas` (no stock art, no emoji): `IdleSlate` (film frame + sparkles), `ConnectionNode` (orbiting signal arcs), `ConsoleLines` (styled terminal bars), `CheckShield` (metallic checkmark ring), `AlertPulse` (geometric warning crest).
11. **`StepperRow`** — Vertical rail timeline connecting setup steps (pending hollow node, running pulsing cobalt node + bar, done crisp emerald check, failed error node + retry).
12. **`CodeChip`** — Pro monospace pill on `surfaceContainerLowest`, subtle accent border, middle-ellipsised code, instant Copy button with haptic + "Copied" state.
13. **`LivenessChip` & `ConnectionHealthBadge`** — Top-right refined network indicator pill with colored dot + concise status, opens machined `ConnectionHealthSheet` modal bottom sheet.
14. **`AppTopBar`** — Seamless obsidian/light header with subtle bottom hairline when scrolled (clean visual anchor), crisp back button, title + monospace/muted subtitle.
15. **`MsSheet` / `MsDialog` / `MsSnackbar` / `MsSegmented` / `FieldCard` / `SettingGroup` / `SettingRow` / `NumberedStep` / `EmptyState`.**

---

## 8. Screen-by-Screen Layout Specifications

### 8.1 Splash & Launcher Icon Surroundings
- `values-night/themes.xml`: `splash_bg = #05070B` (matches obsidian `#040508` icon field seamlessly).
- `values/themes.xml`: `splash_bg = #F4F6FA` (clean porcelain-silver light canvas).
- `drawable/ic_splash.xml`: Deep sapphire `#0F2744` M mark.
- `drawable-night/ic_splash.xml`: Brushed ice silver `#E6ECF5` M mark.
- `drawable/ic_launcher_monochrome.xml` + `mipmap-anydpi-v26/*`: Untouched crisp vector geometry verified in `docs/ICON.md` (`#040508` background, 100% inside safe zone).

### 8.2 Onboarding (3-page `HorizontalPager`, dark default)
- Full-bleed subtle radial sapphire top-wash behind the focal illustration.
- Top bar: compact `BrandMark` + "MOTIONSALT" tracked wordmark on left, `Skip` text button on right.
- Page 1: Custom Compose **cinema upscale frame illustration** (split raw/sharp lines with metallic M glow) → headline "Upscale video on your phone's schedule" → concise body.
- Page 2: Custom Compose **3-node wireless pair illustration** → headline "Pair in three taps" → numbered sleek step pills.
- Page 3: Permission checklist cards (`Notifications`, `Battery`) with `StatusPill` + crisp tonal action buttons + helper note.
- Bottom bar: machined pill page indicator (active pill stretches horizontally with spring physics!) + full-width gradient primary `[Get started]` / `[Next]`.

### 8.3 Connect Screen & Colab Connect Card
- Top: refined `BrandMark` + "MOTIONSALT" eyebrow + bold headline "Connect to Colab GPU" + subtitle.
- Hero card: Primary workflow choice — **Open in Colab Host** (with subtle sapphire icon badge & metadata line "Keep-alive browser built in") or **Paste connection code** (`FieldCard` with monospace input, paste icon button, inline validation error banner).
- Secondary compact row: **Scan QR** tonal button + **Open notebook** outlined button.
- Compact expandable **How it works** card with 3 `NumberedStep` items.
- Connecting state: Centered `MsRingProgress` / morphing loader + status copy + subtle shimmer progress + Cancel action.
- Colab HTML connect card (`backend/msu/pairing_card.py` — note: backend HTML is verified separately; we document exact token parity with v2 `#070A10` / `#70B5FF` / `#1454B5` and keep copy-code fallback intact; no backend logic changes).

### 8.4 Home (Session Screen)
- `AppTopBar` ("MotionSalt", subtitle = GPU name e.g. `Tesla T4 · Ready`, right = `ConnectionHealthBadge`).
- **One HeroCard:** Live breathing dot + session status headline, `MsRingProgress` (setup or active job %), hero GPU stat row (`GPU`, `VRAM`, `Uptime` in tabular monospace), single primary CTA (`Set up GPU`, `New upscale job`, or `Open active job`).
- **Setup card** (when setup incomplete/running): sleek compact progress teaser with current step title & arrow to full `SetupScreen`.
- **Active job spotlight** (when running): crisp progress bar with shimmer, fps + ETA, quick tap to `JobScreen`.
- **Quick actions grid:** clean 2-column compact machined tiles (`Colab Host`, `Self-test`, `Logs`, `Credits` shortcut).
- Responsive: On Medium/Expanded tablets (`>= 600/840 dp`), two-pane layout places the Session Hero on the left and Setup/Job/Quick actions on the right.

### 8.5 Setup Screen
- HeroCard: Huge tabular percent (`displayLarge`) with `MsRingProgress` or wide shimmer bar, stage count eyebrow (`STEP 2 OF 5`), clear status pill, calm animated status label.
- Vertical timeline `StepperRow` card showing every step connected by a crisp hairline rail; completed steps show emerald check, running step glows cobalt with inline determinate bar, failed step expands error + Retry button.
- **Calm live log teaser** (`surfaceContainerLowest` mini-console card showing last 3 monospace lines with muted timestamps + `Open full logs` link).
- Bottom action area: `Start setup` / `Retry failed step` / `Continue to New job` gradient primary CTA.

### 8.6 New Job, Preview Before/After & Source Picker
- Clean grouped vertical cadence (two-pane on Expanded tablets: controls left, live preview sticky right!):
  - **Source Card:** Clean segmented source selector (Upload, Colab files, Direct URL), video metadata chips (`res`, `fps`, `duration`, `codec`) in crisp `StatTile` pills, loading shimmer states.
  - **Preview Card:** Full-bleed rounded `16 dp` viewport with crisp hairline frame, floating corner badges (`Before` / `After`), **BeforeAfter** slider with **fixed screen-space divider** and crisp metallic circular drag handle (only images zoom & pan — behaviour untouched!), `FrameScrubber` with precision tick marks and `-1 / +1` frame step buttons. Skeleton / loading dim overlay with elapsed seconds + explicit typed error retry card.
  - **Preset & Settings Cards:** Sleek horizontal preset selector pills with import/export icons, collapsible `SettingGroup` cards with hairline dividers, rotating chevron, spring expand, crisp `MsSegmented` and tabular slider value chips.
  - **Sticky Launch Bar:** Primary gradient CTA `[Start upscale job]` showing selected output resolution summary.

### 8.7 Jobs List Screen
- Segmented section headers (`ACTIVE`, `HISTORY` in wide-tracked micro-caps with counts).
- Loading: 3 crisp `SkeletonCard` shimmer placeholders.
- Empty: Custom Compose **film-frame empty illustration** + "No jobs yet" + `[Start a job]`.
- Job row (`MsCard`): Leading icon badge tinted by state, crisp title (output name / stage), timestamp + resolution metadata, strong `StatusPill`, inline thin metallic progress bar on active jobs, subtle delete icon button on finished jobs (opens `MsSheet` confirm).
- Tablet Expanded: Master list on left, quick summary prompt or selected job preview on right.

### 8.8 Job Detail Screen
- `AppTopBar` ("Job detail", back arrow, `LivenessChip` in actions).
- **HeroCard (single focal point):** Precision `MsRingProgress` (`116 dp`) housing huge tabular percent (`displaySmall`/`headlineMedium`) + stage subtitle + crisp state `StatusPill` + wide shimmering linear bar when active.
- **Metrics Grid (2×2 `StatTile`):** `FPS`, `ETA`, `FRAMES`, `PASS / STAGE` — bold tabular numbers, micro-caps labels.
- **SpeedCard (when backend provides `speed`):** Preserves exact text `"%.2f fps over %d frames"` for `CreditsAndSpeedTest`, plus sleek engine chip (`TensorRT fp16 2x CUDA graph`) and stage timing bottleneck breakdown bar.
- **Actions row:** Tonal `View logs`, `Cancel` (sheet confirm), `Open result` (gradient primary on completed).
- Missing / loading states use custom Compose illustration & skeletons.

### 8.9 Logs Screen (Pro Studio Console)
- Clean top bar with expandable inline monospace search (`"3 of 41"` match counter + prev/next buttons) and overflow menu (Copy, Share, Export, Clear, Heartbeats toggle).
- Scrollable `FilterChip` bar with crisp selected hairline borders (Level: All/Info/Success/Warn/Error, Source, Stage, Heartbeats).
- Console viewport on `surfaceContainerLowest` (`#030407` dark / `#FFFFFF` light) with subtle top/bottom hairline rules.
- Row anatomy: `3.dp` flush color-coded level rail | tabular mono timestamp (`11sp`, muted) | fixed-width source pill (`9–10sp` mono) | crisp message (`12sp` mono, taps to expand, long-press copies with haptic).
- Sticky `StageHeader` band on `surfaceContainerHigh` with subtle sapphire left accent + elapsed time.
- Collapsed `HeartbeatSummaryRow` showing calm pulse dot + count + GPU telemetry.
- Floating machined `Jump to latest` pill/FAB when scrolled away from tail.
- 50,000-line SQLite pagination & `LazyColumn(key = seq)` preserved identically — zero blur, zero extra allocations in item composition!

### 8.10 Result Screen
- HeroCard: Celebratory machined emerald-sapphire completion banner (`CheckShield` miniature badge + output filename + crisp resolution/size/fps metadata pills).
- Video player viewport in crisp `16.dp` hairline-framed `surfaceContainerLowest` card with rounded corners.
- Primary gradient CTA: `[Save to phone]` (with live determinate progress bar & speed during download).
- Optional **Temporary share link** card: crisp idle/uploading/ready/failed states with `CodeChip`-style copyable URL + Share button + expiry label.
- Secondary row: `Run another`, `View logs`.

### 8.11 Settings & About Screen
- Added **instant inline search bar** at top of Settings to filter groups/rows quickly without hiding anything when empty.
- Grouped `SettingGroup` cards with micro-caps section titles (`APPEARANCE`, `CONNECTION`, `COLAB HOST`, `STORAGE & ALERTS`, `DIAGNOSTICS & ABOUT`):
  - Appearance: `Theme` (`Dark` / `Light` / `System`), `Navigation bar` (`Docked` / `Floating`), `Dynamic color` toggle (OFF by default).
  - Storage, notifications, battery optimization, keep-alive toggles with `StatusPill` badges.
  - Diagnostics: `Self-test`, `Diagnostics report`, `Disconnect`.
  - **About card:** Prominent `BrandMark` (48 dp), `MotionSalt Upscaler`, version chip (`v1.2.x (build)`), licence line, and sleek row opening **Credits**.

### 8.12 Credits Screen (KZM.FX)
- Hero tribute card with deep sapphire glow, tasteful **metallic crown/sparkle emblem** (custom Compose vector, no emoji), headline **KZM.FX**, model subtitle **Proteus V3 · Kroteus V15.5**, and exact existing `R.string.credits_body` (`"created by KZM.FX"` preserved for `CreditsAndSpeedTest`).
- Three dedicated link cards (`testTag = "credit_$url"` preserved identically on each clickable element, URL rendered cleanly in monospace muted caption):
  - **Telegram** (`https://t.me/kzm_fx_upscaler`)
  - **TikTok** (`https://www.tiktok.com/@kzm.fx`)
  - **Links** (`https://guns.lol/kzm.fx`)
- Clean secondary MOTIONSALT independent app attribution note.

### 8.13 Self-Test Screen
- HeroCard summarizing pass/fail/running counts with `MsRingProgress` or status pill.
- Individual test check rows styled with machined `MsCard` hairline framing, status icon + pill + monospace latency/detail line.

### 8.14 Colab Host Screens (Accounts, Browser Chrome, Minimized)
- **Accounts list:** Sleek profile cards with initial badge in sapphire-silver circle, account label, isolated profile caption, active status pill, and crisp `Open` / `Remove` actions; empty state with custom Compose browser-window illustration.
- **Browser chrome:** Sleek obsidian top toolbar (`48 dp+` touch targets) with subtle hairline bottom border, status pill showing Colab connection state, minimal lock/page badge, reload/minimize/close actions; clean bottom safe-area inset bar.
- **Minimized floating bar / card:** Detached machined pill with sapphire accent border, live breathing dot, compact status label, instant `Resume` button, and `Stop` icon button.
- Zero changes to `ColabHostController`, `ColabProfileEngine`, `ColabKeepAliveLocks`, cookies, or WebView logic.

### 8.15 Session Ended & Disconnected Screens
- Centered `StateBlock` inside a subtle glow `HeroCard` with custom Compose `ConnectionNode` disconnected vector illustration, concise explanation that finished phone results are safe, primary gradient `[Try to reconnect]` with loading spinner, secondary `[Open Colab]` and `[Pair a new session]`.

### 8.16 Notifications
- `SessionService.ACCENT` updated from legacy teal `#1FA39A` → brand cobalt **`#1E6FFF`** (matches metallic **M** logo and light-theme primary).
- Existing crisp monochrome `ic_stat_brand.xml` small icon (24 dp white silhouette) preserved.
- Channels, actions, Android 14+ swipe-repost, and `NotificationModel.from(...)` logic completely untouched.

### 8.17 Docked & Floating Navigation Bar / Rail
- **Docked:** Clean `surfaceContainerLow` bar with `1.dp` top hairline border, crisp rounded cobalt pill indicator (`primaryContainer` / `#143159` dark), active icon `primary` `#70B5FF`, inactive `#9BA8BE`.
- **Floating:** Sleek `64.dp` detached obsidian-glass capsule (`surfaceContainerHigh` + `1.dp` hairline `#9EB8E0` at 16% alpha + subtle `10.dp` shadow), spring-gliding sapphire capsule indicator with `1.10×` icon pop and single-line ellipsised labels (`maxLines = 1`).
- **Medium / Expanded Rail:** Matching vertical docked rail or detached `FloatingNavRail` with identical hairline geometry and smooth gliding indicator.

---

## 9. Verification Matrix (for U2–U7)

- **Automated JVM + Roborazzi (`android-build-release.yml`):**
  - `FoundationScreenshotTest` (v2 palette, typography, components, buttons, cards, progress, skeletons, empty states in dark, light, 200% font)
  - `AllScreensCoverageTest` (every route & state in dark/light, `NavStyle.Floating` & `Docked`)
  - `TabletLayoutTest` (`w840dp-h480dp-mdpi` medium/expanded rail & two-pane layouts)
  - `CreditsAndSpeedTest` (asserts KZM.FX text + all 3 `credit_$url` clickable tags + `SpeedCard` text)
  - `CompareViewTest` (fixed divider, zoom/pan images unchanged)
  - `ConnectionHealthUiTest` (top-right network badge + sheet)
  - `SessionServiceTest`, `ScreensTest`, `NewJobF4Test`, `ConnectScreenF3Test`, `PairingIntegrationTest`, `SessionLogsTest` (50k-line pipeline)
- **Additional checks in U7:** 130% and 200% font scales, narrow phone width (`320 dp`) + large tablet width (`1024 dp`), RTL layout mirror (`layoutDirection = LayoutDirection.Rtl`), reduce motion, and updated `docs/UI_VERIFICATION.md`.
- **Screenshots directory:** `docs/ui/screens/v2/` (before baselines remain intact under `docs/ui/screens/`).

## 10. Shipped U7 Polish Refinements (`e19e03d`)

- **`MsRingProgress` arc brush:** Replaced unrotated `Brush.sweepGradient` with seamless `Brush.linearGradient(ctaGradientStart → ctaGradientEnd)` for brand-primary progress rings and `SolidColor(color)` for semantic rings (`success`, `warning`, `error`), eliminating the 3 o'clock seam and blue-green bleed.
- **`ConnectScreen` vertical density:** Tightened HeroCard/Manual Pairing padding, compact `22 dp` `NumberedStep` variant, and switched the primary `"Open Colab in the app"` icon from padlock to `MsIcons.OpenInNew` so the entire pairing form and `Connect` button sit above the `844 dp` fold (also resolved `PairingIntegrationTest`).
- **`HomeScreen` telemetry & actions:** Switched the 3 telemetry tiles (`GPU`, `VRAM`, `DISK`) to weighted full-width rows (`1f / 1.35f / 1f`) so all 3 fit cleanly at `320 dp`, `390 dp`, and `130%` font scale (horizontal scroll engages only at `fontScale >= 1.4f`). Added `TextDirection.Ltr` on numeric `StatTile` values for proper RTL reading. Removed duplicate empty-state `New job` button when `HeroCard` already presents it. Stacked quick actions into 2+1 rows on narrow (`< 350 dp`) or large font (`>= 1.4f`) screens to prevent mid-word wrapping.
- **Copy fixes:** Shortened `tile_disk` to `"Disk"` and added dedicated `settings_search` (`"Search settings"`) replacing reused `R.string.logs_search` on `SettingsScreen`.
