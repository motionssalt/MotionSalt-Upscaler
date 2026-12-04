"""Start and own a tunnel without putting session credentials in its logs."""
import os
import platform
import queue
import re
import shutil
import subprocess
import threading
import time
import urllib.request
from pathlib import Path

URL = re.compile(r"https://[a-z0-9-]+\.trycloudflare\.com\b")
RELEASE = "https://github.com/cloudflare/cloudflared/releases/download/2026.3.0/"


def prepare_cloudflared(path):
    installed = shutil.which("cloudflared")
    if installed:
        return installed
    path = Path(path)
    if path.is_file() and os.access(path, os.X_OK):
        return str(path)
    arch = {"x86_64": "amd64", "aarch64": "arm64"}.get(platform.machine())
    if not arch:
        raise RuntimeError("Unsupported Colab architecture for cloudflared")
    temp = path.with_suffix(".part")
    try:
        with urllib.request.urlopen(RELEASE + "cloudflared-linux-" + arch, timeout=30) as response, temp.open("wb") as f:
            shutil.copyfileobj(response, f)
        temp.chmod(0o700)
        temp.replace(path)
    finally:
        temp.unlink(missing_ok=True)
    return str(path)


class Tunnel:
    def __init__(self, url, close, alive=lambda: True):
        self.url, self.close, self.alive = url, close, alive


def _once(binary, port, timeout, protocol="http2"):
    cmd = [binary, "tunnel", "--url", f"http://127.0.0.1:{port}", "--no-autoupdate"]
    if protocol:
        cmd += ["--protocol", protocol]
    proc = subprocess.Popen(cmd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
    urls = queue.Queue(maxsize=1)
    tail = []

    def drain():
        for line in proc.stdout:
            tail.append(line.rstrip()[-300:])
            del tail[:-12]
            if (match := URL.search(line)) and urls.empty():
                urls.put_nowait(match.group())

    def close():
        if proc.poll() is None:
            proc.terminate()
            try:
                proc.wait(timeout=4)
            except subprocess.TimeoutExpired:
                proc.kill()
                proc.wait()

    threading.Thread(target=drain, daemon=True).start()
    deadline = time.monotonic() + timeout
    try:
        while time.monotonic() < deadline:
            try:
                return Tunnel(urls.get(timeout=0.2), close, lambda: proc.poll() is None)
            except queue.Empty:
                if proc.poll() is not None and urls.empty():
                    time.sleep(0.3)  # let the reader finish the last lines
                    if urls.empty():
                        break
        why = "exited with code %s" % proc.poll() if proc.poll() is not None else "no URL within %ss" % timeout
        raise RuntimeError("Cloudflare did not announce a quick tunnel URL (%s). cloudflared said: %s"
                           % (why, " | ".join(tail[-4:]) or "nothing"))
    except BaseException:
        close()
        raise


def open_quick(binary, port, retries=4, timeout=20, log=print):
    """Try http2, then automatic protocol, with growing pauses (Cloudflare rate-limits quick tunnels)."""
    last = None
    for attempt in range(retries):
        protocol = "http2" if attempt % 2 == 0 else None
        try:
            return _once(binary, port, timeout, protocol)
        except (RuntimeError, OSError) as exc:
            last = exc
            log("Tunnel attempt %d/%d failed: %s" % (attempt + 1, retries, exc))
            if attempt + 1 < retries:
                time.sleep(3 * (attempt + 1))
    raise RuntimeError("Could not open a Cloudflare Quick Tunnel after %d tries. Last error: %s. "
                       "Wait a minute and rerun the cell, or choose ngrok." % (retries, last)) from last


def open_ngrok(token, port):
    from pyngrok import ngrok
    from pyngrok.conf import PyngrokConfig
    cfg = PyngrokConfig(auth_token=token)
    tunnel = ngrok.connect(port, proto="http", bind_tls=True, pyngrok_config=cfg)
    return Tunnel(tunnel.public_url, lambda: ngrok.kill(cfg))
