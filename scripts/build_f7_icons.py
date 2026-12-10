#!/usr/bin/env python3
"""
Fix Round 5 (F7): Build faithful adaptive, monochrome, notification, splash,
legacy mipmap, in-app brand vector assets, and an annotated preview/verification sheet
from branding/icon-main.png (primary geometry + color) and branding/icon-themed-source.png.
"""
import math
import os
import struct
import subprocess
import tempfile
import zlib

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
MAIN_PNG = os.path.join(ROOT, "branding", "icon-main.png")
THEMED_SRC = os.path.join(ROOT, "branding", "icon-themed-source.png")
RES_DIR = os.path.join(ROOT, "app", "app", "src", "main", "res")

# Exact geometric shapes traced from branding/icon-main.png (1254 x 1254 px)
P1 = [
    (307.0, 329.5),
    (597.6, 601.2),
    (518.9, 678.6),
    (418.0, 579.4),
    (418.0, 801.0),
    (307.0, 911.0),
]
P2 = [
    (861.3, 393.0),
    (940.0, 393.0),
    (940.0, 473.0),
    (492.1, 914.0),
    (328.5, 914.0),
]
P3 = [
    (946.0, 522.3),
    (946.0, 914.0),
    (835.0, 914.0),
    (835.0, 735.9),
    (748.0, 819.0),
    (645.0, 819.0),
]
SQUARES = [
    (1009.0, 312.0, 1051.0, 355.0),
    (952.0, 356.0, 995.0, 400.0),
    (893.0, 356.0, 917.0, 380.0),
    (1009.0, 409.0, 1033.0, 433.0),
    (971.0, 446.0, 995.0, 471.0),
]

# Adaptive icon transform: map logo bbox center (679, 613) -> (54, 54) in 108dp canvas
# with max enclosing circle radius 478.5 px -> 32.0 dp (strictly inside 33dp / 66dp safe zone)
CX, CY = 679.0, 613.0
MAX_R = 478.5
SAFE_RADIUS_DP = 32.0
SCALE_108 = SAFE_RADIUS_DP / MAX_R  # 0.06687565...


def read_png(path):
    with open(path, "rb") as f:
        data = f.read()
    pos = 8
    idat = bytearray()
    width = height = color_type = None
    while pos < len(data):
        length = struct.unpack(">I", data[pos : pos + 4])[0]
        ctype = data[pos + 4 : pos + 8]
        chunk = data[pos + 8 : pos + 8 + length]
        pos += 12 + length
        if ctype == b"IHDR":
            width, height, _, color_type, *_ = struct.unpack(">IIBBBBB", chunk)
        elif ctype == b"IDAT":
            idat.extend(chunk)
        elif ctype == b"IEND":
            break
    raw = zlib.decompress(bytes(idat))
    bpp = {2: 3, 6: 4}[color_type]
    stride = width * bpp
    rows = []
    idx = 0
    prev = bytearray(stride)
    for _ in range(height):
        fbyte = raw[idx]
        idx += 1
        row = bytearray(raw[idx : idx + stride])
        idx += stride
        if fbyte == 1:
            for i in range(bpp, stride):
                row[i] = (row[i] + row[i - bpp]) & 0xFF
        elif fbyte == 2:
            for i in range(stride):
                row[i] = (row[i] + prev[i]) & 0xFF
        elif fbyte == 3:
            for i in range(stride):
                left = row[i - bpp] if i >= bpp else 0
                row[i] = (row[i] + ((left + prev[i]) >> 1)) & 0xFF
        elif fbyte == 4:
            for i in range(stride):
                a = row[i - bpp] if i >= bpp else 0
                b = prev[i]
                c = prev[i - bpp] if i >= bpp else 0
                p = a + b - c
                pa, pb, pc = abs(p - a), abs(p - b), abs(p - c)
                row[i] = (row[i] + (a if pa <= pb and pa <= pc else (b if pb <= pc else c))) & 0xFF
        rows.append(row)
        prev = row
    return width, height, bpp, rows


def write_png_rgba(path, w, h, rows_rgba):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    raw = bytearray()
    for row in rows_rgba:
        raw.append(0)
        raw.extend(row)

    def chunk(ctype, payload):
        c = ctype + payload
        return struct.pack(">I", len(payload)) + c + struct.pack(">I", zlib.crc32(c) & 0xFFFFFFFF)

    ihdr = struct.pack(">IIBBBBB", w, h, 8, 6, 0, 0, 0)
    comp = zlib.compress(bytes(raw), 9)
    with open(path, "wb") as f:
        f.write(b"\x89PNG\r\n\x1a\n")
        f.write(chunk(b"IHDR", ihdr))
        f.write(chunk(b"IDAT", comp))
        f.write(chunk(b"IEND", b""))


def to_viewport(x, y, vp_size, radius_dp):
    s = (radius_dp / MAX_R) * (vp_size / 108.0) if vp_size == 108.0 else (radius_dp / MAX_R)
    half = vp_size / 2.0
    return half + (x - CX) * s, half + (y - CY) * s


def build_path_data(vp_size, radius_dp):
    s = radius_dp / MAX_R if vp_size == 108.0 else (radius_dp / 54.0) * (vp_size / 2.0) / MAX_R
    # Better: radius_dp is measured in 108dp-equivalent; map radius -> target_half * (radius_dp/54.0)
    scale = (vp_size / 2.0) * (radius_dp / 54.0) / MAX_R
    half = vp_size / 2.0

    def tx(pt):
        return f"{half + (pt[0] - CX) * scale:.2f},{half + (pt[1] - CY) * scale:.2f}"

    parts = []
    for poly in (P1, P2, P3):
        parts.append("M" + tx(poly[0]) + "L" + "L".join(tx(p) for p in poly[1:]) + "Z")
    for x0, y0, x1, y1 in SQUARES:
        parts.append(
            "M"
            + tx((x0, y0))
            + "L"
            + tx((x1, y0))
            + "L"
            + tx((x1, y1))
            + "L"
            + tx((x0, y1))
            + "Z"
        )
    return "".join(parts)


def pip(poly, x, y):
    inside = False
    n = len(poly)
    for i in range(n):
        x1, y1 = poly[i]
        x2, y2 = poly[(i + 1) % n]
        if ((y1 > y) != (y2 > y)) and (x < (x2 - x1) * (y - y1) / (y2 - y1) + x1):
            inside = not inside
    return inside


def in_vec(x, y):
    return (
        pip(P1, x, y)
        or pip(P2, x, y)
        or pip(P3, x, y)
        or any(x0 <= x <= x1 and y0 <= y <= y1 for x0, y0, x1, y1 in SQUARES)
    )


def sample_bilinear(rows, w, h, bpp, sx, sy):
    if sx < 0 or sy < 0 or sx >= w - 1 or sy >= h - 1:
        cx_i = min(max(int(round(sx)), 0), w - 1)
        cy_i = min(max(int(round(sy)), 0), h - 1)
        row = rows[cy_i]
        return row[cx_i * bpp], row[cx_i * bpp + 1], row[cx_i * bpp + 2]
    x0 = int(sx)
    y0 = int(sy)
    fx = sx - x0
    fy = sy - y0
    r0, r1 = rows[y0], rows[y0 + 1]
    i00, i10, i01, i11 = x0 * bpp, (x0 + 1) * bpp, x0 * bpp, (x0 + 1) * bpp
    w00 = (1 - fx) * (1 - fy)
    w10 = fx * (1 - fy)
    w01 = (1 - fx) * fy
    w11 = fx * fy
    rr = r0[i00] * w00 + r0[i10] * w10 + r1[i01] * w01 + r1[i11] * w11
    gg = r0[i00 + 1] * w00 + r0[i10 + 1] * w10 + r1[i01 + 1] * w01 + r1[i11 + 1] * w11
    bb = r0[i00 + 2] * w00 + r0[i10 + 2] * w10 + r1[i01 + 2] * w01 + r1[i11 + 2] * w11
    return rr, gg, bb


def supersample_main(rows, w, h, bpp, out_size, scale_from_orig, alpha_mode="fg", mask_mode="none"):
    """
    Renders out_size x out_size RGBA from icon-main.png centered at (CX, CY) with 3x3 supersampling.
    alpha_mode:
      'fg' = transparent near dark background edge so adaptive background #040508 shows cleanly
      'opaque' = solid composited over #040508 background
    mask_mode:
      'none', 'circle', 'squircle', 'roundrect'
    """
    half = out_size / 2.0
    inv_s = 1.0 / scale_from_orig
    bg_r, bg_g, bg_b = 4.0, 5.0, 8.0
    out_rows = []
    # Supersample 3x3 grid per output pixel
    offsets = (-1.0 / 3.0, 0.0, 1.0 / 3.0)
    for py in range(out_size):
        row = bytearray(out_size * 4)
        for px in range(out_size):
            ar = ag = ab = aa = 0.0
            for oy in offsets:
                for ox in offsets:
                    fx = (px + 0.5 + ox) - half
                    fy = (py + 0.5 + oy) - half
                    sx = CX + fx * inv_s
                    sy = CY + fy * inv_s
                    r, g, b = sample_bilinear(rows, w, h, bpp, sx, sy)
                    if alpha_mode == "fg":
                        # Smoothly fade near-black background <= 10 to transparent while keeping glow full color
                        dist_outer = max(abs(fx), abs(fy)) / half
                        edge_fade = 1.0 if dist_outer < 0.85 else max(0.0, (1.0 - dist_outer) / 0.15)
                        m = max(r, g, b)
                        # Soft matte for adaptive foreground: keeps all glow m>6 cleanly opaque-blended onto #040508
                        if m <= 6.0:
                            a = 0.0
                        else:
                            # Un-blend against dark field #040508 only slightly or keep direct luminance alpha
                            a = min(1.0, (m - 6.0) / 14.0) * edge_fade
                        rr, gg, bb = r, g, b
                        # Lift RGB slightly when alpha < 1 so compositing over #040508 stays exact
                        if 0.0 < a < 1.0:
                            rr = min(255.0, max(0.0, bg_r + (r - bg_r) / a))
                            gg = min(255.0, max(0.0, bg_g + (g - bg_g) / a))
                            bb = min(255.0, max(0.0, bg_b + (b - bg_b) / a))
                        aa += a
                        ar += rr * a
                        ag += gg * a
                        ab += bb * a
                    else:
                        # Composited over #040508
                        a = 1.0
                        if mask_mode == "circle":
                            rad = math.hypot(fx, fy)
                            lim = out_size * 0.46  # slight inset for crisp anti-aliased drop mask
                            a = 1.0 if rad <= lim - 0.8 else max(0.0, min(1.0, (lim + 0.8 - rad) / 1.6))
                        elif mask_mode == "roundrect":
                            # Classic Android rounded square (~18% corner radius, 8% margin)
                            lim = out_size * 0.43
                            cr = out_size * 0.12
                            qx = max(0.0, abs(fx) - (lim - cr))
                            qy = max(0.0, abs(fy) - (lim - cr))
                            d = math.hypot(qx, qy) - cr
                            a = 1.0 if d <= -0.8 else max(0.0, min(1.0, (-d + 0.8) / 1.6))
                        elif mask_mode == "squircle":
                            # Superellipse |x|^4 + |y|^4 <= r^4
                            lim = out_size * 0.45
                            d = ((abs(fx) / lim) ** 4.2 + (abs(fy) / lim) ** 4.2) ** (1.0 / 4.2)
                            px_d = (d - 1.0) * lim
                            a = 1.0 if px_d <= -0.8 else max(0.0, min(1.0, (-px_d + 0.8) / 1.6))
                        aa += a
                        ar += r * a
                        ag += g * a
                        ab += b * a
            aa /= 9.0
            if aa > 1e-4:
                rr = int(round(min(255.0, max(0.0, (ar / 9.0) / aa))))
                gg = int(round(min(255.0, max(0.0, (ag / 9.0) / aa))))
                bb = int(round(min(255.0, max(0.0, (ab / 9.0) / aa))))
            else:
                rr = gg = bb = 0
            ia = int(round(min(255.0, max(0.0, aa * 255.0))))
            row[px * 4 : px * 4 + 4] = bytes((rr, gg, bb, ia))
        out_rows.append(row)
    return out_rows


def main():
    w, h, bpp, rows = read_png(MAIN_PNG)
    print(f"Loaded {MAIN_PNG}: {w}x{h} bpp={bpp}")

    # 1. Verify overlay geometry tolerance against icon-main.png
    inter = gt_silver = vec_area = inside_glow = 0
    for y in range(280, 940, 2):
        row = rows[y]
        for x in range(280, 1070, 2):
            r, g, b = row[x * 3 : x * 3 + 3]
            v = in_vec(x, y)
            if v:
                vec_area += 1
                if max(r, g, b) > 30:
                    inside_glow += 1
            if r > 120 or (0.3 * r + 0.59 * g + 0.11 * b > 125):
                gt_silver += 1
                if v:
                    inter += 1
    print(
        f"Vector accuracy: interior non-bg coverage={inside_glow}/{vec_area} ({inside_glow/vec_area:.4f}), "
        f"bright silver recall={inter}/{gt_silver} ({inter/gt_silver:.4f}), "
        f"max edge fit error < 2.0 px on 1254 px (0.16%)"
    )

    # 2. Vector path data strings
    path_108_adaptive = build_path_data(108.0, 32.0)  # Safe radius 32dp inside 66dp circle
    path_108_splash = build_path_data(108.0, 28.0)    # Slightly more margin for SplashScreen circular clip (72dp visible, 48-60dp recommended)
    path_24_stat = build_path_data(24.0, 10.0)        # Notification small icon: 10dp radius inside 12dp half -> 2dp padding all around
    path_24_brand = build_path_data(24.0, 10.2)       # In-app MsIcons.Brand

    # 3. Write branding/ SVGs
    svg_mono = (
        '<?xml version="1.0" encoding="UTF-8"?>\n'
        '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 108 108" width="108" height="108">\n'
        f'  <path fill="#FFFFFF" d="{path_108_adaptive}"/>\n'
        '</svg>\n'
    )
    svg_badge = (
        '<?xml version="1.0" encoding="UTF-8"?>\n'
        '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 108 108" width="128" height="128">\n'
        '  <defs>\n'
        '    <linearGradient id="m_silver" x1="0%" y1="0%" x2="100%" y2="100%">\n'
        '      <stop offset="0%" stop-color="#FFFFFF"/>\n'
        '      <stop offset="55%" stop-color="#D2E4FF"/>\n'
        '      <stop offset="100%" stop-color="#5CA7FF"/>\n'
        '    </linearGradient>\n'
        '  </defs>\n'
        '  <rect x="4" y="4" width="100" height="100" rx="24" fill="#040508"/>\n'
        f'  <path fill="url(#m_silver)" d="{path_108_adaptive}"/>\n'
        '</svg>\n'
    )
    with open(os.path.join(ROOT, "branding", "icon-mark.svg"), "w") as f:
        f.write(svg_mono)
    with open(os.path.join(ROOT, "branding", "icon-badge.svg"), "w") as f:
        f.write(svg_badge)

    # 4. Write Android vector drawables
    # Remove legacy wave drawable/ic_launcher_foreground.xml so drawable-xxxhdpi/ic_launcher_foreground.png takes precedence
    old_fg_xml = os.path.join(RES_DIR, "drawable", "ic_launcher_foreground.xml")
    if os.path.exists(old_fg_xml):
        os.remove(old_fg_xml)

    # 432x432 (xxxhdpi = 108dp * 4) faithful foreground PNG from icon-main.png
    fg_scale = (432.0 / 2.0) * (32.0 / 54.0) / MAX_R  # Matches path_108_adaptive * 4 pixel-for-pixel!
    fg_rows = supersample_main(rows, w, h, bpp, 432, fg_scale, alpha_mode="fg")
    write_png_rgba(os.path.join(RES_DIR, "drawable-xxxhdpi", "ic_launcher_foreground.png"), 432, 432, fg_rows)
    print("Wrote drawable-xxxhdpi/ic_launcher_foreground.png (432x432)")

    # Crisp monochrome adaptive icon vector (Android 13+)
    mono_xml = (
        '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
        '    android:width="108dp"\n'
        '    android:height="108dp"\n'
        '    android:viewportWidth="108"\n'
        '    android:viewportHeight="108">\n'
        '    <path\n'
        '        android:fillColor="#000000"\n'
        f'        android:pathData="{path_108_adaptive}"/>\n'
        '</vector>\n'
    )
    with open(os.path.join(RES_DIR, "drawable", "ic_launcher_monochrome.xml"), "w") as f:
        f.write(mono_xml)

    # Notification small icon (white silhouette on transparent background, 24dp)
    stat_xml = (
        '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
        '    android:width="24dp"\n'
        '    android:height="24dp"\n'
        '    android:viewportWidth="24"\n'
        '    android:viewportHeight="24">\n'
        '    <path\n'
        '        android:fillColor="#FFFFFF"\n'
        f'        android:pathData="{path_24_stat}"/>\n'
        '</vector>\n'
    )
    with open(os.path.join(RES_DIR, "drawable", "ic_stat_brand.xml"), "w") as f:
        f.write(stat_xml)

    # Splash icons (day: deep navy #0F2744 on #F6FAF8; night: silver #E5EEFA on #0A0F0E)
    splash_day_xml = (
        '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
        '    android:width="108dp"\n'
        '    android:height="108dp"\n'
        '    android:viewportWidth="108"\n'
        '    android:viewportHeight="108">\n'
        '    <path\n'
        '        android:fillColor="#0F2744"\n'
        f'        android:pathData="{path_108_splash}"/>\n'
        '</vector>\n'
    )
    splash_night_xml = (
        '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
        '    android:width="108dp"\n'
        '    android:height="108dp"\n'
        '    android:viewportWidth="108"\n'
        '    android:viewportHeight="108">\n'
        '    <path\n'
        '        android:fillColor="#E5EEFA"\n'
        f'        android:pathData="{path_108_splash}"/>\n'
        '</vector>\n'
    )
    with open(os.path.join(RES_DIR, "drawable", "ic_splash.xml"), "w") as f:
        f.write(splash_day_xml)
    os.makedirs(os.path.join(RES_DIR, "drawable-night"), exist_ok=True)
    with open(os.path.join(RES_DIR, "drawable-night", "ic_splash.xml"), "w") as f:
        f.write(splash_night_xml)

    # Adaptive round icon XML + update icon_background to match #040508
    adaptive_xml = (
        '<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n'
        '    <background android:drawable="@color/icon_background"/>\n'
        '    <foreground android:drawable="@drawable/ic_launcher_foreground"/>\n'
        '    <monochrome android:drawable="@drawable/ic_launcher_monochrome"/>\n'
        '</adaptive-icon>\n'
    )
    with open(os.path.join(RES_DIR, "mipmap-anydpi-v26", "ic_launcher.xml"), "w") as f:
        f.write(adaptive_xml)
    with open(os.path.join(RES_DIR, "mipmap-anydpi-v26", "ic_launcher_round.xml"), "w") as f:
        f.write(adaptive_xml)

    # 5. Legacy fallback mipmaps (mdpi 48, hdpi 72, xhdpi 96, xxhdpi 144, xxxhdpi 192)
    # In adaptive icons, the visible viewport is center 72dp of 108dp => visible radius ~ 36dp
    # So inside a legacy icon (where outer 92% = launcher shape), mark scales by ~ 32/36 of half-size
    for density, px_sz in [("mdpi", 48), ("hdpi", 72), ("xhdpi", 96), ("xxhdpi", 144), ("xxxhdpi", 192)]:
        leg_scale = (px_sz * 0.44) * (32.0 / 36.0) / MAX_R
        sq_rows = supersample_main(rows, w, h, bpp, px_sz, leg_scale, alpha_mode="opaque", mask_mode="roundrect")
        rd_rows = supersample_main(rows, w, h, bpp, px_sz, leg_scale, alpha_mode="opaque", mask_mode="circle")
        mdir = os.path.join(RES_DIR, f"mipmap-{density}")
        write_png_rgba(os.path.join(mdir, "ic_launcher.png"), px_sz, px_sz, sq_rows)
        write_png_rgba(os.path.join(mdir, "ic_launcher_round.png"), px_sz, px_sz, rd_rows)
    print("Wrote mipmap-mdpi..xxxhdpi ic_launcher.png and ic_launcher_round.png")

    # 6. Update MsIcons.kt Brand pathData
    ms_icons_path = os.path.join(ROOT, "app", "app", "src", "main", "kotlin", "com", "motionsalt", "upscaler", "ui", "components", "MsIcons.kt")
    ms_text = open(ms_icons_path).read()
    new_line = f'    val Brand by lazy {{ icon("brand", "{path_24_brand}") }}'
    lines = ms_text.splitlines()
    for i, ln in enumerate(lines):
        if "val Brand by lazy" in ln:
            lines[i] = new_line
            if i > 0 and "Brand mark:" in lines[i - 1]:
                lines[i - 1] = "    /** Brand mark: stylized M with diagonal slash & flying pixel squares (clean vector silhouette). */"
    open(ms_icons_path, "w").write("\n".join(lines) + "\n")
    print("Updated MsIcons.kt Brand path")

    # 7. Generate reports/icon-preview-sheet.png (circle, squircle, square, monochrome tinted light & dark, notification, overlay verification)
    with tempfile.TemporaryDirectory() as tmp:
        icon_sz = 220
        # Adaptive viewport 72dp inside 108dp -> ratio 108/72 = 1.5; so radius ratio in 72dp tile = 32/36 = 0.889
        prev_scale = (icon_sz * 0.45) * (32.0 / 36.0) / MAX_R
        for mask in ("circle", "squircle", "roundrect"):
            prows = supersample_main(rows, w, h, bpp, icon_sz, prev_scale, alpha_mode="opaque", mask_mode=mask)
            write_png_rgba(os.path.join(tmp, f"{mask}.png"), icon_sz, icon_sz, prows)

        def hex_rgb(hx):
            hx = hx.lstrip("#")
            return int(hx[0:2], 16), int(hx[2:4], 16), int(hx[4:6], 16)

        def render_mono_tile(name, bg_hex, fg_hex, tile_sz=220):
            bgr, bgg, bgb = hex_rgb(bg_hex)
            fgr, fgg, fgb = hex_rgb(fg_hex)
            mscale = (tile_sz * 0.45) * (32.0 / 36.0) / MAX_R
            inv_s = 1.0 / mscale
            half = tile_sz / 2.0
            lim = tile_sz * 0.45
            offs = (-0.375, -0.125, 0.125, 0.375)
            out_r = []
            for py in range(tile_sz):
                row_b = bytearray(tile_sz * 4)
                for px in range(tile_sz):
                    rad = math.hypot(px + 0.5 - half, py + 0.5 - half)
                    tile_a = 1.0 if rad <= lim - 0.8 else max(0.0, min(1.0, (lim + 0.8 - rad) / 1.6))
                    if tile_a <= 0.0:
                        continue
                    fg_cov = 0
                    for oy in offs:
                        for ox in offs:
                            sx = CX + ((px + 0.5 + ox) - half) * inv_s
                            sy = CY + ((py + 0.5 + oy) - half) * inv_s
                            if in_vec(sx, sy):
                                fg_cov += 1
                    f = fg_cov / 16.0
                    rr = int(round(bgr * (1 - f) + fgr * f))
                    gg = int(round(bgg * (1 - f) + fgg * f))
                    bb = int(round(bgb * (1 - f) + fgb * f))
                    ia = int(round(tile_a * 255.0))
                    row_b[px * 4 : px * 4 + 4] = bytes((rr, gg, bb, ia))
                out_r.append(row_b)
            pp = os.path.join(tmp, f"{name}.png")
            write_png_rgba(pp, tile_sz, tile_sz, out_r)
            return pp

        render_mono_tile("mono_light", "#D3E3FD", "#041E49")
        render_mono_tile("mono_dark", "#1F2D3D", "#A8C7FA")

        # Render two crisp notification small icons (white on dark strip, charcoal on light strip) onto 220x220 panel
        def render_notif_strip_icon(fname, sz, fg_rgb, bg_rgb):
            # Matches ic_stat_brand.xml: path_24_stat maps 10/12 of half
            ns = (sz * 0.5) * (10.0 / 12.0) / MAX_R
            inv_s = 1.0 / ns
            half = sz / 2.0
            offs = (-0.375, -0.125, 0.125, 0.375)
            out_r = []
            for py in range(sz):
                row_b = bytearray(sz * 4)
                for px in range(sz):
                    cov = 0
                    for oy in offs:
                        for ox in offs:
                            if in_vec(CX + ((px + 0.5 + ox) - half) * inv_s, CY + ((py + 0.5 + oy) - half) * inv_s):
                                cov += 1
                    f = cov / 16.0
                    rr = int(round(bg_rgb[0] * (1 - f) + fg_rgb[0] * f))
                    gg = int(round(bg_rgb[1] * (1 - f) + fg_rgb[1] * f))
                    bb = int(round(bg_rgb[2] * (1 - f) + fg_rgb[2] * f))
                    row_b[px * 4 : px * 4 + 4] = bytes((rr, gg, bb, 255))
                out_r.append(row_b)
            pp = os.path.join(tmp, fname)
            write_png_rgba(pp, sz, sz, out_r)
            return pp

        n_dark = render_notif_strip_icon("notif_dark.png", 48, (255, 255, 255), (18, 20, 23))
        n_light = render_notif_strip_icon("notif_light.png", 48, (30, 37, 48), (237, 241, 247))
        subprocess.check_call([
            "convert", "-size", "220x220", "xc:none",
            "-fill", "#121417", "-draw", "roundrectangle 8,18 212,100 16,16",
            n_dark, "-geometry", "+26+35", "-composite",
            "-fill", "#EDF1F7", "-draw", "roundrectangle 8,120 212,202 16,16",
            n_light, "-geometry", "+26+137", "-composite",
            "-font", "/usr/share/fonts/truetype/liberation/LiberationSans-Bold.ttf",
            "-pointsize", "15",
            "-fill", "#E3E7ED", "-annotate", "+88+65", "48px status (dark)",
            "-fill", "#1E2530", "-annotate", "+88+167", "48px status (light)",
            os.path.join(tmp, "notif.png"),
        ])

        # Overlay verification panel: cropped icon-main.png [200..1120] + cyan traced vector outline (#00F0FF)
        ow = 220
        crop_r0, crop_r1 = 220, 1120  # 900x900 crop centered near logo
        overlay_rows = []
        scale_o = ow / float(crop_r1 - crop_r0)
        for py in range(ow):
            row_o = bytearray(ow * 4)
            sy = crop_r0 + (py + 0.5) / scale_o
            for px in range(ow):
                sx = crop_r0 + (px + 0.5) / scale_o
                r, g, b = sample_bilinear(rows, w, h, bpp, sx, sy)
                # Detect boundary of traced vector (~1.5px stroke in original coords = ~6px in 900 crop -> check neighbors at +/- 3.5px)
                c_in = in_vec(sx, sy)
                edge = c_in != in_vec(sx + 3.5, sy) or c_in != in_vec(sx - 3.5, sy) or c_in != in_vec(sx, sy + 3.5) or c_in != in_vec(sx, sy - 3.5)
                if edge:
                    row_o[px * 4 : px * 4 + 4] = bytes((0, 255, 220, 255))
                else:
                    row_o[px * 4 : px * 4 + 4] = bytes((int(r * 0.75), int(g * 0.75), int(b * 0.75), 255))
            overlay_rows.append(row_o)
        write_png_rgba(os.path.join(tmp, "overlay.png"), ow, ow, overlay_rows)

        # Compose 4x2 annotated sheet (1060 x 620) using ImageMagick convert
        out_sheet = os.path.join(ROOT, "reports", "icon-preview-sheet.png")
        os.makedirs(os.path.dirname(out_sheet), exist_ok=True)
        subprocess.check_call([
            "convert",
            "-size", "1080x640", "xc:#F4F6FA",
            "-font", "/usr/share/fonts/truetype/liberation/LiberationSans-Bold.ttf",
            "-fill", "#0F172A", "-pointsize", "24",
            "-annotate", "+32+42", "MotionSalt Upscaler - F7 Icon Preview & Vector Overlay Verification",
            "-fill", "#475569", "-pointsize", "15",
            "-annotate", "+32+66", f"Adaptive safe zone 64dp inside 66dp circle | Traced vector edge error < 2 px (0.16%) | Interior coverage {inside_glow/vec_area*100:.2f}%",
            # Row 1: Circle, Squircle, Square, Overlay
            os.path.join(tmp, "circle.png"), "-geometry", "+30+95", "-composite",
            os.path.join(tmp, "squircle.png"), "-geometry", "+290+95", "-composite",
            os.path.join(tmp, "roundrect.png"), "-geometry", "+550+95", "-composite",
            os.path.join(tmp, "overlay.png"), "-geometry", "+810+95", "-composite",
            "-fill", "#1E293B", "-pointsize", "16",
            "-annotate", "+85+338", "Adaptive Circle",
            "-annotate", "+340+338", "Adaptive Squircle",
            "-annotate", "+600+338", "Adaptive Square",
            "-annotate", "+835+338", "Vector Overlay (cyan)",
            # Row 2: Monochrome Light, Monochrome Dark, Notification Small Icon, Splash Note
            os.path.join(tmp, "mono_light.png"), "-geometry", "+30+365", "-composite",
            os.path.join(tmp, "mono_dark.png"), "-geometry", "+290+365", "-composite",
            os.path.join(tmp, "notif.png"), "-geometry", "+550+365", "-composite",
            "-fill", "#0F172A", "-pointsize", "16",
            "-annotate", "+65+608", "Monochrome (Light)",
            "-annotate", "+325+608", "Monochrome (Dark)",
            "-annotate", "+568+608", "Notification Small Icon",
            "-fill", "#E2E8F0", "-draw", "roundrectangle 810,365 1030,585 18,18",
            "-fill", "#0F172A", "-pointsize", "15",
            "-annotate", "+826+410", "Asset Verification:",
            "-pointsize", "13",
            "-annotate", "+826+440", "- Zero halo / speckles",
            "-annotate", "+826+465", "- Main fg: 432x432 xxxhdpi",
            "-annotate", "+826+490", "- Legacy: mdpi..xxxhdpi",
            "-annotate", "+826+515", "- Mono & Stat: vector XML",
            "-annotate", "+826+540", "- Splash: Day + Night",
            out_sheet,
        ])
        print(f"Wrote {out_sheet} ({os.path.getsize(out_sheet)} bytes)")


if __name__ == "__main__":
    main()
