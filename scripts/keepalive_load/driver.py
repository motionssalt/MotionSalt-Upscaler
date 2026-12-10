"""Keep-alive load test driver (runs on the Actions HOST, outside the container that holds the kernel).

Starts a real ipykernel inside a Docker container limited like free Colab, runs the production notebook
loop (`msu.colab.run`, real uvicorn + real cloudflared) and saturates the container with setup-like and
job-like work. From the host, on other cores, it measures kernel responsiveness (zmq heartbeat and a
control-channel request) every second, status-line arrival times, tunnel stability and downloads
through the real tunnel. Writes a JSON result and a markdown summary.

usage: driver.py --mode before|after --cpu cpuset|quota --seconds N --backend DIR --out PREFIX [--local]
"""
import argparse
import base64
import json
import os
import re
import statistics
import subprocess
import sys
import threading
import time
from pathlib import Path

import requests
import zmq
from jupyter_client import BlockingKernelClient
from jupyter_client.connect import write_connection_file

HERE = Path(__file__).resolve().parent
CELL = (HERE / "kernel_cell.py").read_text()


def pct(values, q):
    if not values:
        return None
    values = sorted(values)
    return values[min(len(values) - 1, int(round(q * (len(values) - 1))))]


def decode(code):
    body = code.split(".", 1)[1]
    return json.loads(base64.urlsafe_b64decode(body + "=" * (-len(body) % 4)))


class Iopub(threading.Thread):
    def __init__(self, kc):
        super().__init__(daemon=True)
        self.kc, self.cards, self.status, self.stream, self.errors = kc, [], [], [], []
        self.done = threading.Event()
        self.halt = threading.Event()

    def run(self):
        while not self.halt.is_set():
            try:
                msg = self.kc.get_iopub_msg(timeout=0.5)
            except Exception:  # noqa: BLE001 - queue.Empty
                continue
            now, kind, c = time.time(), msg["msg_type"], msg["content"]
            if kind in ("display_data", "update_display_data"):
                html = (c.get("data") or {}).get("text/html", "")
                if "msu-status" in html:
                    m = re.search(r'data-lag-ms="(\d+)"', html)
                    self.status.append((now, html, int(m.group(1)) if m else None))
                elif "data-state=" in html:
                    self.cards.append((now, html))
            elif kind == "stream":
                self.stream.append((now, c.get("text", "")))
            elif kind == "error":
                self.errors.append("\n".join(c.get("traceback", []))[-800:])
            elif kind == "status" and c.get("execution_state") == "idle" and msg.get("parent_header", {}).get("msg_type") == "execute_request":
                self.done.set()


def sh(cmd, **kw):
    return subprocess.run(cmd, capture_output=True, text=True, **kw)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--mode", required=True, choices=["before", "after"])
    ap.add_argument("--cpu", default="cpuset", choices=["cpuset", "quota"])
    ap.add_argument("--seconds", type=int, default=330)
    ap.add_argument("--backend", required=True)
    ap.add_argument("--out", required=True)
    ap.add_argument("--image", default="msu-keepalive-test")
    ap.add_argument("--local", action="store_true", help="development: kernel on this machine, fake tunnel, no Docker")
    a = ap.parse_args()
    out = Path(a.out)
    work = Path(os.environ.get("RUNNER_TEMP", "/tmp")) / f"kal-{a.mode}-{a.cpu}"
    work.mkdir(parents=True, exist_ok=True)
    for f in ("/tmp/load-go", "/tmp/load-stop"):
        Path(f).unlink(missing_ok=True)
    conn, _ = write_connection_file(fname=str(work / "kernel.json"), ip="127.0.0.1")
    report = {"mode": a.mode, "cpu": a.cpu, "seconds": a.seconds, "problems": []}
    container = f"kal-{a.mode}-{a.cpu}"
    kernel_proc = None
    if a.local:
        env = dict(os.environ, MSU_BACKEND=a.backend, MSU_LOCAL_FAKE_TUNNEL="1", MSU_CONTENT=str(work / "content"))
        kernel_proc = subprocess.Popen([sys.executable, "-m", "ipykernel_launcher", "-f", conn], env=env)
    else:
        limit = ["--cpuset-cpus=0,1"] if a.cpu == "cpuset" else ["--cpus=2"]
        sh(["docker", "rm", "-f", container])
        r = sh(["docker", "run", "-d", "--name", container, "--network", "host", *limit, "--memory=12g", "--memory-swap=12g",
               "-e", "MSU_BACKEND=/backend", "-v", f"{Path(a.backend).resolve()}:/backend:ro",
               "-v", f"{HERE.parent.resolve()}:/scripts:ro", "-v", f"{conn}:/conn.json:ro", a.image,
               "python", "-m", "ipykernel_launcher", "-f", "/conn.json"])
        assert r.returncode == 0, r.stderr
    kc = BlockingKernelClient(connection_file=conn)
    kc.load_connection_file()
    kc.start_channels()
    kc.wait_for_ready(timeout=90)
    io = Iopub(kc)
    io.start()
    kc.execute(CELL, store_history=False)

    ctx_zmq = zmq.Context()
    hb_sock = ctx_zmq.socket(zmq.REQ)
    hb_sock.setsockopt(zmq.LINGER, 0)
    hb_sock.connect(f"tcp://127.0.0.1:{kc.hb_port}")

    def hb_rtt():
        t = time.perf_counter()
        hb_sock.send(b"ping")
        if hb_sock.poll(5000):
            hb_sock.recv()
            return time.perf_counter() - t
        raise TimeoutError("heartbeat")

    def control_rtt():
        t = time.perf_counter()
        msg = kc.session.msg("kernel_info_request")
        kc.control_channel.send(msg)
        kc.control_channel.get_msg(timeout=5)
        return time.perf_counter() - t

    try:
        deadline = time.time() + 300
        def connected():
            return [c for c in io.cards if 'data-state="connected"' in c[1]]
        while not connected() and time.time() < deadline and not io.errors:
            time.sleep(0.5)
        assert connected(), "no connected card: " + (io.errors[0] if io.errors else "timeout")
        code = decode(re.search(r'value="(MSU1\.[^"]+)"', connected()[-1][1]).group(1))
        base, headers = code["url"], {"Authorization": "Bearer " + code["token"]}
        m = re.search(r"Connected through ([^.<]+)", connected()[-1][1])
        report["tunnel_provider"] = m.group(1) if m else "?"
        cards_at_start = len(connected())

        def cf_pids():
            if a.local:
                return []
            r = sh(["docker", "exec", container, "ps", "-eo", "pid=,args="])
            return sorted(line.split(None, 1)[0] for line in r.stdout.splitlines() if "cloudflared" in line)
        pids0 = cf_pids()
        dns_t0 = time.time()
        dns_ok = False
        while time.time() - dns_t0 < 90:
            try:
                if requests.get(base + "/api/v1/health", headers=headers, timeout=5).status_code == 200:
                    dns_ok = True
                    break
            except Exception:  # noqa: BLE001
                pass
            time.sleep(2)
        report["dns_ready_s"] = round(time.time() - dns_t0, 1)
        assert dns_ok, "tunnel hostname never became reachable from host within 90s"
        time.sleep(2)  # let the first status line arrive before the load starts
        t_start = time.time()
        if a.local:
            Path("/tmp/load-go").write_text("go")
        else:
            sh(["docker", "exec", container, "touch", "/tmp/load-go"])

        dl = {"ok": 0, "fail": 0, "bytes": 0}
        stop_dl = threading.Event()

        def downloader():
            while not stop_dl.is_set():
                try:
                    r = requests.get(base + "/api/v1/jobs/soak/output", headers=headers, stream=True, timeout=(8, 30))
                    n = 0
                    for chunk in r.iter_content(1 << 20):
                        n += len(chunk)
                        if stop_dl.is_set():
                            break
                    dl["bytes"] += n
                    dl["ok" if r.status_code == 200 and n >= 64 * 1024 * 1024 else "fail"] += 1
                except Exception:  # noqa: BLE001
                    dl["fail"] += 1
                    time.sleep(2)
        threads = [threading.Thread(target=downloader, daemon=True) for _ in range(2)]
        for t in threads:
            t.start()

        hb, ctl, hb_fail, ctl_fail, health, stats, nice_rows = [], [], 0, 0, [], [], []
        end = time.time() + a.seconds
        n = 0
        while time.time() < end:
            tick = time.time()
            try:
                hb.append(hb_rtt())
            except Exception:  # noqa: BLE001
                hb_fail += 1
                hb_sock.close(0)
                hb_sock = ctx_zmq.socket(zmq.REQ)
                hb_sock.setsockopt(zmq.LINGER, 0)
                hb_sock.connect(f"tcp://127.0.0.1:{kc.hb_port}")
            try:
                ctl.append(control_rtt())
            except Exception:  # noqa: BLE001
                ctl_fail += 1
            if n % 5 == 0:
                try:
                    health.append(requests.get(base + "/api/v1/health", headers=headers, timeout=15).status_code)
                except Exception as exc:  # noqa: BLE001
                    health.append(type(exc).__name__)
            if n % 20 == 10 and not a.local:
                s = sh(["docker", "stats", "--no-stream", "--format", "{{.CPUPerc}} {{.MemUsage}}", container]).stdout.split()
                if s:
                    stats.append(s[0].rstrip("%"))
                    report["mem_sample"] = " ".join(s[1:4])
                nice_rows.append(sh(["docker", "exec", container, "sh", "-c",
                                     "ps -eo ni=,comm= | sort | uniq -c | sort -rn | head -8"]).stdout)
            n += 1
            time.sleep(max(0.0, 1.0 - (time.time() - tick)))
        stop_dl.set()
        pids1 = cf_pids()
        loaded = time.time() - t_start

        # ---- shut the session down through the production endpoint, check the cell ends cleanly ----
        if a.local:
            Path("/tmp/load-stop").write_text("stop")
        else:
            sh(["docker", "exec", container, "touch", "/tmp/load-stop"])
        try:
            requests.post(base + "/api/v1/shutdown", headers=headers, timeout=15)
        except Exception:  # noqa: BLE001
            pass
        report["cell_ended"] = io.done.wait(60)

        # ---- results ----
        live = [(t, h, x) for t, h, x in io.status if "data-lag-ms" in h and t >= t_start - 5]
        ts = [t for t, _, _ in live]
        gaps = [b - a_ for a_, b in zip(ts, ts[1:])]
        lag = [x for _, _, x in live if x is not None]
        report.update(
            loaded_seconds=round(loaded, 1),
            hb_ms=dict(n=len(hb), p50=round(1000 * pct(hb, .5), 1), p95=round(1000 * pct(hb, .95), 1),
                       p99=round(1000 * pct(hb, .99), 1), max=round(1000 * max(hb), 1), timeouts=hb_fail),
            control_ms=dict(n=len(ctl), p50=round(1000 * pct(ctl, .5), 1), p95=round(1000 * pct(ctl, .95), 1),
                            p99=round(1000 * pct(ctl, .99), 1), max=round(1000 * max(ctl), 1), timeouts=ctl_fail),
            status=dict(updates=len(ts), gap_median=round(statistics.median(gaps), 1) if gaps else None,
                        gap_max=round(max(gaps), 1) if gaps else None, loop_lag_ms_max=max(lag) if lag else None),
            tunnel=dict(connected_cards=len(connected()), cards_changed=len(connected()) - cards_at_start,
                        cloudflared_pids_start=pids0, cloudflared_pids_end=pids1, health=health,
                        health_ok=sum(1 for h in health if h == 200), health_total=len(health)),
            downloads=dl, container_cpu_pct=[float(x) for x in stats], process_nice=nice_rows[-1] if nice_rows else "",
            kernel_errors=io.errors[:1], stream_tail="".join(t for _, t in io.stream)[-300:])
    except Exception as exc:  # noqa: BLE001
        report["problems"].append(f"{type(exc).__name__}: {str(exc)[:300]}")
    finally:
        io.halt.set()
        try:
            kc.stop_channels()
        except Exception:  # noqa: BLE001
            pass
        if kernel_proc:
            kernel_proc.terminate()
        else:
            report["container_logs"] = sh(["docker", "logs", "--tail", "15", container]).stdout[-600:]
            sh(["docker", "rm", "-f", container])
        Path(str(out) + ".json").write_text(json.dumps(report, indent=1))
    print(json.dumps(report, indent=1))
    return 0 if not report["problems"] else 1


if __name__ == "__main__":
    sys.exit(main())
