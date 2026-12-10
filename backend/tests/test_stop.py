"""F5: the one Stop. Cancels work, blocks new jobs, ends the session in order and releases the Colab runtime last."""
import re
import shutil
import threading
import time
from pathlib import Path

import pytest
import requests

from msu import colab
from msu.worker import WorkerCancelled
from test_colab import SECRET, Harness, h, state_of  # noqa: F401  (h is a fixture)
from test_jobs import poll
from test_sources import await_state, source_api  # noqa: F401


def start_job_with_slow_engine(ctx, api):
    source = api.post('/api/v1/sources', json={'url': 'https://example.com/clip.mp4'}).json()['id']
    assert await_state(api, '/api/v1/sources/' + source)['state'] == 'ready'
    ctx.setup.state = 'done'
    started = threading.Event()

    def run(ident, payload, on_event, cancellation=None):
        started.set()
        for _ in range(1000):
            if cancellation.is_set():
                raise WorkerCancelled('cancelled')
            time.sleep(.01)
        out = Path(payload['output_dir']) / 'result.mp4'
        shutil.copyfile(payload['source'], out)
        return {'path': str(out)}
    ctx.engine.run = run
    return source, started


def test_stop_cancels_running_and_queued_jobs_blocks_new_ones_and_is_idempotent(source_api):
    ctx, api = source_api
    source, started = start_job_with_slow_engine(ctx, api)
    stops = []
    ctx.shutdown_cb = lambda: stops.append(time.monotonic())
    first = api.post('/api/v1/jobs', json={'source_id': source}).json()['id']
    assert started.wait(3)
    second = api.post('/api/v1/jobs', json={'source_id': source}).json()['id']
    r = api.post('/api/v1/shutdown')            # old apps send no body: that still releases the runtime
    assert r.status_code == 202
    assert r.json() == {'state': 'stopping', 'jobs_cancelled': 2, 'release_runtime': True}
    assert poll(api, '/api/v1/jobs/' + first, {'cancelled', 'failed'})['state'] == 'cancelled'
    assert poll(api, '/api/v1/jobs/' + second, {'cancelled'})['state'] == 'cancelled'
    late = api.post('/api/v1/jobs', json={'source_id': source})
    assert late.status_code == 409 and 'stopping' in late.json()['error']['message']
    again = api.post('/api/v1/shutdown', json={'release_runtime': True})
    assert again.status_code == 202 and again.json()['jobs_cancelled'] == 0
    deadline = time.monotonic() + 3
    while not stops and time.monotonic() < deadline:
        time.sleep(.02)
    assert len(stops) == 1, 'the stop must fire exactly once, after the reply was sent'


def test_stop_can_leave_the_runtime_alone(source_api):
    ctx, api = source_api
    ctx.shutdown_cb = lambda: None
    r = api.post('/api/v1/shutdown', json={'release_runtime': False})
    assert r.status_code == 202 and r.json()['release_runtime'] is False
    assert ctx.stopping and ctx.release_runtime is False


def test_stop_requires_auth_and_a_local_session_says_unsupported(source_api):
    ctx, api = source_api
    from fastapi.testclient import TestClient
    assert TestClient(api.app).post('/api/v1/shutdown').status_code == 401
    assert api.post('/api/v1/shutdown').status_code == 501     # no shutdown_cb outside colab.run


# ---- the whole ordered shutdown through colab.run ------------------------------------------------------------
def run_session(h, releaser, body=None, wait_card=None):
    """Runs colab.run in a thread, presses Stop through the real local server, returns (events, result)."""
    events, result = [], {}
    conn = threading.Event()

    def opener(port, **kw):
        h.port = port
        t = h.tunnel(port)
        orig = t.close
        t.close = lambda: (events.append('tunnel_closed'), orig())[1]
        return t

    def on_card(card):
        if state_of(card) == 'connected':
            conn.set()
    h.hooks.append(on_card)

    def rel():
        events.append('released')
        return releaser()

    worker = threading.Thread(target=lambda: result.update(out=h.run(opener=opener, poll_every=0.01, releaser=rel)), daemon=True)
    worker.start()
    assert conn.wait(15)
    r = requests.post(f'http://127.0.0.1:{h.port}/api/v1/shutdown', headers={'Authorization': 'Bearer ' + SECRET},
                      json=body, timeout=5) if body is not None else \
        requests.post(f'http://127.0.0.1:{h.port}/api/v1/shutdown', headers={'Authorization': 'Bearer ' + SECRET}, timeout=5)
    assert r.status_code == 202
    worker.join(20)
    assert not worker.is_alive()
    return events, result, r.json()


def test_stop_ends_session_in_order_and_releases_the_runtime_last(h):
    events, result, reply = run_session(h, lambda: None)
    assert reply['release_runtime'] is True
    assert events == ['tunnel_closed', 'released'], events          # tunnel first, runtime release strictly last
    assert result['out'] == 'released'
    assert h.states[-1] == 'stopped' and 'Releasing the Colab runtime' in h.cards[-1]
    ctx = h.contexts[0]
    assert ctx.stopping and ctx.release_runtime


def test_stop_without_release_never_calls_the_releaser(h):
    events, result, reply = run_session(h, lambda: None, body={'release_runtime': False})
    assert reply['release_runtime'] is False
    assert events == ['tunnel_closed'] and result['out'] is None


def test_outside_colab_nothing_is_released_and_the_card_says_so(h):
    def not_colab():
        raise ImportError('google.colab')
    events, result, _ = run_session(h, not_colab)
    assert result['out'] == 'unavailable' and 'not a Colab runtime' in h.cards[-1]


def test_failed_release_tells_the_user_to_disconnect_manually(h):
    def boom():
        raise RuntimeError('api changed')
    events, result, _ = run_session(h, boom)
    assert result['out'] == 'failed'
    assert 'Disconnect and delete runtime' in h.cards[-1] and 'did not release' in h.cards[-1]


def test_release_runtime_helper_never_raises():
    assert colab.release_runtime(lambda: None) == 'released'
    assert colab.release_runtime(lambda: (_ for _ in ()).throw(ImportError())) == 'unavailable'
    assert colab.release_runtime(lambda: (_ for _ in ()).throw(ValueError('x'))) == 'failed'
    # real default outside Colab: google.colab is not installed
    assert colab.release_runtime() == 'unavailable'
