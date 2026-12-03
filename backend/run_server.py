#!/usr/bin/env python3
"""Dev/test entry point: starts the API locally (no tunnel).  python backend/run_server.py --port 8000"""
import argparse
import os
import sys
import time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

from msu.context import Context  # noqa: E402
from msu.launcher import start_server  # noqa: E402
from msu.connection import encode_code  # noqa: E402

if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("--port", type=int, default=None)
    ap.add_argument("--log-dir", default="/tmp/msu-logs")
    a = ap.parse_args()
    ctx = Context(log_dir=a.log_dir, content_dir="/tmp")
    h = start_server(ctx, port=a.port)
    print("connection code:", encode_code(f"http://127.0.0.1:{h.port}", ctx.token, ctx.session_id))
    while True:
        time.sleep(3600)
