"""SINGLE source of truth for every upscaler setting.

Exposed through GET /api/v1/capabilities; the Android app builds its settings screen from it.
To add a setting, add ONE Control here (and handle it in the engine kwargs mapping).
"""

SLIDER_KEYS = ["anti_alias_deblur", "reduce_noise", "recover_details", "dehalo",
               "sharpen", "revert_compression", "recover_original"]

PRESET_NAMES = ["Custom", "V1 Anime 1 Pass", "V2 Anime 2 Pass", "V3 Anime High Quality 2 Pass"]

# Must equal MotionSaltUpscaler.QUALITY_PRESETS in proteus_core.py (a test parses that file and compares).
PRESETS = {
    "V1 Anime 1 Pass": {
        "scale": 2, "passes": 1,
        "pass1": {"anti_alias_deblur": 100, "reduce_noise": 100, "recover_details": 100,
                  "dehalo": 50, "sharpen": 35, "revert_compression": 100, "recover_original": 0},
        "pass2": None},
    "V2 Anime 2 Pass": {
        "scale": 2, "passes": 2,
        "pass1": {"anti_alias_deblur": -50, "reduce_noise": 100, "recover_details": 79,
                  "dehalo": 65, "sharpen": 5, "revert_compression": 100, "recover_original": 0},
        "pass2": {"anti_alias_deblur": 80, "reduce_noise": 100, "recover_details": 87,
                  "dehalo": 70, "sharpen": 20, "revert_compression": 100, "recover_original": 0}},
    "V3 Anime High Quality 2 Pass": {
        "scale": 2, "passes": 2,
        "pass1": {"anti_alias_deblur": 100, "reduce_noise": 100, "recover_details": 100,
                  "dehalo": 45, "sharpen": 20, "revert_compression": 100, "recover_original": 0},
        "pass2": {"anti_alias_deblur": 100, "reduce_noise": 100, "recover_details": 100,
                  "dehalo": 50, "sharpen": 23, "revert_compression": 100, "recover_original": 0}},
}

GROUPS = [
    {"id": "main", "title": "Main"},
    {"id": "pass1", "title": "Enhancement sliders"},
    {"id": "pass2", "title": "Pass 2 sliders"},
    {"id": "output", "title": "Resolution and output"},
]

_CUSTOM = {"key": "quality_preset", "equals": "Custom"}
_MULTI = {"all": [_CUSTOM, {"key": "multipass", "equals": True}]}

_SLIDER_DEFS = [
    ("anti_alias_deblur", "Anti-Alias & Deblur", -100, 100, 50),
    ("reduce_noise", "Reduce Noise", 0, 100, 17),
    ("recover_details", "Recover Details", 0, 100, 100),
    ("dehalo", "Dehalo", 0, 100, 10),
    ("sharpen", "Sharpen", 0, 100, 20),
    ("revert_compression", "Revert Compression", 0, 100, 100),
    ("recover_original", "Recover Original Details", 0, 100, 0),
]


def _controls():
    c = [
        {"key": "scale", "type": "choice", "label": "Scale", "group": "main", "default": "2x",
         "options": ["2x", "1x"], "applies_to": "both", "preview": "yes",
         "help": "Built-in presets always use 2x."},
        {"key": "quality_preset", "type": "choice", "label": "Quality preset", "group": "main",
         "default": "Custom", "options": PRESET_NAMES, "applies_to": "both", "preview": "yes",
         "help": "Built-in presets override the sliders. Choose Custom to use your own."},
        {"key": "speed_up", "type": "choice", "label": "Speed (ON = FP16 fast, OFF = FP32 max precision)",
         "group": "main", "default": "ON", "options": ["ON", "OFF"], "applies_to": "both", "preview": "yes"},
    ]
    for key, label, lo, hi, dflt in _SLIDER_DEFS:
        c.append({"key": key, "type": "slider", "label": label, "group": "pass1", "default": dflt,
                  "min": lo, "max": hi, "step": 1, "applies_to": "both", "preview": "yes",
                  "enabled_when": _CUSTOM})
        if key == "recover_original":
            c[-1]["help"] = "0 is fastest. Higher values restore more source detail but cost speed."
    c.append({"key": "multipass", "type": "toggle", "label": "Multipass (2 passes)", "group": "pass1",
              "default": False, "applies_to": "both", "preview": "yes", "visible_when": _CUSTOM,
              "help": "Pass 1 writes an FFV1 16-bit lossless intermediate, pass 2 encodes the final output. "
                      "Ignored when a built-in preset is selected."})
    for key, label, lo, hi, dflt in _SLIDER_DEFS:
        c.append({"key": "p2_" + key, "type": "slider", "label": "Pass 2 - " + label, "group": "pass2",
                  "default": dflt, "min": lo, "max": hi, "step": 1, "applies_to": "both", "preview": "yes",
                  "visible_when": _MULTI,
                  "help": "Leave as-is to reuse the pass 1 values."})
    c += [
        {"key": "input_video_resolution", "type": "choice", "label": "Input video resolution (pre-resize)",
         "group": "output", "default": "1080p", "options": ["1080p", "1440p", "2160p", "No Resize"],
         "applies_to": "video", "preview": "yes"},
        {"key": "input_image_resolution", "type": "choice", "label": "Input image resolution",
         "group": "output", "default": "1440p", "options": ["1080p", "1440p", "2160p", "No Resize"],
         "applies_to": "image", "preview": "yes"},
        {"key": "output_video_resize", "type": "choice", "label": "Output video resize", "group": "output",
         "default": "1440p 2K", "options": ["Original AI Output", "1080p HD", "1440p 2K", "2160p 4K"],
         "applies_to": "video", "preview": "yes"},
        {"key": "image_format", "type": "choice", "label": "Image format (image inputs)", "group": "output",
         "default": "PNG 8bit", "options": ["PNG 8bit", "PNG 16bit", "TIFF 10bit", "TIFF 12bit", "TIFF 16bit"],
         "applies_to": "image", "preview": "encoder_only"},
        {"key": "encoder", "type": "choice", "label": "Video encoder", "group": "output", "default": "x265 8bit",
         "options": ["x264 8bit", "x265 8bit", "x265 10bit", "ProRes 4444 12bit", "FFV1 16bit Lossless"],
         "applies_to": "video", "preview": "encoder_only"},
        {"key": "save_frames", "type": "choice", "label": "Save every frame as 16-bit PNG", "group": "output",
         "default": "OFF", "options": ["OFF", "ON"], "applies_to": "video", "preview": "encoder_only"},
        {"key": "quality", "type": "slider", "label": "Quality (lower = better; 13 = lossless)",
         "group": "output", "default": 16, "min": 0, "max": 51, "step": 1, "applies_to": "video",
         "preview": "encoder_only"},
        {"key": "speed_report", "type": "toggle", "label": "Measure speed (stage timing report)",
         "group": "output", "default": True, "applies_to": "video", "preview": "encoder_only",
         "help": "Shows fps and time per stage for each job. Turn off to skip all timing."},
    ]
    return c


CONTROLS = _controls()
BY_KEY = {c["key"]: c for c in CONTROLS}
DEFAULTS = {c["key"]: c["default"] for c in CONTROLS}


def presets_for_api():
    return [{"name": n, "passes": p["passes"], "scale": p["scale"],
             "pass1": dict(p["pass1"]), "pass2": dict(p["pass2"]) if p["pass2"] else None}
            for n, p in PRESETS.items()]


def capabilities_schema():
    return {"groups": GROUPS, "controls": CONTROLS, "presets": presets_for_api()}


def cond_true(cond, values):
    if not cond:
        return True
    if "all" in cond:
        return all(cond_true(c, values) for c in cond["all"])
    if "any" in cond:
        return any(cond_true(c, values) for c in cond["any"])
    return values.get(cond["key"]) == cond.get("equals")


def validate_params(params):
    """Strict server-side validation. Returns (clean_params, errors[{key,message}])."""
    errors, clean = [], dict(DEFAULTS)
    if params is None:
        params = {}
    if not isinstance(params, dict):
        return clean, [{"key": "params", "message": "params must be an object"}]
    for k, v in params.items():
        c = BY_KEY.get(k)
        if c is None:
            errors.append({"key": k, "message": "unknown setting"})
            continue
        t = c["type"]
        if t == "choice":
            if v not in c["options"]:
                errors.append({"key": k, "message": f"must be one of {c['options']}"})
            else:
                clean[k] = v
        elif t == "toggle":
            if not isinstance(v, bool):
                errors.append({"key": k, "message": "must be true or false"})
            else:
                clean[k] = v
        elif t == "slider":
            if isinstance(v, bool) or not isinstance(v, (int, float)) or v != int(v):
                errors.append({"key": k, "message": "must be a whole number"})
            elif not (c["min"] <= v <= c["max"]):
                errors.append({"key": k, "message": f"must be between {c['min']} and {c['max']}"})
            else:
                clean[k] = int(v)
    return clean, errors


def effective_pass_count(clean):
    p = clean["quality_preset"]
    if p != "Custom":
        return PRESETS[p]["passes"]
    return 2 if clean["multipass"] else 1


def resolved_sliders(clean):
    """(pass1, pass2|None) after preset resolution - mirrors the core's semantics."""
    p = clean["quality_preset"]
    if p != "Custom":
        pr = PRESETS[p]
        return dict(pr["pass1"]), (dict(pr["pass2"]) if pr["pass2"] else None)
    p1 = {k: clean[k] for k in SLIDER_KEYS}
    p2 = {k: clean["p2_" + k] for k in SLIDER_KEYS} if clean["multipass"] else None
    return p1, p2


def to_engine_kwargs(clean):
    """Keyword args for MotionSaltUpscaler(input_path=..., **kwargs)."""
    return {
        "scale": clean["scale"], "quality_preset": clean["quality_preset"], "speed_up": clean["speed_up"],
        "anti_alias_deblur": clean["anti_alias_deblur"], "reduce_noise": clean["reduce_noise"],
        "recover_details": clean["recover_details"], "dehalo": clean["dehalo"], "sharpen": clean["sharpen"],
        "revert_compression": clean["revert_compression"], "recover_original": clean["recover_original"],
        "multipass": "ON" if clean["multipass"] else "OFF",
        "custom_pass2": {k: clean["p2_" + k] for k in SLIDER_KEYS},
        "input_video_resolution": clean["input_video_resolution"],
        "input_image_resolution": clean["input_image_resolution"],
        "output_video_resize": clean["output_video_resize"], "image_format": clean["image_format"],
        "encoder": clean["encoder"], "save_frames": clean["save_frames"], "quality": clean["quality"],
        "speed_report": clean["speed_report"],
    }


def encoder_only_notes(clean, kind="video"):
    notes = []
    if kind == "video":
        notes.append("Encoder, quality and 'save every frame' only affect the final encode and cannot be shown in a still frame.")
    else:
        notes.append("Image format only affects the saved file and cannot be shown in the preview.")
    return notes
