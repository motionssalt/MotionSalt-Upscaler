#!/usr/bin/env python3
"""Measure real Cloudflare quick-tunnel POST request body limit using this project's tunnel module."""

import http.server
import json
import socket
import sys
import tempfile
import threading
import time
import traceback
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "backend"))

from msu import tunnel as T
from msu import tunnel_bin as B
from msu.tunnel_diag import RATE_LIMITED, Redactor, TunnelFailure


class UploadEchoHandler(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        self.send_response(401)
        self.send_header("Content-Type", "application/json")
        self.end_headers()
        self.wfile.write(b'{"error":{"code":"unauthorized","message":"missing or wrong token"}}')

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


def open_with_retry(port, binary, tmp, log):
    strat = [s for s in T.default_chain(binary) if s.key == "cloudflared-http2"]
    for delay in (25, 60, None):
        try:
            return T.open_tunnel(
                port,
                strategies=strat,
                binary=binary,
                timeouts=T.Timeouts(url=30, reach=90, total=150, rounds=1),
                redact=Redactor([]),
                registry=T.Registry(tmp),
                log=log,
            )
        except TunnelFailure as exc:
            if delay is None or exc.kind != RATE_LIMITED:
                raise
            log(f"Rate-limited; retrying in {delay}s")
            time.sleep(delay)


def install_public_dns_fallback(target_host: str, out):
    ips = []
    for attempt in range(6):
        ips = T._public_dns(target_host)
        if ips:
            break
        time.sleep(3)
    out(f"public DNS resolved {target_host} -> {ips}")
    orig_getaddrinfo = socket.getaddrinfo

    def patched_getaddrinfo(host, port, family=0, type=0, proto=0, flags=0):
        try:
            res = orig_getaddrinfo(host, port, family, type, proto, flags)
            if res:
                return res
        except socket.gaierror:
            if host != target_host or not ips:
                raise
        p = int(port) if port else 443
        return [(socket.AF_INET, socket.SOCK_STREAM, socket.IPPROTO_TCP, "", (ip, p)) for ip in ips]

    socket.getaddrinfo = patched_getaddrinfo


def main():
    report = Path(sys.argv[1])
    lines = ["# Cloudflare Quick-Tunnel Upload Limit Measurement\n"]

    def out(msg):
        print(msg, flush=True)
        lines.append(msg + "\n")

    tmp = tempfile.mkdtemp(prefix="msu-ul-limit-")
    srv = http.server.ThreadingHTTPServer(("127.0.0.1", 0), UploadEchoHandler)
    port = srv.server_address[1]
    t = threading.Thread(target=srv.serve_forever, daemon=True)
    t.start()
    tunnel = None
    try:
        binary, ver = B.ensure_cloudflared(tmp, log=lambda m: out(f"bin: {m}"))
        out(f"cloudflared: {ver}")
        tunnel = open_with_retry(port, binary, tmp, log=lambda m: out(f"tunnel: {m}"))
        base = tunnel.url
        host = base.split("//", 1)[1].split("/")[0]
        out(f"tunnel opened via {tunnel.label}")
        install_public_dns_fallback(host, out)

        sizes = [
            ("100_MiB_plus_100k", 100 * 1024 * 1024 + 102_400),
            ("105_MiB", 105 * 1024 * 1024),
            ("128_MiB", 128 * 1024 * 1024),
            ("160_MiB", 160 * 1024 * 1024),
            ("220_MiB", 220 * 1024 * 1024),
            ("300_MiB", 300 * 1024 * 1024),
            ("400_MiB", 400 * 1024 * 1024),
            ("512_MiB", 512 * 1024 * 1024),
            ("700_MiB", 700 * 1024 * 1024),
            ("1024_MiB", 1024 * 1024 * 1024),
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
                out(f"- {label} ({size} bytes / {size / (1024*1024):.2f} MiB): HTTP {r.status_code} in {took:.1f}s -> {r.text[:160]}")
            except Exception as exc:
                took = time.monotonic() - t0
                out(f"- {label} ({size} bytes / {size / (1024*1024):.2f} MiB): EXC {type(exc).__name__} in {took:.1f}s: {str(exc)[:160]}")
        return 0
    except Exception as exc:
        out(f"PROBE FAILED: {type(exc).__name__}: {exc}")
        out(traceback.format_exc())
        return 1
    finally:
        if tunnel:
            tunnel.close()
        srv.shutdown()
        report.write_text("".join(lines))


if __name__ == "__main__":
    sys.exit(main())
