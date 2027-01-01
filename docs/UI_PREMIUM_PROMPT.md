# MotionSalt Upscaler: PREMIUM UI REFRESH (prompt archive)

> Note: GitHub PAT redacted because this repository is public.

## Scope & Role
- Repo: `motionssalt/MotionSalt-Upscaler` (public)
- Hard rule: no applet work; use repo's prebuilt `host-frontend/index.html` verbatim.
- Visual and interaction refresh only. Behaviour, data, API, tunnel, keep-alive and engine code are out of scope.
- Brand: MOTIONSALT (owner Victor, Nigeria). Model creator: KZM.FX (Proteus V3 / Kroteus V15.5) — links: Telegram `https://t.me/kzm_fx_upscaler`, TikTok `https://www.tiktok.com/@kzm.fx`, links page `https://guns.lol/kzm.fx`.
- Theme direction: derived from the redesigned blue metallic "M" app icon (`branding/icon-main.png`, `docs/ICON.md`), dark default, layered ink surfaces, hairline borders, soft inner highlights, restrained gradients & glow on one hero per screen, confident typography with tabular figures & monospace logs, precise expressive motion respecting reduce motion, custom Compose illustrations for empty states, skeleton loaders, no emoji, no runtime-downloaded fonts/images.

## Queue (U1–U7)
- **U1**: Write `docs/UI_DESIGN_V2.md` (palette with computed AA contrast ratios, gradients/borders/glow, typography, shape, spacing, depth, motion/haptics, components, every screen layout, and "before" notes from `docs/ui/screens/`).
- **U2**: Theme and shared foundation components with `@Preview` and screenshot tests in dark & light.
- **U3**: Splash, onboarding, Connect (with Colab connect card copy-code fallback) and Home (session health hero, network-health indicator top right, one primary action).
- **U4**: Setup (hero + stepper + calm live log teaser), New job (source, preset, settings groups), Preview before/after slider (divider fixed, images zoom/pan), and Jobs list with strong status pills.
- **U5**: Job detail (big percent, fps, ETA, stage speed summary), Logs (pro console, 50k smooth scrolling), Result (direct download + optional temp link), Settings (grouped + searchable), About (version + build info), and Credits (KZM.FX with tappable links).
- **U6**: Colab Host screens (accounts list, browser chrome, minimized state), persistent session & completion notifications (brand small icon & colour), themed monochrome icon surroundings, and medium/expanded tablet layouts.
- **U7**: Critical polish pass across screenshots (130% & 200% font scale, small/large widths, RTL, dark/light, reduce motion), tick `docs/UI_VERIFICATION.md`, run CI & signed release with per-ABI APKs, update `docs/UI_DESIGN_V2.md`.
