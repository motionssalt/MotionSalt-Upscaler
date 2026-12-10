"""Job-like heavy stand-in for the engine worker (same JSONL protocol as engine.worker).

Real-sized frames, an ffmpeg x264 encode child (like the real encoder) and several busy processes
(like tile compositing / model threads) so that far more runnable threads than cores exist.
"""
import json
import multiprocessing as mp
import subprocess
import sys
import time

import numpy as np


def burn(end):
    while time.time() < end:
        pass


def main():
    json.loads(sys.stdin.readline())
    seconds = 40
    end = time.time() + seconds
    wire = sys.stdout
    ff = subprocess.Popen(["ffmpeg", "-nostdin", "-loglevel", "error", "-f", "lavfi", "-i", "testsrc2=size=1280x720:rate=60",
                           "-t", str(seconds), "-an", "-c:v", "libx264", "-threads", "4", "-f", "null", "-"],
                          stderr=subprocess.DEVNULL)
    procs = [mp.Process(target=burn, args=(end,)) for _ in range(3)]
    for p in procs:
        p.start()
    i = 0
    while time.time() < end:
        i += 1
        lr = np.zeros((1080, 1920, 3), dtype=np.uint16)
        hr = np.zeros((2160, 3840, 3), dtype=np.uint16)
        lr[::64] = i
        hr[::64] = i
        wire.write(json.dumps({"kind": "progress", "message": f"Pass 1 frame {i}/999 (1.0%) 0.5s/f ETA 1.0m"}) + "\n")
        wire.flush()
        time.sleep(0.5)
    for p in procs:
        p.join(5)
    ff.terminate()
    wire.write(json.dumps({"kind": "result", "result": {"frames": i}}) + "\n")
    wire.flush()


if __name__ == "__main__":
    main()
