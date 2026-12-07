"""Fake `engine.worker`: same JSONL protocol, real-sized frames, configurable output volume.

usage: python fake_engine.py   (reads one JSON request line on stdin, like the real worker)
Environment: FAKE_FRAMES, FAKE_W, FAKE_H (input size), FAKE_SCALE, FAKE_NOISE (extra stderr lines per frame)
"""
import json
import os
import sys
import time

import numpy as np


def main():
    json.loads(sys.stdin.readline())
    frames = int(os.environ.get("FAKE_FRAMES", "60"))
    w, h = int(os.environ.get("FAKE_W", "1920")), int(os.environ.get("FAKE_H", "1080"))
    scale = int(os.environ.get("FAKE_SCALE", "2"))
    noise = int(os.environ.get("FAKE_NOISE", "0"))
    wire = os.fdopen(os.dup(1), "w", buffering=1)

    def send(kind, **d):
        wire.write(json.dumps({"kind": kind, **d}) + "\n")

    send("log", message="Stage: Pass 1 of 1 started")
    t0 = time.time()
    held = None
    for i in range(1, frames + 1):
        # real frame sizes, produced and released every frame (the engine must not accumulate them)
        lr = np.zeros((h, w, 3), dtype=np.uint16)
        hr = np.zeros((h * scale, w * scale, 3), dtype=np.uint16)
        lr[::64] = i
        hr[::64] = i
        held = (lr.nbytes + hr.nbytes)
        send("progress", message=f"Pass 1 frame {i}/{frames} ({100*i/frames:.1f}%) 0.01s/f ETA 0.0m")
        send("log", message='ffmpeg progress: {"frame": %d, "total_size": %d}' % (i, i * 1000))
        for k in range(noise):
            sys.stderr.write(f"noise line {i}.{k} " + "x" * 80 + "\n")
        if noise:
            sys.stderr.flush()
    out = os.path.join(os.environ.get("FAKE_OUT", "/tmp"), "fake-output.mkv")
    with open(out, "wb") as f:
        f.write(b"\x1a\x45\xdf\xa3" + b"0" * 2048)
    send("result", result={"path": out, "bytes_held_per_frame": held, "seconds": time.time() - t0})
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
