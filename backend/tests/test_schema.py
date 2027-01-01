import ast
import os

from engine import schema as S


def test_capabilities_endpoint_matches_schema(client):
    c = client.get("/api/v1/capabilities").json()
    assert [x["key"] for x in c["controls"]] == [x["key"] for x in S.CONTROLS]
    assert c["features"]["upload"] is True  # F4: direct upload is advertised so new apps can enable it
    assert {p["name"] for p in c["presets"]} == set(S.PRESET_NAMES) - {"Custom"}


def test_all_controls_from_spec_present():
    keys = {c["key"] for c in S.CONTROLS}
    need = {"scale", "quality_preset", "speed_up", "multipass", "input_video_resolution",
            "input_image_resolution", "output_video_resize", "image_format", "encoder", "save_frames", "quality", "speed_report"}
    need |= set(S.SLIDER_KEYS) | {"p2_" + k for k in S.SLIDER_KEYS}
    assert need == keys and len(keys) == 26


def test_defaults_match_spec():
    d = S.DEFAULTS
    assert (d["scale"], d["quality_preset"], d["speed_up"]) == ("2x", "Custom", "ON")
    assert (d["anti_alias_deblur"], d["reduce_noise"], d["recover_details"], d["dehalo"], d["sharpen"],
            d["revert_compression"], d["recover_original"]) == (50, 17, 100, 10, 20, 100, 0)
    assert d["multipass"] is False and d["quality"] == 16
    assert (d["input_video_resolution"], d["input_image_resolution"], d["output_video_resize"]) == ("1080p", "1440p", "1440p 2K")
    assert (d["image_format"], d["encoder"], d["save_frames"]) == ("PNG 8bit", "x265 8bit", "OFF")
    for k in S.SLIDER_KEYS:
        assert d["p2_" + k] == d[k]


def test_presets_equal_frozen_core():
    src = open(os.path.join(os.path.dirname(__file__), "..", "..", "proteus_core.py")).read()
    tree = ast.parse(src)
    core = None
    for n in ast.walk(tree):
        if isinstance(n, ast.ClassDef) and n.name == "MotionSaltUpscaler":
            for b in n.body:
                if isinstance(b, ast.Assign) and getattr(b.targets[0], "id", "") == "QUALITY_PRESETS":
                    core = ast.literal_eval(b.value)
    assert core is not None
    for name, p in S.PRESETS.items():
        c = core[name]
        assert c["scale"] == p["scale"] and c["passes"] == p["passes"]
        if p["passes"] == 1:
            assert {k: c[k] for k in S.SLIDER_KEYS} == p["pass1"]
        else:
            assert c["pass1"] == p["pass1"] and c["pass2"] == p["pass2"]


def test_validation_strict():
    ok, err = S.validate_params({"quality": 20, "encoder": "x264 8bit", "multipass": True})
    assert not err and ok["quality"] == 20 and ok["multipass"] is True
    _, err = S.validate_params({"quality": 99, "bogus": 1, "scale": "3x", "multipass": "yes", "sharpen": 1.5})
    assert {e["key"] for e in err} == {"quality", "bogus", "scale", "multipass", "sharpen"}
    _, err = S.validate_params({"sharpen": True})
    assert err


def test_visibility_rule_pass2():
    base = dict(S.DEFAULTS)
    p2 = S.BY_KEY["p2_sharpen"]["visible_when"]
    assert not S.cond_true(p2, base)
    assert not S.cond_true(p2, {**base, "multipass": True, "quality_preset": "V2 Anime 2 Pass"})
    assert S.cond_true(p2, {**base, "multipass": True})
    assert S.cond_true(S.BY_KEY["multipass"]["visible_when"], base)


def test_pass_count_and_resolution():
    d = dict(S.DEFAULTS)
    assert S.effective_pass_count(d) == 1
    assert S.effective_pass_count({**d, "multipass": True}) == 2
    assert S.effective_pass_count({**d, "quality_preset": "V1 Anime 1 Pass"}) == 1
    assert S.effective_pass_count({**d, "quality_preset": "V3 Anime High Quality 2 Pass"}) == 2
    p1, p2 = S.resolved_sliders({**d, "quality_preset": "V2 Anime 2 Pass"})
    assert p1["anti_alias_deblur"] == -50 and p2["anti_alias_deblur"] == 80
    kw = S.to_engine_kwargs(d)
    assert kw["multipass"] == "OFF" and set(kw["custom_pass2"]) == set(S.SLIDER_KEYS)
