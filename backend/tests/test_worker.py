import ast
import concurrent.futures
import pathlib
import sys
import threading

import pytest
from msu.context import Context
from msu.worker import EngineWorker, WorkerCancelled, WorkerError

FAKE = '''
import json, time, sys, os
req=json.loads(sys.stdin.readline())
if req['mode']=='crash': os._exit(23)
def emit(kind, **kw): print(json.dumps(dict(kind=kind,**kw)), flush=True)
emit('log', message='Stage: Pass 1 of 2 started')
emit('progress', message='Pass 1 frame 2/4')
emit('log', message='ffmpeg progress: {"frame":"2","progress":"continue"}')
if req['mode']=='long': time.sleep(30)
emit('log', message='Stage: Between-pass lossless resize')
emit('log', message='Stage: Pass 2 of 2 started')
emit('result', result={'path': '/fake/output.mp4'})
'''


def test_protocol_crash_cancel_and_restart(tmp_path):
    ctx = Context(content_dir=str(tmp_path), log_dir=str(tmp_path))
    ctx.engine = engine = EngineWorker(ctx, [sys.executable, '-u', '-c', FAKE])
    ready = threading.Event()
    try:
        with pytest.raises(WorkerError, match='status 23'):
            engine.run('crash', {'mode': 'crash'})
        with concurrent.futures.ThreadPoolExecutor(max_workers=1) as pool:
            f = pool.submit(engine.run, 'job', {'mode': 'long'}, lambda d: ready.set())
            assert ready.wait(3)
            assert not engine.cancel('another_job')
            assert engine.cancel('job')
            with pytest.raises(WorkerCancelled):
                f.result(timeout=5)
        events = []
        assert engine.run('next', {'mode':'normal'}, events.append)['path'].endswith('.mp4')
        assert [e['stage'] for e in events if 'stage' in e] == ['Pass 1 of 2 started', 'Between-pass lossless resize', 'Pass 2 of 2 started']
        assert any(e.get('progress',{}).get('pct') == 50 for e in events)
    finally:
        ctx.close()


def test_numeric_core_unchanged():
    root = pathlib.Path(__file__).resolve().parents[2]
    before = ast.parse((root/'proteus_core.py').read_text())
    after = ast.parse((root/'backend/engine/proteus_core.py').read_text())
    exact = {'set_pass_params','make_feather_mask','reflect_pad','compute_tile_positions','pixel_shuffle_down',
             'build_input','preprocess_frame','compute_resize_dimensions','resize_frame_16bit','apply_recover_original_detail'}
    def methods(tree):
        cls = next(x for x in tree.body if isinstance(x,ast.ClassDef) and x.name == 'MotionSaltUpscaler')
        return {x.name:ast.dump(x) for x in cls.body if isinstance(x,ast.FunctionDef) and x.name in exact}
    assert methods(before).keys() == exact
    assert methods(before) == methods(after)
