import sys
import threading
import time

from fastapi.testclient import TestClient
from msu.context import Context
from msu.server import create_app
from msu.setup import STEPS


def test_setup_retry_and_idempotency(tmp_path):
    ctx = Context(content_dir=str(tmp_path), log_dir=str(tmp_path), heartbeat_interval=.08)
    calls = []
    entering = threading.Event()
    release = threading.Event()

    def run(key):
        calls.append(key)
        if key == 'dependencies' and calls.count(key) == 1:
            ctx.setup.command([sys.executable, '-c', 'print("compile failed"); raise SystemExit(7)'])
        if key == 'weights':
            entering.set()
            assert release.wait(3)
        if key == 'pip_cache':
            return 'cached'

    ctx.setup.runner = run
    headers = {'Authorization': f'Bearer {ctx.token}'}
    try:
        with TestClient(create_app(ctx)) as client:
            assert client.get('/api/v1/setup/status').status_code == 401
            assert client.post('/api/v1/setup/start', headers=headers).status_code == 202
            ctx.setup.thread.join(4)
            failed = client.get('/api/v1/setup/status', headers=headers).json()
            assert failed['state'] == 'failed'
            assert failed['steps'][1]['state'] == 'skipped'
            assert 'compile failed' in failed['steps'][2]['error']['log_excerpt']
            assert client.post('/api/v1/setup/retry', json={'step':'bad'}, headers=headers).status_code == 422
            assert client.post('/api/v1/setup/retry', headers=headers).status_code == 202
            assert entering.wait(2)
            assert client.post('/api/v1/setup/start', headers=headers).status_code == 409
            time.sleep(.32)
            beats = [e for e in ctx.bus.since(0) if e['kind'] == 'heartbeat' and e['data']['stage'] == 'weights']
            assert len(beats) >= 2 and max(b['ts'] - a['ts'] for a,b in zip(beats, beats[1:])) < 5
            release.set()
            ctx.setup.thread.join(3)
            done = client.post('/api/v1/setup/start', headers=headers).json()
            assert done['state'] == 'done' and done['percent'] == 100
            assert done['steps'][-1]['state'] == 'skipped'
            assert calls == list(STEPS)[:3] + list(STEPS)[2:-1]
    finally:
        release.set()
        ctx.close()
