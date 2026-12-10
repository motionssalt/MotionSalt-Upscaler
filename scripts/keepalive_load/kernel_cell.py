# Executed as ONE cell by the driver inside a real ipykernel in the Docker container. It runs the production
# `msu.colab.run` (real uvicorn, real cloudflared) and applies setup-like and job-like load through the
# production code paths (`ctx.setup.command`, `ctx.engine.run`) once the driver says go.
import inspect
import os
import shutil
import sys
import tempfile
import threading
import time
from pathlib import Path

sys.path.insert(0, os.environ["MSU_BACKEND"])
from msu import colab
from msu.context import Context as Real

GO, STOP = "/tmp/load-go", "/tmp/load-stop"
ENGINE = "/scripts/keepalive_load/fake_heavy_engine.py"
BURN = ("import multiprocessing as mp,time\n"
        "def b(end):\n    while time.time()<end: pass\n"
        "if __name__=='__main__':\n    end=time.time()+40\n    ps=[mp.Process(target=b,args=(end,)) for _ in range(3)]\n"
        "    [p.start() for p in ps]\n    [p.join() for p in ps]\n")


class SessionContext(Real):
    def __init__(self, **kw):
        super().__init__(**kw)
        out = Path(self.content_dir) / "fixture.bin"
        with out.open("wb") as f:
            f.truncate(64 * 1024 * 1024)
        self.jobs.rows["soak"] = {"id": "soak", "state": "completed", "_path": out,
                                  "output": {"filename": out.name, "mime": "application/octet-stream"}}
        threading.Thread(target=self._start, daemon=True, name="load-gen").start()

    def _start(self):
        while not os.path.exists(GO):
            time.sleep(0.5)
        threading.Thread(target=self._jobs, daemon=True, name="load-jobs").start()
        threading.Thread(target=self._setup, daemon=True, name="load-setup").start()

    def _jobs(self):
        self.engine.command = [sys.executable, "-u", ENGINE]
        while not os.path.exists(STOP):
            try:
                self.engine.run("load", {})
            except Exception:  # noqa: BLE001
                time.sleep(1)

    def _setup(self):
        while not os.path.exists(STOP):
            target = tempfile.mkdtemp(prefix="pipt-")
            try:
                self.setup.command([sys.executable, "-m", "pip", "install", "-q", "--no-cache-dir", "--target", target,
                                    "numpy", "scipy", "pandas"], timeout=300, check=False)
                if not os.path.exists(STOP):
                    self.setup.command([sys.executable, "-c", BURN], timeout=300, check=False)
            except Exception:  # noqa: BLE001
                time.sleep(1)
            finally:
                shutil.rmtree(target, ignore_errors=True)


colab.Context = SessionContext
kw = dict(content_dir=os.environ.get("MSU_CONTENT", "/content-test"), rv_url="")
kw["log_dir"] = kw["content_dir"] + "/logs"
if os.environ.get("MSU_LOCAL_FAKE_TUNNEL") == "1":  # driver development only: no Cloudflare in the sandbox
    from msu.tunnel import Tunnel
    kw["opener"] = lambda port, **k: Tunnel(f"http://127.0.0.1:{port}", lambda: None, lambda: True, "fake", "Fake provider")
    kw["ensure_binary"] = lambda *a, **k: ("/bin/true", "fake")
if "status_every" in inspect.signature(colab.run).parameters:
    kw["status_every"] = 25.0
colab.run(**kw)
print("CELL FINISHED")
