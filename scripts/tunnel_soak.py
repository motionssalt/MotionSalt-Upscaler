"""Exercise the real Colab session lifecycle and authenticated API on an Actions runner."""
import json
import os
import re
import subprocess
import sys
import tempfile
import threading
import time
from pathlib import Path

import requests
from tunnel_smoke import T, ws_check
from msu import colab
from msu.connection import decode_code
from msu.context import Context
FAKE_ENGINE = """
import json
import sys
from pathlib import Path
path = Path(json.loads(sys.stdin.readline())["output"])
with path.open("wb") as f:
    f.write(b"\\xa5" * (1024 * 1024))
    f.truncate(64 * 1024 * 1024)
print(json.dumps({"kind": "log", "message": "Synthetic engine wrote 64 MiB output"}))
print(json.dumps({"kind": "result", "result": {"path": str(path)}}))
"""


class SessionContext(Context):
    def __init__(self, **kwargs):
        super().__init__(**kwargs)
        output = Path(self.content_dir) / 'synthetic-output.bin'
        self.engine.command = [sys.executable, "-u", "-c", FAKE_ENGINE]
        assert self.engine.run("soak-fixture", {"output": str(output)})["path"] == str(output)
        self.jobs.rows['soak'] = {'id': 'soak', 'state': 'completed', '_path': output,
                                  'output': {'filename': output.name, 'mime': 'application/octet-stream'}}


def run(work, report, seconds, binary):
    ready = threading.Event()
    observed = []
    handles = []
    loads = []
    ctx = None

    def opener(port, **kwargs):
        assert not handles, 'opener called after first tunnel'
        kwargs['strategies'] = T.default_chain(kwargs['binary'])[:1]
        t = T.open_tunnel(port, **kwargs)
        handles.append(t)
        return t

    def card(html):
        if 'data-state="connected"' in html:
            observed.append(decode_code(re.search(r'value="(MSU1\.[^"]+)"', html).group(1)))
            ready.set()
        elif 'data-state="error"' in html:
            headline = re.search(r'class="msu-error" role="alert">([^<]*)', html)
            report.append('Colab failure card: ' + (headline.group(1) if headline else 'no headline'))

    def capture(**kwargs):
        nonlocal ctx
        ctx = SessionContext(**kwargs)
        return ctx
    colab.Context = capture

    server = threading.Thread(target=lambda: colab.run(binary=binary, content_dir=work, log_dir=work,
                              display_card=card, opener=opener,
                              timeouts=T.Timeouts(url=30, reach=95, total=130, rounds=1)), daemon=True)
    server.start()
    try:
        assert ready.wait(150), 'No connected card from real Cloudflare HTTP/2 startup'
        code = observed[0]
        base = code['url']
        headers = {'Authorization': 'Bearer ' + code['token']}
        registry = T.Registry(work)
        rows = registry._read()
        assert len(rows) == 1 and 'cloudflared' in rows[0]['marker'], 'Unexpected registered child'
        pid = rows[0]['pid']

        def stable():
            assert server.is_alive() and len(observed) == len(handles) == 1, 'Session ended or card was replaced'
            assert handles[0].url == base and registry._read() == rows and handles[0].alive(), 'URL/PID changed'
            assert all(p.poll() is None for p in loads), 'Synthetic load exited prematurely'

        for _ in range(min(4, os.cpu_count() or 2)):
            loads.append(subprocess.Popen([sys.executable, '-c', 'while True: pass']))
        loads.append(subprocess.Popen(['ffmpeg', '-nostdin', '-loglevel', 'error', '-f', 'lavfi', '-i',
                                      'testsrc2=size=1280x720:rate=60', '-an', '-c:v', 'libx264',
                                      '-threads', '2', '-f', 'null', '-'], stderr=subprocess.DEVNULL))
        report.append(f'Cloudflare HTTP/2; initial cloudflared PID {pid}; synthetic CPU loops + FFmpeg.')
        print("Cloudflare connected; starting loaded samples.", flush=True)
        checks = dict(health=0, websocket=0, range=0)
        failures = dict.fromkeys(checks, 0)
        last_ok = dict.fromkeys(checks, time.monotonic())

        def health():
            status, body, _ = T._get(base + '/api/v1/health', 12, headers=headers)
            assert status == 200 and json.loads(body)['session_id'] == code['id']

        def range_read():
            response = requests.get(base + '/api/v1/jobs/soak/output',
                                    headers={**headers, 'Range': 'bytes=0-1048575'}, timeout=(5, 12))
            assert response.status_code == 206
            assert response.headers['Content-Range'] == 'bytes 0-1048575/67108864'
            assert response.content == b'\xa5' * 1048576

        start = time.monotonic()
        while True:
            stable()
            for name, check in [('health', health), ('websocket', lambda: ws_check(base, code['token'], None)),
                                ('range', range_read)]:
                try:
                    check()
                except Exception as exc:
                    failures[name] += 1
                    report.append(f'{name} sample failed: {type(exc).__name__}')
                    assert time.monotonic() - last_ok[name] < 105, f'{name} did not recover within 105 s'
                else:
                    checks[name] += 1
                    last_ok[name] = time.monotonic()
                stable()
            elapsed = time.monotonic() - start
            if elapsed >= seconds and all(time.monotonic() - t < 45 for t in last_ok.values()):
                assert all(v >= 2 for v in checks.values()), 'Insufficient successful client samples'
                break
            assert elapsed < seconds + 110, 'Client did not recover by end of soak'
            end = time.monotonic() + 12
            while time.monotonic() < end:
                stable()
                time.sleep(1)
        report.append(f'Loaded phase passed: {elapsed:.1f} s loaded; address and PID {pid} stayed unchanged.')
        report.append(f'Passed samples: {checks}; transient failures: {failures}.')
    finally:
        for p in loads:
            p.terminate()
            try:
                p.wait(timeout=5)
            except subprocess.TimeoutExpired:
                p.kill()
                p.wait(timeout=5)
        if ctx and ctx.shutdown_cb:
            ctx.shutdown_cb()
        shutdown_started = time.monotonic()
        server.join(timeout=30)  # keep-alive join (4s), tunnel (3s+), uvicorn (10s), context (5s+)
        report.append(f"Explicit stop waited {time.monotonic() - shutdown_started:.1f}s; Colab thread ended={not server.is_alive()}.")
    assert not server.is_alive(), "Colab thread did not exit within 30s after explicit stop"
    assert not T.Registry(work)._read(), "Tunnel registry not empty after explicit stop"
    report.append("PASS: explicit shutdown completed with no registered tunnel child.")


def main():
    report = ['# Real Cloudflare tunnel loaded soak', '',
              'Fake engine output on GitHub Actions; not a Colab T4 test.', '']
    path = Path(sys.argv[1])
    try:
        with tempfile.TemporaryDirectory(prefix='msu-soak-') as work:
            run(work, report, int(sys.argv[2]), sys.argv[3])
    except Exception as exc:
        # HTTP/websocket exceptions may contain the request URL or bearer token.
        report.append('FAIL: ' + (str(exc) if isinstance(exc, AssertionError) else type(exc).__name__))
        return 1
    finally:
        text = '\n'.join(report) + '\n'
        path.write_text(text)
        print(text, end='')
    return 0


if __name__ == '__main__':
    sys.exit(main())
