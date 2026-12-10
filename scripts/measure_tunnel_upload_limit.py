#!/usr/bin/env python3
"""Measure real Cloudflare quick-tunnel POST request body limit using this project's tunnel module."""
import http.server
import json
import os
import socket
import sys
import tempfile
import threading
import time
import urllib.error
import urllib.request
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "backend"))
from msu import tunnel as T
from msu import tunnel_bin as B
from msu.tunnel_diag import Redactor


class UploadEchoHandler(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.end_headers()
        self.wfile.write(b'{"ok":true}')

    def do_POST(self):
        length = int(self.headers.get("Content-Length", "0"))
        read_total = 0
        while read_total < length:
            chunk = self.rfile.read(min(1024 * 1024, length - read_total))
            if not chunk:
                break
            read_total += len(chunk)
        body = json.dumps({"received": read_total}).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, fmt, *args):
        return


class StreamPayload:
    def __init__(self, total_bytes: int, chunk_size: int = 1024 * 1024):
        self.total = total_bytes
        self.sent = 0
        self.block = b"M" * chunk_size

    def __len__(self):
        return self.total

    def read(self, n: int = -1):
        if self.sent >= self.total:
            return b""
        take = self.total - self.sent if n < 0 else min(n, self.total - self.sent, len(self.block))
        self.sent += take
        return self.block[:take]


def main():
    report = Path(sys.argv[1])
    lines = ["# Cloudflare Quick-Tunnel Upload Limit Measurement\n"]
    tmp = tempfile.mkdtemp(prefix="msu-ul-limit-")
    srv = http.server.ThreadingHTTPServer(("127.0.0.1", 0), UploadEchoHandler)
    port = srv.server_address[1]
    t = threading.Thread(target=srv.serve_forever, daemon=True)
    t.start()
    tunnel = None
    try:
        binary, ver = B.ensure_cloudflared(tmp, log=lambda m: print("bin:", m, flush=True))
        lines.append(f"cloudflared: {ver}\n")
        strat = [s for s in T.default_chain(binary) if s.key == "cloudflared-http2"]
        tunnel = T.open_tunnel(
            port,
            strategies=strat,
            binary=binary,
            timeouts=T.Timeouts(url=30, reach=90, total=150, rounds=1),
            redact=Redactor([]),
            registry=T.Registry(tmp),
            log=lambda m: print("tunnel:", m, flush=True),
        )
        base = tunnel.url
        lines.append(f"tunnel opened via {tunnel.label}\n")
        sizes = [
            ("50_MB", 50_000_000),
            ("85_MiB", 85 * 1024 * 1024),
            ("95_MB", 95_000_000),
            ("100_MB_minus_1k", 99_999_000),
            ("100_MB_plus_100k", 100_100_000),
            ("100_MiB_minus_1k", 100 * 1024 * 1024 - 1024),
            ("100_MiB_plus_100k", 100 * 1024 * 1024 + 102_400),
        ]
        import requests
        for label, size in sizes:
            t0 = time.monotonic()
            try:
                r = requests.post(
                    f"{base}/upload-test",
                    data=StreamPayload(size),
                    headers={"Content-Type": "application/octet-stream", "User-Agent": "okhttp/4.12.0"},
                    timeout=(15, 180),
                )
                took = time.monotonic() - t0
                msg = f"- {label} ({size} bytes / {size / (1024*1024):.2f} MiB): HTTP {r.status_code} in {took:.1f}s -> {r.text[:160]}"
            except Exception as exc:
                took = time.monotonic() - t0
                msg = f"- {label} ({size} bytes / {size / (1024*1024):.2f} MiB): EXC {type(exc).__name__} in {took:.1f}s: {str(exc)[:160]}"
            print(msg, flush=True)
            lines.append(msg + "\n")
    finally:
        if tunnel:
            tunnel.close()
        srv.shutdown()
        report.write_text("".join(lines))
    return 0


if __name__ == "__main__":
    sys.exit(main())
