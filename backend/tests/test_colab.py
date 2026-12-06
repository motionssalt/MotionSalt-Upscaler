"""msu.colab.run: success, failure cards, redaction, watchdog reconnect, binary fallback, re-run safety."""
import functools
import os
import re
import signal
import subprocess
import threading
import time

import pytest
import requests

from msu import colab
from msu.connection import decode_code
from msu.context import Context
from msu.tunnel import Tunnel
from msu.tunnel_diag import Attempt, RATE_LIMITED, TunnelFailure

SECRET = "tok-SECRET-0123456789abcdef"


def state_of(card):
    return re.search(r'data-state="([^"]+)"', card).group(1)


class Harness:
    def __init__(self, monkeypatch, tmp_path):
        self.cards, self.closed, self.opened, self.contexts, self.hooks = [], [], [], [], []
        self.tmp = tmp_path

        def make_ctx(**kw):
            ctx = Context(token=SECRET, **kw)
            self.contexts.append(ctx)
            return ctx
        monkeypatch.setattr(colab, "Context", make_ctx)

    def tunnel(self, port, label="Fake provider", alive=lambda: True, name="t"):
        host = "127.0.0.1" if not self.opened else "localhost"  # a different address after a reconnect
        t = Tunnel(f"http://{host}:{port}", lambda: self.closed.append(name), alive, "fake", label)
        self.opened.append(t)
        return t

    def collect(self, card):
        self.cards.append(card)
        for hook in self.hooks:
            hook(card)

    def run(self, **kw):
        kw.setdefault("ensure_binary", lambda d, log=None: ("/fake/cloudflared", "cloudflared version fake"))
        kw.setdefault("probe", lambda: {"udp_egress": {"ok": True, "detail": "fake"}})
        return colab.run(content_dir=str(self.tmp), log_dir=str(self.tmp), display_card=self.collect, **kw)

    @property
    def states(self):
        return [state_of(c) for c in self.cards]


@pytest.fixture
def h(monkeypatch, tmp_path):
    return Harness(monkeypatch, tmp_path)


def test_success_shows_provider_and_a_working_code(h):
    seen = {}

    def opener(port, **kw):
        seen["kw"] = kw
        kw["on_status"]({"phase": "opening", "attempt": 1, "of": 8, "provider": "Fake provider"})
        return h.tunnel(port)

    answers = []

    def probe_server(card):  # the server only lives while run() is active
        if state_of(card) == "connected":
            code = decode_code(re.search(r'value="(MSU1\.[^"]+)"', card).group(1))
            r = requests.get(h.opened[0].url + "/api/v1/health", headers={"Authorization": "Bearer " + SECRET}, timeout=5)
            answers.append((code, r.json()["session_id"]))
    h.hooks.append(probe_server)
    h.run(wait=False, opener=opener)
    assert h.states == ["starting", "connecting", "connecting", "connected"]
    assert "Trying Fake provider (attempt 1 of 8)" in h.cards[2]
    assert "Connected through Fake provider" in h.cards[-1]
    assert seen["kw"]["binary"] == "/fake/cloudflared" and seen["kw"]["binary_error"] is None
    code, session = answers[0]
    assert code["token"] == SECRET and session == code["id"]
    assert h.closed == ["t"]  # closed on the way out


def test_failure_card_has_real_reason_steps_and_no_secrets(h):
    detail = f"failed to unmarshal quick Tunnel\nAuthorization: Bearer {SECRET}\nhttps://x.example/?token={SECRET}"
    attempts = [Attempt("cloudflared", "Cloudflare (HTTP/2)", RATE_LIMITED, detail, 4.2, False, 1),
                Attempt("pinggy", "Pinggy", "network_blocked", "Connection closed by 1.2.3.4 port 443", 3.0, False, 255)]
    plan = []

    def opener(port, **kw):
        plan.append(kw["binary"])
        raise TunnelFailure("No tunnel provider could be opened (rate_limited).", RATE_LIMITED, attempts, "x")

    h.run(opener=opener, boot={"ref": "main", "stages": [("Install", 3.0)], "gpu": "yes"})
    card = h.cards[-1]
    assert state_of(card) == "error"
    assert "Could not connect" in card and "Cloudflare refused to open a tunnel" in card
    assert "Likely reason" in card and "Copy diagnostics" in card and "Show details" in card
    assert "Wait about 10 minutes" in card and "Cloudflare (HTTP/2): rate limited" in card
    assert "UDP egress" in card  # probe report
    assert SECRET not in card and "MSU1." not in card
    assert "Traceback" not in card
    assert "Install 3.0s" in card and "result:" in card
    assert h.closed == []


def test_unexpected_error_becomes_a_card_not_a_traceback(h):
    def opener(port, **kw):
        raise ValueError(f"boom with {SECRET}")

    h.run(opener=opener)  # must not raise
    card = h.cards[-1]
    assert state_of(card) == "error" and "unexpected problem" in card
    assert SECRET not in card and "ValueError" in card


def test_ctrl_c_shows_stopped_card(h):
    def opener(port, **kw):
        raise KeyboardInterrupt

    h.run(opener=opener)
    assert h.states[-1] == "stopped"


def test_server_start_failure_is_a_card(h, monkeypatch):
    monkeypatch.setattr(colab, "start_server", lambda ctx: (_ for _ in ()).throw(RuntimeError("no port")))
    h.run(opener=lambda *a, **k: None)
    assert state_of(h.cards[-1]) == "error" and "local MotionSalt API did not start" in h.cards[-1]


def test_missing_binary_does_not_stop_the_other_providers(h):
    got = {}

    def ensure(d, log=None):
        raise TunnelFailure("Could not get a working cloudflared program.", "binary_invalid")

    def opener(port, **kw):
        got.update(kw)
        return h.tunnel(port, "Pinggy")

    h.run(wait=False, opener=opener, ensure_binary=ensure)
    assert got["binary"] is None and "cloudflared" in got["binary_error"]
    assert h.states[-1] == "connected"


def test_prefetched_binary_is_verified_before_use(h, monkeypatch, tmp_path):
    bad = tmp_path / "notbinary"
    bad.write_text("<html>")
    got = {}
    h.run(wait=False, binary=str(bad), opener=lambda port, **kw: got.update(kw) or h.tunnel(port))
    assert got["binary"] == "/fake/cloudflared"  # fell back to ensure_binary


def test_watchdog_reopens_a_dead_tunnel_with_a_new_code(h):
    alive = {"first": True}
    calls = []

    def opener(port, **kw):
        calls.append(kw["on_status"])
        if len(calls) == 1:
            return h.tunnel(port, "Cloudflare (HTTP/2)", alive=lambda: alive["first"], name="first")
        kw["on_status"]({"phase": "opening", "attempt": 1, "of": 8, "provider": "Pinggy"})
        return h.tunnel(port, "Pinggy", name="second")

    worker = threading.Thread(target=lambda: h.run(opener=opener, poll_every=0.05, sleep=lambda s: None), daemon=True)
    worker.start()
    deadline = time.time() + 20
    while "connected" not in h.states and time.time() < deadline:
        time.sleep(0.05)
    alive["first"] = False
    while h.states.count("connected") < 2 and time.time() < deadline:
        time.sleep(0.05)
    h.contexts[0].shutdown_cb()
    worker.join(20)
    assert not worker.is_alive()
    assert "reconnecting" in h.states
    first, last = [c for c in h.cards if state_of(c) == "connected"][:2]
    assert "Reconnected through Pinggy" in last and "Reconnected" not in first
    assert re.search(r'value="(MSU1[^"]+)"', first).group(1) != re.search(r'value="(MSU1[^"]+)"', last).group(1)
    assert h.closed.count("first") >= 1 and h.closed[-1] == "second"
    assert any("Trying Pinggy" in c for c in h.cards if state_of(c) == "reconnecting")


def test_watchdog_gives_up_with_a_failure_card(h):
    alive = {"ok": True}
    calls = []

    def opener(port, **kw):
        calls.append(1)
        if len(calls) == 1:
            return h.tunnel(port, alive=lambda: alive["ok"])
        raise TunnelFailure("No tunnel provider could be opened (network_blocked).", "network_blocked", [], "")

    worker = threading.Thread(target=lambda: h.run(opener=opener, poll_every=0.05, sleep=lambda s: None,
                                                    keeper_options={"max_failures": 2}), daemon=True)
    worker.start()
    deadline = time.time() + 20
    while "connected" not in h.states and time.time() < deadline:
        time.sleep(0.05)
    alive["ok"] = False
    worker.join(30)
    assert not worker.is_alive()
    assert h.states[-1] == "error" and "could not be opened again" in h.cards[-1]
    assert len(calls) == 3


def test_rerun_stops_processes_of_the_previous_run(h):
    from msu.tunnel import Registry
    old = subprocess.Popen(["sleep", "60"], start_new_session=True)
    Registry(h.tmp).add(old.pid, "sleep")
    try:
        h.run(wait=False, opener=lambda port, **kw: h.tunnel(port))
        old.wait(timeout=10)
        assert old.returncode is not None
    finally:
        if old.poll() is None:
            os.killpg(old.pid, signal.SIGKILL)


def test_events_are_logged_to_the_bus(h):
    h.run(wait=False, opener=lambda port, **kw: h.tunnel(port))
    events = h.contexts[0].bus.since(0)
    text = " ".join(str(e) for e in (events[0] if isinstance(events, tuple) else events))
    assert "Tunnel ready via Fake provider" in text
    assert SECRET not in text


def test_unwritable_content_dir_falls_back_to_a_temp_dir(h, monkeypatch):
    """Outside Colab (or on a read-only disk) /content cannot be created: the session must still start."""
    bad = "/proc/msu-no-such-dir/content"
    assert colab.usable_dir(bad) != bad
    used = []
    real_registry = colab.Registry
    monkeypatch.setattr(colab, "Registry", lambda directory: used.append(directory) or real_registry(directory))

    def opener(port, **kw):
        return h.tunnel(port)

    def on_card(card):
        if state_of(card) == "connected":
            code = decode_code(re.search(r'value="(MSU1\.[^"]+)"', card).group(1))
            requests.post(code["url"] + "/api/v1/shutdown", headers={"Authorization": "Bearer " + code["token"]}, timeout=5)
    h.hooks.append(on_card)
    colab.run(content_dir=bad, log_dir=bad + "/logs", display_card=h.collect, opener=opener,
              ensure_binary=lambda d, log=None: ("/fake/cloudflared", "cloudflared version fake"),
              probe=lambda: {"udp_egress": {"ok": True, "detail": "fake"}})
    assert "connected" in h.states and "error" not in h.states
    assert used and used[0] != bad
