# App Icon Production & Verification Note (F7)

## Sources & Cleanup
- **Primary artwork:** `branding/icon-main.png` (1254 × 1254 RGB). Metallic silver stylized **M** (left wedge, central `/` slash, right hooked leg) with blue diagonal glow and five pixel squares breaking off the top-right corner on a near-black (`#040508`) field.
- **Themed source:** `branding/icon-themed-source.png` (1254 × 1254 RGBA) was **not** used directly because its semi-transparent alpha halo/burn and pixelated edges around the rounded frame corrupt Android's monochrome tint mask.
- **Clean vector extraction:** All eight constituent geometric primitives (`P1`, `P2`, `P3`, `S1`–`S5`) were traced via edge-gradient line fitting directly from `branding/icon-main.png`, stored as single-path SVG sources (`branding/icon-mark.svg`, `branding/icon-badge.svg`) generated deterministically by `scripts/build_f7_icons.py`.

## Geometry Verification
- Interior non-background coverage inside `branding/icon-main.png`: **99.95%** (`52,737 / 52,761` sampled points inside the traced polygons).
- Bright metallic silver recall: **97.55%**.
- Maximum linear edge fit residual across the straight edges of the **M**: **< 2.0 px on 1254 px (0.16%)**.
- Adaptive icon placement maps the logo bounding circle (`R = 478.5 px` centered at `(679, 613)`) to `r = 32.0 dp` centered at `(54, 54)` in the `108 × 108 dp` layer — **100% inside Android's `66 dp` safe zone**, aligned **0 px offset** between `ic_launcher_foreground.png` (`432 × 432` `drawable-xxxhdpi`) and `ic_launcher_monochrome.xml` (`108 × 108 dp` vector).

## Asset Inventory
- Adaptive launcher & round icon: `mipmap-anydpi-v26/ic_launcher.xml`, `mipmap-anydpi-v26/ic_launcher_round.xml`
- Background & foreground: `@color/icon_background` (`#040508`), `drawable-xxxhdpi/ic_launcher_foreground.png` (`432 × 432` RGBA), `drawable/ic_launcher_monochrome.xml`
- Legacy fallback mipmaps (`mdpi` 48px through `xxxhdpi` 192px): `mipmap-*/ic_launcher.png` & `ic_launcher_round.png`
- Notification small icon: `drawable/ic_stat_brand.xml` (`24 × 24 dp`, `#FFFFFF` silhouette with `2 dp` padding)
- Splash screen: `drawable/ic_splash.xml` (`#0F2744` on `#F6FAF8`) and `drawable-night/ic_splash.xml` (`#E5EEFA` on `#0A0F0E`)
- In-app brand mark & README: `MsIcons.Brand` (`MsIcons.kt`), `branding/icon-badge.svg` in `README.md`
- Rendered verification sheet: `reports/icon-preview-sheet.png` (adaptive circle, squircle, square, cyan vector overlay, light/dark monochrome tints, notification strip)
