import hashlib
import time
import types

import pytest

from msu import setup, weights

SPEED = dict(frames=200, fps=3.5, recent_fps=3.6, bottleneck='inference', bottleneck_label='model',
             stages={}, engine={})


def test_download_plan_lists_files_hashes_and_sources():
    plan = setup.download_plan(setup.WEIGHTS)
    assert [p[0] for p in plan] == sorted(weights.ENGINES) + list(weights.ONNX)
    for name, size, sha, urls in plan:
        assert size > 1_000_000 and len(sha) == 64
        assert urls[0].startswith(weights.MIRROR)
        assert all('token' not in u and '@' not in u for u in urls)
    assert plan[0][3][1].startswith(weights.HF_URL)


class Manager:
    def __init__(self, tmp_path):
        self.ctx = types.SimpleNamespace(content_dir=str(tmp_path))
        self.closed = types.SimpleNamespace(is_set=lambda: False)
        self.logs = []

    def log(self, message, source='setup', level='info'):
        self.logs.append(message)

    def progress(self, *a, **k):
        pass


def fake_get(served):
    class Response:
        def __init__(self, url):
            self.url = url

        def __enter__(self):
            return self

        def __exit__(self, *a):
            return False

        def raise_for_status(self):
            pass

        def iter_content(self, _):
            yield served(self.url)
    return lambda url, **_: Response(url)


def test_corrupted_file_is_replaced_and_bad_source_falls_back(tmp_path, monkeypatch):
    good = b'x' * 100
    plan = [('e.trt', 100, hashlib.sha256(good).hexdigest(), ['https://a.example/e.trt', 'https://b.example/e.trt'])]
    local = setup.LocalSetup(Manager(tmp_path))
    local.models.mkdir(parents=True)
    (local.models / 'e.trt').write_bytes(b'y' * 100)
    monkeypatch.setattr(setup.requests, 'get', fake_get(lambda url: good if 'b.example' in url else b'bad'))
    local.fetch_files(plan)
    assert (local.models / 'e.trt').read_bytes() == good
    assert any('corrupted' in m for m in local.m.logs) and any('a.example' in m for m in local.m.logs)


def test_no_valid_copy_gives_a_clear_retryable_error(tmp_path, monkeypatch):
    local = setup.LocalSetup(Manager(tmp_path))
    monkeypatch.setattr(setup.requests, 'get', fake_get(lambda url: b'bad'))
    with pytest.raises(RuntimeError, match='SHA-256 mismatch'):
        local.fetch_files([('e.trt', 100, '0' * 64, ['https://a.example/e.trt'])])
    assert not list(local.models.iterdir())


def wait(get):
    end = time.monotonic() + 5
    while get()['state'] in ('queued', 'running') and time.monotonic() < end:
        time.sleep(0.02)
    return get()


def test_benchmark_status_and_job_speed(ctx):
    ctx.setup.status = lambda: {'state': 'done'}

    def run(owner, payload, on_event=None, cancellation=None):
        assert payload['op'] == 'benchmark'
        on_event({'kind': 'progress', 'message': 'Benchmark frame 10/200'})
        on_event({'kind': 'speed', 'speed': SPEED})
        return dict(frames=200, width=640, height=360, speed=SPEED)
    ctx.engine.run = run
    ctx.benchmark.start()
    status = wait(ctx.benchmark.status)
    assert status['state'] == 'done' and status['speed']['fps'] == 3.5 and 'bottleneck: model' in status['summary']
