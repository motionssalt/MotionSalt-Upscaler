"""The Colab notebook: no form inputs, and the real cell runs end to end with network and tunnel mocked.

The cell downloads `backend/` from GitHub. Here GitHub is replaced by a zip built from the real backend
folder, with the tunnel functions swapped for a local fake, so extraction, module reloading, msu.colab.run
and the cards all execute for real. A POST to /api/v1/shutdown ends the session.
"""
import io
import json
import pathlib
import re
import subprocess
import sys
import time
import urllib.error
import urllib.request
import zipfile

import pytest
import requests

from msu.connection import decode_code

ROOT = pathlib.Path(__file__).resolve().parents[2]
NOTEBOOK = ROOT / "notebooks/MotionSalt_Upscaler_App.ipynb"
FILE_PATH_REF = "/content/New project 159 (2) (interpolated by Trufal Fps Booster).mp4"

FAKE_TUNNEL = '''

# --- appended by tests/test_notebook.py: a local fake instead of a real tunnel ---
def open_tunnel(port, **kw):
    kw["on_status"]({"phase": "opening", "attempt": 1, "of": 8, "provider": "Test provider"})
    return Tunnel("http://127.0.0.1:%d" % port, lambda: None, lambda: True, "test", "Test provider")
'''
FAKE_BIN = '''

def ensure_cloudflared(*a, **k):
    return "/fake/cloudflared", "cloudflared version test"
'''


def cell_source():
    nb = json.loads(NOTEBOOK.read_text(encoding="utf-8"))
    return "".join(nb["cells"][0]["source"])


def backend_zip():
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w") as z:
        for path in sorted((ROOT / "backend").rglob("*")):
            rel = path.relative_to(ROOT / "backend")
            if path.is_dir() or "__pycache__" in rel.parts or rel.parts[0] in ("tests", ".pytest_cache"):
                continue
            data = path.read_bytes()
            if rel.as_posix() == "msu/tunnel.py":
                data += FAKE_TUNNEL.encode()
            if rel.as_posix() == "msu/tunnel_bin.py":
                data += FAKE_BIN.encode()
            z.writestr("MotionSalt-Upscaler-main/backend/" + rel.as_posix(), data)
        z.writestr("MotionSalt-Upscaler-main/README.md", "readme")
    return buf.getvalue()


class Fixture:
    def __init__(self, monkeypatch):
        self.mp = monkeypatch
        self.cards, self.urls, self.results = [], [], []
        self.zip = backend_zip()
        self.bad_urls = lambda url: None  # return an HTTP code / "garbage" / None per URL
        self.pip_code = 0
        self.gpu = True
        self.interrupt_pip = False
        self.interrupt_download = False
        self.mp.setattr("time.sleep", lambda s, _real=time.sleep: _real(min(s, 0.01)))

        class Handle:
            def update(handle, obj):
                self.cards.append(obj.data)
                self.on_card(obj.data)
        import IPython.display as ipd
        self.mp.setattr(ipd, "display", lambda *a, **k: Handle())
        self.mp.setattr(urllib.request, "urlopen", self._urlopen)
        self.mp.setattr(subprocess, "run", self._run)
        self.mp.setattr("shutil.which", lambda name, *a, **k: "/usr/bin/nvidia-smi" if name == "nvidia-smi" and self.gpu else None)

    def _urlopen(self, req, *a, **k):
        url = req.full_url if hasattr(req, "full_url") else str(req)
        self.urls.append(url)
        if self.interrupt_download:
            raise KeyboardInterrupt
        verdict = self.bad_urls(url)
        if isinstance(verdict, int):
            raise urllib.error.HTTPError(url, verdict, "error", {"Retry-After": "0"}, io.BytesIO(b""))
        if verdict == "garbage":
            return io.BytesIO(b"this is not a zip")
        return io.BytesIO(self.zip)

    def _run(self, cmd, *a, **k):
        if self.interrupt_pip and "pip" in " ".join(map(str, cmd)):
            raise KeyboardInterrupt
        code = self.pip_code if "pip" in " ".join(map(str, cmd)) else (0 if self.gpu else 1)
        return subprocess.CompletedProcess(cmd, code, "", "pip said no" if code else "")

    @property
    def last_card(self):
        # last real card; the live status line has its own display slot
        return [c for c in self.cards if 'data-state=' in c][-1]

    def on_card(self, card):
        if self.states and self.states[-1] == "connected" and not self.results:
            code = decode_code(re.search(r'value="(MSU1\.[^"]+)"', card).group(1))
            base = code["url"]
            health = requests.get(base + "/api/v1/health", headers={"Authorization": "Bearer " + code["token"]}, timeout=5)
            self.results.append((code, health.status_code))
            requests.post(base + "/api/v1/shutdown", headers={"Authorization": "Bearer " + code["token"]}, timeout=5)

    @property
    def states(self):
        # the one-line live status (keep-alive round) lives in its own display slot and has no data-state
        return [m.group(1) for m in (re.search(r'data-state="([^"]+)"', c) for c in self.cards) if m]

    @property
    def connected_card(self):
        return next(c for c in reversed(self.cards) if 'data-state="connected"' in c)

    def run_cell(self, source=None):
        saved = {k: v for k, v in sys.modules.items() if k == "msu" or k.startswith(("msu.", "engine.")) or k == "engine"}
        try:
            exec(compile(source or cell_source(), "<colab-cell>", "exec"), {"__name__": "__colab__"})
        finally:
            for name in [k for k in sys.modules if k == "msu" or k.startswith(("msu.", "engine.")) or k == "engine"]:
                sys.modules.pop(name)
            sys.modules.update(saved)


@pytest.fixture
def fx(monkeypatch):
    monkeypatch.delenv("MSU_REF", raising=False)
    return Fixture(monkeypatch)


# ---- the form -------------------------------------------------------------------------------------

def test_notebook_json_is_valid_and_has_no_form_fields():
    nb = json.loads(NOTEBOOK.read_text(encoding="utf-8"))
    assert nb["nbformat"] == 4 and len(nb["cells"]) == 1 and nb["cells"][0]["cell_type"] == "code"
    text = cell_source()
    compile(text, "<cell>", "exec")
    assert "#@param" not in text
    for banned in ("getpass", "ngrok", "tunnel_provider", "input(", "pyngrok"):
        assert banned not in text.lower(), banned
    markdown = [line for line in text.splitlines() if line.startswith("#@markdown")]
    joined = " ".join(markdown).lower()
    assert "press the play button" in joined and "continue to app" in joined
    assert "latest (main)" in joined and "gpu" in joined
    assert text.splitlines()[0].startswith("#@title")
    assert not any(line.startswith("#@") and not line.startswith(("#@title", "#@markdown")) for line in text.splitlines())


# ---- the cell, run for real -------------------------------------------------------------------------

def assert_clean_success(fx):
    assert fx.results and fx.results[0][1] == 200, (fx.states, re.sub(r"\s+", " ", re.sub(r"<[^>]+>", " ", re.sub(r"(?s)<style.*?</style>", "", fx.last_card)))[:1500] if fx.cards else None)
    assert fx.states[0] == "starting" and "connected" in fx.states and fx.states[-1] == "stopped" and "error" not in fx.states
    assert "connecting" in fx.states
    assert "Traceback" not in "".join(fx.cards)
    final = fx.connected_card
    assert "Continue to App" in final and "Connected through Test provider" in final


def test_default_run_downloads_main_and_connects(fx):
    fx.run_cell()
    assert_clean_success(fx)
    assert fx.urls[0].startswith("https://codeload.github.com/motionssalt/MotionSalt-Upscaler/zip/main")
    assert "not valid" not in "".join(fx.cards)
    assert "No GPU" not in "".join(fx.cards)


def test_no_gpu_warns_in_the_card_but_continues(fx):
    fx.gpu = False
    fx.run_cell()
    assert_clean_success(fx)
    assert "No GPU found" in fx.connected_card


@pytest.mark.parametrize("value", [FILE_PATH_REF, "/content/video.mp4", "..", "a b", "x" * 400, "../../etc/passwd", "-rf"])
def test_junk_env_ref_falls_back_to_main(fx, monkeypatch, value):
    monkeypatch.setenv("MSU_REF", value)
    fx.run_cell()
    assert_clean_success(fx)
    assert fx.urls[0].endswith("/zip/main")
    assert "latest version (main) is used" in fx.connected_card
    assert value[:20] not in fx.connected_card or value == "a b"  # the junk is not echoed back


@pytest.mark.parametrize("value", ["", "   ", "main"])
def test_empty_env_ref_is_silent(fx, monkeypatch, value):
    monkeypatch.setenv("MSU_REF", value)
    fx.run_cell()
    assert_clean_success(fx)
    assert "developer" not in fx.connected_card


@pytest.mark.parametrize("constant", ['REF = ""', 'REF = "/content/some video.mp4"', "REF = None"])
def test_junk_ref_constant_falls_back_to_main(fx, constant):
    fx.run_cell(cell_source().replace('REF = "main"', constant, 1))
    assert_clean_success(fx)
    assert fx.urls[0].endswith("/zip/main")


def test_valid_but_missing_ref_falls_back_to_main_with_a_note(fx, monkeypatch):
    monkeypatch.setenv("MSU_REF", "feature/does-not-exist")
    fx.bad_urls = lambda url: 404 if "feature%2Fdoes-not-exist" in url else None
    fx.run_cell()
    assert_clean_success(fx)
    assert "was not found" in fx.connected_card
    assert any(u.endswith("/zip/main") for u in fx.urls)


def test_valid_developer_ref_is_used(fx, monkeypatch):
    monkeypatch.setenv("MSU_REF", "v1.2.3")
    fx.run_cell()
    assert_clean_success(fx)
    assert fx.urls[0].endswith("/zip/v1.2.3")


def test_other_github_endpoints_are_tried_after_a_rate_limit(fx):
    fx.bad_urls = lambda url: 429 if "codeload" in url else None
    fx.run_cell()
    assert_clean_success(fx)
    assert any("github.com/motionssalt/MotionSalt-Upscaler/archive/main.zip" in u for u in fx.urls)


# ---- failures are cards, never tracebacks -----------------------------------------------------------

def failed(fx):
    assert fx.states[-1] == "error", fx.states
    card = fx.last_card
    assert "Could not connect" in card and "Copy diagnostics" in card and "What to do" in card
    assert "Traceback" not in card and "File \"" not in card
    assert "MSU1." not in card
    return card


def test_github_unreachable_shows_a_card(fx):
    fx.bad_urls = lambda url: 429
    fx.run_cell()
    card = failed(fx)
    assert "could not be downloaded" in card and "HTTP 429" in card
    assert len(fx.urls) >= 3  # every endpoint was tried


def test_broken_archive_shows_a_card(fx):
    fx.bad_urls = lambda url: "garbage"
    fx.run_cell()
    assert "could not be downloaded" in failed(fx)


def test_pip_failure_shows_a_card(fx):
    fx.pip_code = 1
    fx.run_cell()
    card = failed(fx)
    assert "could not be installed" in card and "pip said no" in card


def test_ctrl_c_during_start_shows_a_stopped_card(fx):
    fx.interrupt_download = True
    fx.run_cell()
    assert fx.states[-1] == "stopped" and "Traceback" not in fx.last_card


def test_install_thread_dying_is_a_failure_not_a_silent_success(fx):
    fx.interrupt_pip = True  # raises KeyboardInterrupt inside the install thread
    fx.run_cell()
    card = failed(fx)
    assert "could not be installed" in card


def test_notebook_and_backend_embed_the_checked_in_badge():
    import base64
    badge = base64.b64encode((ROOT / 'branding/icon-badge.svg').read_bytes()).decode()
    old_path = 'M3 18V6l5 6 4-5 4 5 5-6v12'
    notebook = cell_source()
    renderer = (ROOT / 'backend/msu/pairing_card.py').read_text()
    for text in (notebook, renderer):
        assert f'data:image/svg+xml;base64,{badge}' in text
        assert old_path not in text
    for path in (ROOT / 'backend/msu').rglob('*.py'):
        assert old_path not in path.read_text(), path
