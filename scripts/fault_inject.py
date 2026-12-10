"""Fault injection on a runner: real Colab wrapper, uvicorn, cloudflared and the deployed Worker.

The engine is simulated; this is not a T4 test. Reports never contain addresses or tokens.
  fault_inject.py faults <report> <cloudflared>
  fault_inject.py soak <report> <cloudflared> <seconds>
"""
import json
import os
import re
import signal
import subprocess
import sys
import tempfile
import threading
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "backend"))
sys.path.insert(0, str(ROOT / "scripts"))

import requests  # noqa: E402

from msu import colab, tunnel as T  # noqa: E402
from msu.blackbox import DEFAULT_RV_URL  # noqa: E402
from msu.connection import decode_code  # noqa: E402
from msu.context import Context  # noqa: E402
from msu.verdict import classify  # noqa: E402

SIZE = 96 * 1024 * 1024


def session(work, job_seconds, rv, binary, mode):
    """Child process: one notebook session with a simulated running job."""
    class Ctx(Context):
        def __init__(self, **kw):
            super().__init__(**kw)
            big = Path(self.content_dir) / "big.bin"
            with big.open("wb") as f:
                f.truncate(SIZE)
            meta = {"filename": "big.bin", "mime": "application/octet-stream"}
            self.jobs.rows["big"] = {"id": "big", "state": "completed", "_path": big, "output": meta}
            row = {"id": "fault", "state": "running", "started_at": time.time(), "stage": None,
                   "progress": {"pct": 0}, "_path": big, "output": meta}
            self.jobs.rows["fault"], self.jobs.active = row, "fault"

            def job():
                for i in range(1, job_seconds + 1):
                    time.sleep(1)
                    row["progress"]["pct"] = 100 * i / job_seconds
                    self.bus.info("engine", "fault", f"tick {i}")
                    if mode == "oom" and i == 3:
                        self.bus.error("engine", "fault", "RuntimeError: CUDA out of memory")
                row["state"], self.jobs.active = "completed", None

            threading.Thread(target=job, daemon=True).start()

    colab.Context = Ctx

    def card(html):
        if 'data-state="error"' in html:
            why = re.search(r'role="alert">([^<]*)', html)
            (Path(work) / "error.txt").write_text(why.group(1) if why else "error card")
        m = re.search(r'value="(MSU1\.[^"]+)"', html)
        if m:
            tmp = Path(work) / "code.tmp"
            tmp.write_text(m.group(1))
            tmp.replace(Path(work) / "code.txt")

    def opener(port, **kw):
        kw["strategies"] = T.default_chain(kw["binary"])[:1]
        kw["timeouts"] = T.Timeouts(url=30, reach=95, total=140, rounds=1)
        return T.open_tunnel(port, **kw)

    colab.run(binary=binary, content_dir=work, log_dir=work, display_card=card, opener=opener, rv_url=rv)


class Session:
    def __init__(self, binary, job_seconds, rv=DEFAULT_RV_URL, mode="normal"):
        for attempt in range(4):  # quick tunnels are sometimes rate limited on shared runners
            self.work = tempfile.mkdtemp(prefix="msu-fault-")
            self.proc = subprocess.Popen([sys.executable, __file__, "session", self.work, str(job_seconds), rv,
                                          binary, mode], start_new_session=True)
            try:
                self.code = self.read_code(200)
                return
            except AssertionError:
                err = Path(self.work) / "error.txt"
                why = err.read_text() if err.exists() else "no card"
                print("session did not pair:", why, flush=True)
                self.end()
                if attempt == 3:
                    raise AssertionError("could not pair after 4 tries: " + why)
                time.sleep(60 * (attempt + 1))

    def read_code(self, timeout):
        end = time.monotonic() + timeout
        path = Path(self.work) / "code.txt"
        while time.monotonic() < end:
            if path.exists():
                return decode_code(path.read_text())
            assert self.proc.poll() is None, "session process ended before pairing"
            time.sleep(0.5)
        raise AssertionError("no connection card")

    def cf_pid(self):
        return next(r["pid"] for r in T.Registry(self.work)._read() if "cloudflared" in r["marker"])

    def end(self):
        if self.proc.poll() is None:
            os.killpg(self.proc.pid, signal.SIGINT)
            try:
                self.proc.wait(30)
            except subprocess.TimeoutExpired:
                os.killpg(self.proc.pid, signal.SIGKILL)
        for row in T.Registry(self.work)._read():
            try:
                os.killpg(row["pid"], signal.SIGKILL)
            except OSError:
                pass


class Client:
    """Mimics the app: on failure ask the Worker for the current address and re-attach."""

    def __init__(self, code):
        self.code, self.base = code, code["url"]
        self.auth = {"Authorization": "Bearer " + code["token"]}
        self.switches = 0

    def rendezvous(self):
        try:
            r = requests.get(f"{self.code['rv']}/v1/s/{self.code['id']}", headers=self.auth, timeout=10)
            return r.json() if r.status_code == 200 else None
        except requests.RequestException:
            return None

    def get(self, path, timeout=12):
        status, body, _ = T._get(self.base + path, timeout, headers=self.auth)
        assert status == 200, status
        return json.loads(body)

    def follow(self):
        row = self.rendezvous()
        if row and row["url"] != self.base:
            self.base = row["url"]
            self.switches += 1

    def until(self, fn, seconds):
        end, misses = time.monotonic() + seconds, 0
        while True:
            try:
                return fn()
            except Exception as exc:  # noqa: BLE001
                misses += 1
                assert time.monotonic() < end, f"client never recovered ({type(exc).__name__})"
                if misses >= 3:
                    self.follow()
                time.sleep(5)


def download(client):
    got = 0
    while got < SIZE:
        def chunk():
            r = requests.get(client.base + "/api/v1/jobs/big/output", timeout=(10, 30),
                             headers={**client.auth, "Range": f"bytes={got}-{min(SIZE, got + 4194304) - 1}"})
            assert r.status_code == 206 and not r.content.strip(b"\0")
            return len(r.content)
        got += client.until(chunk, 240)
        yield got


def fault_kill_tunnel(binary, report):
    s = Session(binary, job_seconds=150)
    try:
        c = Client(s.code)
        assert s.code.get("rv"), "code has no rv: registration with the deployed Worker failed"
        c.until(lambda: c.get("/api/v1/health"), 90)
        seen = c.until(lambda: c.get("/api/v1/logs?after=0&limit=5"), 60)["events"]
        last_seq = seen[-1]["seq"]
        progress = download(c)
        next(progress)
        old_url, old_pid = c.base, s.cf_pid()
        t0 = time.monotonic()
        os.kill(old_pid, signal.SIGKILL)
        while True:  # the new card appears
            new = decode_code((Path(s.work) / "code.txt").read_text())
            if new["url"] != old_url:
                break
            assert time.monotonic() - t0 < 150, "supervisor did not produce a new address"
            time.sleep(0.5)
        report.append(f"kill -9 cloudflared: new address verified after {time.monotonic() - t0:.1f}s")
        for _ in progress:
            pass
        assert c.switches >= 1 and c.base != old_url
        report.append(f"client followed the Worker and finished the {SIZE >> 20} MiB Range download "
                      f"({time.monotonic() - t0:.0f}s after the kill)")
        job = c.until(lambda: c.get("/api/v1/jobs/fault"), 60)
        end = time.monotonic() + 200
        while job["state"] != "completed":
            assert time.monotonic() < end, "job did not complete"
            time.sleep(5)
            job = c.until(lambda: c.get("/api/v1/jobs/fault"), 60)
        r = c.until(lambda: requests.get(f"{c.base}/api/v1/logs?after={last_seq}&limit=5000",
                                         headers=c.auth, timeout=20).json(), 60)
        seqs = [e["seq"] for e in r["events"]]
        assert seqs == list(range(last_seq + 1, last_seq + 1 + len(seqs))), "gap in replay"
        assert any(e["message"] == "tick 150" for e in r["events"])
        report.append(f"job completed; log replay from seq {last_seq} has no gap ({len(seqs)} events)")
        row = c.rendezvous()
        diag = row["diag"]
        text = json.dumps(diag)
        assert c.code["token"] not in text, "SECRET: token in diagnostics"
        assert not re.search(r"MSU1\.[A-Za-z0-9_-]{8}", text), "SECRET: connection code in diagnostics"
        for url in (old_url, c.base):  # the two addresses of this session, with or without https://
            assert url.split("//")[1] not in text, "tunnel address in diagnostics"
        report.append(f"black box in the deployed Worker: {len(text)} bytes, tunnel={diag['tunnel']}, no secrets")
    finally:
        s.end()


def fault_worker_down(binary, report):
    s = Session(binary, job_seconds=40, rv="https://127.0.0.1:1")
    try:
        c = Client(s.code)
        assert "rv" not in s.code
        end = time.monotonic() + 150
        while c.until(lambda: c.get("/api/v1/jobs/fault"), 90)["state"] != "completed":
            assert time.monotonic() < end
            time.sleep(5)
        report.append("Worker unreachable: no rv in code, job completed normally")
    finally:
        s.end()


def fault_killed_backend(binary, report, mode, sig, wait, expected):
    s = Session(binary, job_seconds=600, mode=mode)
    try:
        c = Client(s.code)
        time.sleep(wait)
        os.killpg(s.proc.pid, sig)
        end = time.monotonic() + 150
        while True:
            row = c.rendezvous()
            got = classify(row["diag"], 600) if row else None
            if got == expected:
                break
            assert time.monotonic() < end, f"{mode}/{sig.name}: classified {got}, expected {expected}"
            time.sleep(10)
        report.append(f"backend killed ({mode}, {sig.name}): last snapshot classifies as {got}")
    finally:
        s.end()


def soak(binary, report, seconds):
    s = Session(binary, job_seconds=seconds + 600)
    loads = []
    try:
        c = Client(s.code)
        c.until(lambda: c.get("/api/v1/health"), 90)
        pid = s.cf_pid()
        for _ in range(os.cpu_count() or 2):
            loads.append(subprocess.Popen([sys.executable, "-c", "while True: pass"]))
        loads.append(subprocess.Popen(
            ["ffmpeg", "-nostdin", "-loglevel", "error", "-f", "lavfi", "-i", "testsrc2=size=1920x1080:rate=30",
             "-c:v", "libx264", "-f", "null", "-"]))
        lat, fails, start, pids = [], 0, time.monotonic(), {pid}
        kinds = {}
        while time.monotonic() - start < seconds:
            t0 = time.monotonic()
            try:
                c.get("/api/v1/health")
                lat.append((time.monotonic() - t0) * 1000)
                r = requests.get(c.base + "/api/v1/jobs/big/output", timeout=(10, 30),
                                 headers={**c.auth, "Range": "bytes=0-4194303"})
                assert r.status_code == 206
            except Exception as exc:  # noqa: BLE001
                fails += 1
                key = type(exc).__name__
                kinds[key] = kinds.get(key, 0) + 1
                kinds.setdefault("first_s", round(time.monotonic() - start))
                kinds["last_s"] = round(time.monotonic() - start)
                c.follow()
            pids.add(s.cf_pid())
            time.sleep(5)
        lat.sort()
        assert lat, "no successful health sample"
        row = c.rendezvous() or {}
        report.append(f"soak {time.monotonic() - start:.0f}s under {len(loads)} load processes: "
                      f"cloudflared exits on its own: {len(pids) - 1}; address switches: {c.switches}")
        report.append(f"health through tunnel: {len(lat)} ok, {fails} failed; p50 {lat[len(lat) // 2]:.0f} ms, "
                      f"p95 {lat[int(len(lat) * .95)]:.0f} ms, max {lat[-1]:.0f} ms")
        report.append(f"failure kinds: {kinds}")
        report.append(f"last black box tunnel state: {(row.get('diag') or {}).get('tunnel')}")
    finally:
        for p in loads:
            p.kill()
        s.end()


def main():
    mode = sys.argv[1]
    if mode == "session":
        session(sys.argv[2], int(sys.argv[3]), sys.argv[4], sys.argv[5], sys.argv[6])
        return 0
    path, binary = Path(sys.argv[2]), sys.argv[3]
    report, failed = [f"# Fault injection: {mode}", "Runner with a simulated engine; not a Colab T4.", ""], 0
    if mode == "soak":
        cases = [lambda: soak(binary, report, int(sys.argv[4]))]
    else:
        cases = [lambda: fault_kill_tunnel(binary, report), lambda: fault_worker_down(binary, report),
                 lambda: fault_killed_backend(binary, report, "normal", signal.SIGTERM, 8, "RUNTIME_STOPPED"),
                 lambda: fault_killed_backend(binary, report, "normal", signal.SIGKILL, 8, "NO_SIGNAL"),
                 lambda: fault_killed_backend(binary, report, "oom", signal.SIGKILL, 90, "OUT_OF_MEMORY")]
    for case in cases:
        try:
            case()
        except Exception as exc:  # noqa: BLE001 - messages of other errors may hold addresses
            failed += 1
            report.append("FAIL: " + (str(exc) if isinstance(exc, AssertionError) else type(exc).__name__))
        print(report[-1], flush=True)
    report.append("RESULT: " + ("FAIL" if failed else "PASS"))
    path.write_text("\n".join(report) + "\n")
    print(path.read_text())
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
