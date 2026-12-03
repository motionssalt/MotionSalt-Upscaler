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


def _once(binary, port, timeout):
    proc = subprocess.Popen([binary, "tunnel", "--url", f"http://127.0.0.1:{port}",
                             "--protocol", "http2", "--no-autoupdate"], stdout=subprocess.DEVNULL,
                            stderr=subprocess.PIPE, text=True)
    urls = queue.Queue(maxsize=1)

    def drain():
        for line in proc.stderr:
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
        while time.monotonic() < deadline and proc.poll() is None:
            try:
                return Tunnel(urls.get(timeout=0.2), close, lambda: proc.poll() is None)
            except queue.Empty:
                pass
        raise RuntimeError("Cloudflare did not announce a quick tunnel URL")
    except BaseException:
        close()
        raise


def open_quick(binary, port, retries=2, timeout=18):
    for attempt in range(retries):
        try:
            return _once(binary, port, timeout)
        except (RuntimeError, OSError) as exc:
            if attempt + 1 == retries:
                raise RuntimeError("Could not open a Cloudflare Quick Tunnel. Rerun the cell or choose ngrok.") from exc


def open_ngrok(token, port):
    from pyngrok import ngrok
    from pyngrok.conf import PyngrokConfig
    cfg = PyngrokConfig(auth_token=token)
    tunnel = ngrok.connect(port, proto="http", bind_tls=True, pyngrok_config=cfg)
    return Tunnel(tunnel.public_url, lambda: ngrok.kill(cfg))
