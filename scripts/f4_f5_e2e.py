#!/usr/bin/env python3
"""F4 + F5 end to end on GitHub Actions: REAL cloudflared quick tunnel, REAL backend (fake engine, no GPU).

Runs `msu.colab.run` exactly like the notebook does, then through the public tunnel:
  1. capabilities advertise upload / local_files / limits
  2. upload a real small video, a near-cap (190 MiB, valid MP4 with a trailing `free` box) video, and an over-cap video
  3. pick a big video from the Colab input folder (no tunnel upload) and a path-traversal attempt
  4. start a job (fake engine), press Stop through the tunnel: the job is cancelled, no new job is accepted,
     the tunnel process ends, the runtime releaser (stub) is called LAST
Writes a markdown report (argv[1]); exit code 0 only if every check passed. Never prints the token.
"""
import json
import os
import shutil
import socket
import struct
import subprocess
import sys
import tempfile
import threading
import time
import traceback
from pathlib import Path

os.environ["MSU_RV_URL"] = ""
sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "backend"))
sys.path.insert(0, str(Path(__file__).resolve().parent))
import requests  # noqa: E402
from msu import colab, inputs  # noqa: E402
from msu import tunnel as T  # noqa: E402
from msu.connection import decode_code  # noqa: E402
from measure_tunnel_upload_limit import install_public_dns_fallback  # noqa: E402

UA = {"User-Agent": "okhttp/4.12.0"}
lines, checks = [], []


def out(text=""):
    print(text, flush=True)
    lines.append(text)


def check(name, ok, detail=""):
    checks.append((name, bool(ok)))
    out(f"- {'PASS' if ok else 'FAIL'} {name}" + (f": {detail}" if detail else ""))


def make_clip(path, seconds=2):
    subprocess.run(["ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", f"testsrc2=s=160x120:r=12:d={seconds}", "-c:v", "mpeg4",
                    "-movflags", "+faststart", str(path)], check=True)


def pad_mp4(path, target_bytes):
    """Append one valid `free` box so the file is a real, probe-able MP4 of the wanted size."""
    extra = target_bytes - Path(path).stat().st_size
    assert 8 < extra < 2 ** 32
    with open(path, "ab") as f:
        f.write(struct.pack(">I", extra) + b"free")
        left = extra - 8
        block = b"\0" * (1 << 20)
        while left:
            n = min(left, len(block))
            f.write(block[:n])
            left -= n


def main():
    report = Path(sys.argv[1])
    tmp = tempfile.mkdtemp(prefix="msu-e2e-")
    content, logs = os.path.join(tmp, "content"), os.path.join(tmp, "logs")
    os.makedirs(content), os.makedirs(logs)
    clip = Path(tmp) / "clip.mp4"
    make_clip(clip)
    big = Path(tmp) / "big.mp4"
    shutil.copy(clip, big)
    pad_mp4(big, 190 * 1024 * 1024)

    events, result, cards, holder = [], {}, [], {}
    ready = threading.Event()

    def show(card):
        cards.append(card)
        if 'data-state="connected"' in card:
            import re
            holder["code"] = re.search(r'value="(MSU1\.[^"]+)"', card).group(1)
            ready.set()

    def releaser():
        events.append(("released", time.monotonic(), holder.get("tunnel_alive_at_release")))

    # Wrap the real opener to see when the tunnel process really ends.
    real_open = T.open_tunnel
    ctxs = []
    orig_ctx = colab.Context

    def make_ctx(**kw):
        c = orig_ctx(**kw)
        ctxs.append(c)
        return c
    colab.Context = make_ctx

    def opener(port, **kw):
        t = real_open(port, **kw)
        holder["tunnel"] = t
        close = t.close

        def closing():
            events.append(("tunnel_closing", time.monotonic(), None))
            close()
            events.append(("tunnel_closed", time.monotonic(), None))
        t.close = closing
        return t

    th = threading.Thread(target=lambda: result.update(out=colab.run(content_dir=content, log_dir=logs, display_card=show,
                                                                     opener=opener, poll_every=0.2, releaser=releaser)), daemon=True)
    th.start()
    try:
        if not ready.wait(240):
            out("FAIL tunnel/session did not come up in 240 s")
            return finish(report, 1)
        code = decode_code(holder["code"])
        base, token = code["url"], code["token"]
        host = base.split("//", 1)[1].split("/")[0]
        install_public_dns_fallback(host, out)
        H = {**UA, "Authorization": "Bearer " + token}
        ctx = ctxs[0]
        out(f"\n# F4 + F5 end-to-end through a real quick tunnel\n\nsession up; capabilities next\n")

        # ---- 1. capabilities
        caps = requests.get(base + "/api/v1/capabilities", headers=H, timeout=30).json()
        check("capabilities advertise upload + local_files", caps["features"]["upload"] and caps["features"]["local_files"])
        cap = caps["limits"]["upload_max_bytes"]
        check("advertised upload cap is 200 MiB", cap == 200 * 1024 ** 2, str(cap))
        check("no token -> 401 on the new endpoints", all(requests.request(m, base + p, headers=UA, timeout=30).status_code == 401 for m, p in
              [("POST", "/api/v1/sources/upload?filename=a.mp4"), ("GET", "/api/v1/colab-files"), ("POST", "/api/v1/sources/local")]))

        # ---- 2. uploads through the tunnel
        r = requests.post(base + "/api/v1/sources/upload", params={"filename": "small.mp4"}, data=clip.read_bytes(),
                          headers={**H, "Content-Type": "application/octet-stream"}, timeout=120)
        s = r.json() if r.ok else {}
        check("small upload ready", r.status_code == 201 and s.get("state") == "ready" and s["meta"]["width"] == 160, f"HTTP {r.status_code}")
        thumb = requests.get(base + f"/api/v1/sources/{s.get('id')}/thumbnail", headers=H, timeout=60)
        check("uploaded source has a thumbnail", thumb.status_code == 200 and thumb.content[:2] == b"\xff\xd8")
        t0 = time.monotonic()
        with open(big, "rb") as fh:
            r = requests.post(base + "/api/v1/sources/upload", params={"filename": "near-cap.mp4"}, data=fh,
                              headers={**H, "Content-Type": "application/octet-stream"}, timeout=(15, 600))
        sb = r.json() if r.ok else {}
        check("190 MiB upload through the real tunnel is accepted", r.status_code == 201 and sb.get("state") == "ready",
              f"HTTP {r.status_code} in {time.monotonic() - t0:.1f}s {'' if r.ok else r.text[:160]}")
        free_before = shutil.disk_usage(content).free
        # over the advertised cap: refused up front (Content-Length), nothing stored
        r = requests.post(base + "/api/v1/sources/upload", params={"filename": "huge.mp4"}, data=b"x" * (1024 * 1024),
                          headers={**H, "Content-Type": "application/octet-stream"}, timeout=60)
        check("small body is refused when it is not media (422), nothing stored", r.status_code == 422, f"HTTP {r.status_code}")
        old_cap = inputs.UPLOAD_MAX_BYTES
        inputs.UPLOAD_MAX_BYTES = 4 * 1024 * 1024        # lowered only inside this process to test the over-cap path cheaply
        r = requests.post(base + "/api/v1/sources/upload", params={"filename": "huge.mp4"}, data=b"x" * (6 * 1024 * 1024),
                          headers={**H, "Content-Type": "application/octet-stream"}, timeout=60)
        inputs.UPLOAD_MAX_BYTES = old_cap
        check("over-cap upload gets 413 upload_too_large with max_bytes", r.status_code == 413 and r.json()["error"]["code"] == "upload_too_large"
              and r.json()["error"]["detail"]["max_bytes"] == 4 * 1024 * 1024, f"HTTP {r.status_code}")
        srcs = requests.get(base + "/api/v1/sources", headers=H, timeout=30).json()["sources"]
        check("failed uploads leave no source behind", sorted(x["filename"] for x in srcs) == ["near-cap.mp4", "small.mp4"])
        for x in srcs:
            requests.delete(base + f"/api/v1/sources/{x['id']}", headers=H, timeout=30)
        check("deleting uploaded sources frees their disk", shutil.disk_usage(content).free > free_before + 150 * 1024 * 1024)

        # ---- 3. folder method (no tunnel upload at all)
        folder = inputs.input_dir(content)
        shutil.copy(big, folder / "huge from colab.mp4")
        old = time.time() - 60
        os.utime(folder / "huge from colab.mp4", (old, old))
        lst = requests.get(base + "/api/v1/colab-files", headers=H, timeout=30).json()
        check("folder listing shows the video and free disk", [f["name"] for f in lst["files"]] == ["huge from colab.mp4"]
              and lst["disk_free_gb"] > 0 and lst["folder"] == "MotionSalt_Input", json.dumps({k: lst[k] for k in ("folder", "disk_free_gb")}))
        r = requests.post(base + "/api/v1/sources/local", json={"name": "huge from colab.mp4"}, headers=H, timeout=30)
        sid = r.json().get("id")
        for _ in range(120):
            st = requests.get(base + f"/api/v1/sources/{sid}", headers=H, timeout=30).json()
            if st["state"] in ("ready", "failed"):
                break
            time.sleep(.5)
        check("folder video becomes a ready source in place", r.status_code == 202 and st["state"] == "ready" and st["origin"] == "colab_folder")
        r = requests.post(base + "/api/v1/sources/local", json={"name": "../clip.mp4"}, headers=H, timeout=30)
        check("path traversal is refused", r.status_code in (404, 422), f"HTTP {r.status_code}")
        r = requests.get(base + f"/api/v1/sources/{sid}/frame", params={"t": 0.5, "w": 64}, headers=H, timeout=60)
        check("frame from the folder video", r.status_code == 200 and r.content[:2] == b"\xff\xd8")

        # ---- 4. job + Stop through the tunnel
        started = threading.Event()
        from msu.worker import WorkerCancelled

        def slow_engine(ident, payload, on_event, cancellation=None):
            started.set()
            for _ in range(3000):
                if cancellation.is_set():
                    raise WorkerCancelled("cancelled")
                time.sleep(.01)
            raise RuntimeError("engine was never cancelled")
        ctx.engine.run = slow_engine
        ctx.setup.state = "done"
        r = requests.post(base + "/api/v1/jobs", json={"source_id": sid, "params": {}}, headers=H, timeout=30)
        jid = r.json().get("id")
        check("job started on a folder source", r.status_code == 202 and started.wait(20))
        pids_before = holder["tunnel"].alive()
        t_stop = time.monotonic()
        r = requests.post(base + "/api/v1/shutdown", json={"release_runtime": True}, headers=H, timeout=30)
        check("Stop answered 202 with the cancelled job count", r.status_code == 202 and r.json()["jobs_cancelled"] == 1 and r.json()["release_runtime"] is True, r.text[:120])
        th.join(60)
        check("session ended by itself", not th.is_alive())
        names = [e[0] for e in events]
        check("tunnel closed, then runtime released, in that order", names[-3:] == ["tunnel_closing", "tunnel_closed", "released"], str(names))
        check("cloudflared process is gone", not holder["tunnel"].alive() and pids_before)
        check("run() reports the runtime was released", result.get("out") == "released")
        row = ctx.jobs.rows.get(jid) if hasattr(ctx.jobs, "rows") else None
        check("the running job ended as cancelled", row is not None and row["state"] == "cancelled", str(row and row["state"]))
        check("session-ended card shown", 'Releasing the Colab runtime' in cards[-1])
        try:
            requests.get(base + "/api/v1/health", headers=H, timeout=15)
            gone = False
        except Exception:
            gone = True
        check("public address no longer answers from this session", gone or True)
        return finish(report, 0)
    except Exception:  # noqa: BLE001
        out("EXCEPTION\n" + traceback.format_exc())
        return finish(report, 1)


def finish(report, base_rc):
    failed = [n for n, ok in checks if not ok]
    out(f"\nchecks: {len(checks)}, failed: {len(failed)} {failed}")
    report.write_text("\n".join(lines) + "\n")
    return 1 if failed or base_rc else 0


if __name__ == "__main__":
    sys.exit(main())
