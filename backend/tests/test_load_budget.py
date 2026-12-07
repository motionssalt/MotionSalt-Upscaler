"""Regression budget: a loud, long job must not grow the server's memory or stall its event loop."""
import json
import os
import sys
import threading
import time
import urllib.request

import psutil
import pytest

from msu.context import Context
from msu.launcher import start_server
from msu.worker import EngineWorker

HERE = os.path.dirname(os.path.abspath(__file__))

# Budgets (MiB / seconds). They are generous against what was measured and tight against a leak.
SERVER_RSS_GROWTH_BUDGET_MB = 120
HEALTH_MAX_LATENCY_S = 1.5
HEALTH_P95_LATENCY_S = 0.4


def _ctx(tmp_path, frames, noise):
    c = Context(token="t" * 32, session_id="load1", log_dir=str(tmp_path / "logs"), content_dir=str(tmp_path),
                start_heartbeat=True, start_memguard=True)
    env_cmd = [sys.executable, "-u", os.path.join(HERE, "fake_engine.py")]
    c.engine = EngineWorker(c, command=env_cmd)
    os.environ.update(FAKE_FRAMES=str(frames), FAKE_NOISE=str(noise), FAKE_OUT=str(tmp_path))
    return c


def test_loud_job_keeps_memory_flat_and_loop_responsive(tmp_path):
    ctx = _ctx(tmp_path, frames=400, noise=25)
    server = start_server(ctx)
    me = psutil.Process()
    base = me.memory_info().rss / 1048576
    lat, stop = [], threading.Event()

    def poll():
        req = urllib.request.Request(f"http://127.0.0.1:{server.port}/api/v1/health",
                                     headers={"Authorization": "Bearer " + ctx.token})
        while not stop.is_set():
            t = time.monotonic()
            with urllib.request.urlopen(req, timeout=10) as r:
                json.loads(r.read())
            lat.append(time.monotonic() - t)
            time.sleep(0.05)

    th = threading.Thread(target=poll, daemon=True)
    th.start()
    try:
        peak = base
        done = threading.Event()
        result = {}

        def run():
            result["r"] = ctx.engine.run("job1", {"op": "run"}, None)
            done.set()

        threading.Thread(target=run, daemon=True).start()
        while not done.wait(0.2):
            peak = max(peak, me.memory_info().rss / 1048576)
        peak = max(peak, me.memory_info().rss / 1048576)
    finally:
        stop.set()
        th.join(5)
        server.stop()
        ctx.close()
    assert os.path.exists(result["r"]["path"])
    lat.sort()
    p95 = lat[int(len(lat) * 0.95) - 1]
    print(f"server rss base={base:.0f}MB peak={peak:.0f}MB growth={peak-base:.0f}MB "
          f"health n={len(lat)} p95={p95*1000:.0f}ms max={lat[-1]*1000:.0f}ms bus_events={ctx.bus.last_seq}")
    assert peak - base < SERVER_RSS_GROWTH_BUDGET_MB
    assert lat[-1] < HEALTH_MAX_LATENCY_S and p95 < HEALTH_P95_LATENCY_S
    # noisy kinds are throttled: 400 frames x 25 noise lines must not become 10k events
    assert ctx.bus.last_seq < 2500
    assert len(ctx.bus._buf) <= 25000
