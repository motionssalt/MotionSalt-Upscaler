import types

import pytest

from msu import setup, weights


def run(tmp_path, failures):
    """failures: how many engine-load commands fail before one succeeds."""
    calls, logs, fetched = [], [], []

    def command(args, **_):
        calls.append(args[-1])
        if len(calls) <= failures:
            raise RuntimeError('exit 1')

    manager = types.SimpleNamespace(command=command, excerpt=['WARNING: engine cannot run on T4'],
                                    log=lambda m, source='setup', level='info': logs.append((level, m)),
                                    ctx=types.SimpleNamespace(content_dir=str(tmp_path)))
    step = setup.LocalSetup.__new__(setup.LocalSetup)
    step.m, step.gpu, step.models = manager, True, tmp_path
    step.fetch_files = fetched.extend
    step.engine_env = dict
    step.engine_load()
    return calls, logs, fetched


def test_good_engine_needs_one_load_that_rejects_onnx(tmp_path):
    calls, _, fetched = run(tmp_path, 0)
    assert len(calls) == 1 and '_USE_ORT' in calls[0] and not fetched


def test_tensorrt_failure_switches_to_the_previous_build(tmp_path):
    calls, _, fetched = run(tmp_path, 1)
    assert len(calls) == 2 and [p[0] for p in fetched] == list(weights.PREVIOUS)


def test_onnx_is_last_resort_and_warns(tmp_path):
    calls, logs, _ = run(tmp_path, 2)
    assert len(calls) == 3 and '_USE_ORT' not in calls[2]
    assert any(level == 'warn' and 'ONNX' in m for level, m in logs)


def test_nothing_loads_is_a_clear_error(tmp_path):
    with pytest.raises(RuntimeError, match='No engine loads'):
        run(tmp_path, 3)


def test_engine_warning_lines_reach_the_log_as_warnings(ctx):
    import sys

    from msu.worker import EngineWorker

    script = ('import json,sys; sys.stdin.read(); '
              'print(json.dumps({"kind":"log","message":"WARNING: using the slow ONNX fallback (x)"})); '
              'print(json.dumps({"kind":"result","result":{}}))')
    seen = []
    ctx.bus.warn = lambda source, stage, message, *a, **k: seen.append(message)
    EngineWorker(ctx, command=[sys.executable, '-c', script]).run('probe', {}, lambda _: None)
    assert seen == ['WARNING: using the slow ONNX fallback (x)']
