"""Supervisor, black box (redaction, never raises or blocks), rendezvous code field and verdict vectors."""
import json
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

import pytest

from msu.blackbox import BlackBox, INTERVAL_S, Rendezvous, MAX_DIAG, clean_line
from msu.connection import decode_code, encode_code
from msu.context import Context
from msu.supervisor import Supervisor
from msu.tunnel_diag import Redactor
from msu.verdict import classify

TOKEN = "tok-SECRET-0123456789abcdef"


class FakeTunnel:
    def __init__(self):
        self.up, self.closed = True, 0

    def alive(self):
        return self.up

    def close(self):
        assert not self.up, "a live tunnel must never be closed"
        self.closed += 1


def test_supervisor_never_touches_a_live_tunnel():
    sup = Supervisor(FakeTunnel(), reopen=lambda: pytest.fail("restarted a live tunnel"))
    for _ in range(50):
        assert sup.step() is False
    assert sup.restarts == 0 and sup.tunnel.closed == 0


def test_supervisor_restarts_after_exit_and_retries_failures():
    first, second, tries, announced = FakeTunnel(), FakeTunnel(), [], []

    def reopen():
        tries.append(1)
        if len(tries) < 3:
            raise OSError("rate limited")
        return second

    sup = Supervisor(first, reopen, on_new=announced.append, base_s=0.001, cap_s=0.01)
    first.up = False
    assert sup.step() is True
    assert len(tries) == 3 and announced == [second] and sup.tunnel is second and sup.restarts == 1


def test_supervisor_backoff_and_slow_mode():
    now = [0.0]
    sup = Supervisor(FakeTunnel(), None, clock=lambda: now[0])
    assert sup.delay(0) == 0.0
    assert sup.delay(1) == 2.0 and sup.delay(20) == 30.0
    sup._recent.extend([0.0] * 10)
    assert sup.delay(0) == 120.0
    now[0] = 601.0
    assert sup.delay(0) == 0.0


@pytest.fixture
def ctx(tmp_path):
    c = Context(token=TOKEN, content_dir=str(tmp_path), log_dir=str(tmp_path), start_heartbeat=False)
    yield c
    c.close()


def test_snapshot_is_small_and_holds_no_secrets(ctx):
    redact = Redactor([TOKEN])
    code = encode_code("https://abc.trycloudflare.com", TOKEN, ctx.session_id)
    for i in range(60):
        ctx.bus.info("engine", "x", f"{i} {TOKEN} {code} /content/drive/My Drive/private dir/clip.mp4 "
                                    f"https://example.com/v?key=hunter2 Authorization: Bearer {TOKEN} " + "y" * 300)
    box = BlackBox(ctx, Rendezvous("", ctx.session_id, TOKEN), redact)
    box.cf_lines = lambda: [f"INF https://abc.trycloudflare.com {TOKEN}"] * 40
    text = json.dumps(box.snapshot("crash"))
    assert len(text) <= MAX_DIAG
    for bad in (TOKEN, code, "My Drive", "private dir", "/content", "hunter2", "trycloudflare"):
        assert bad not in text, bad
    assert "clip.mp4" in text


def test_clean_line_keeps_ordinary_text():
    assert clean_line("frame 3/400 at 2.5 it/s", Redactor()) == "frame 3/400 at 2.5 it/s"


@pytest.mark.parametrize("host", ["ab-cd.trycloudflare.com", "x1.a.free.pinggy.link", "9f.lhr.life"])
def test_bare_tunnel_hosts_are_removed(host):
    assert host not in clean_line(f"ERR lookup {host}: no such host", Redactor())


def test_oom_is_noticed(ctx):
    ctx.bus.error("engine", "worker", "RuntimeError: CUDA out of memory")
    d = BlackBox(ctx, Rendezvous("", "x", TOKEN), Redactor()).snapshot()
    assert d["oom"] is True and "CUDA" in d["exc"]


def test_worker_outage_never_raises_or_blocks(ctx):
    class Hang(BaseHTTPRequestHandler):
        def do_PUT(self):
            time.sleep(2)

        def log_message(self, *a):
            pass

    with ThreadingHTTPServer(("127.0.0.1", 0), Hang) as srv:
        threading.Thread(target=srv.serve_forever, daemon=True).start()
        for base in (f"http://127.0.0.1:{srv.server_port}", "http://127.0.0.1:1", "not a url"):
            box = BlackBox(ctx, Rendezvous(base, "abcdef", TOKEN, timeout=0.2), Redactor(), interval=0.05)
            box.url = "https://x.example"
            box.cf_lines = lambda: 1 / 0
            t0 = time.monotonic()
            box.start()
            time.sleep(0.1)
            box.final("crash", wait=0.5)
            box.stop()
            assert time.monotonic() - t0 < 1.5
        srv.shutdown()


def test_connection_code_rv_is_optional():
    with_rv = encode_code("https://a.example", "t" * 20, "id123456", rv="https://rv.example/")
    assert decode_code(with_rv)["rv"] == "https://rv.example"
    assert "rv" not in decode_code(encode_code("https://a.example", "t" * 20, "id123456"))


VERDICTS = json.loads((Path(__file__).parent / "vectors" / "verdicts.json").read_text())


@pytest.mark.parametrize("case", VERDICTS, ids=[c["name"] for c in VERDICTS])
def test_verdict_vectors(case):
    assert classify(case["diag"], case["silent_s"]) == case["verdict"]


def test_blackbox_kv_budget_and_job_poke(ctx):
    assert INTERVAL_S >= 600.0
    pokes = []
    ctx.on_job_change = lambda: pokes.append("poke")
    class FakeRow:
        pass
    ctx.sources.root.mkdir(parents=True, exist_ok=True)
    src = ctx.sources.root / "clip.mp4"
    src.write_bytes(b"x")
    ctx.sources.pin = lambda sid: src
    ctx.sources.unpin = lambda sid: None
    ctx.engine.run = lambda ident, payload, cb, cancellation=None: (_ for _ in ()).throw(RuntimeError("boom"))
    ctx.setup.status = lambda: {"state": "done"}
    ident = ctx.jobs.create("s1", {})["id"]
    deadline = time.monotonic() + 5.0
    while ctx.jobs.get(ident)["state"] in ("queued", "running") and time.monotonic() < deadline:
        time.sleep(0.05)
    while len(pokes) < 2 and time.monotonic() < deadline:  # the finish poke follows the state change
        time.sleep(0.01)
    assert len(pokes) >= 2  # once on start, once on finish
