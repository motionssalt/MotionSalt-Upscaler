"""CPU equivalence of the device path against the numpy reference (the frozen engine's own methods)."""
import ast
import contextlib
import pathlib
import types

import numpy as np
import pytest

torch = pytest.importorskip('torch')
cv2 = pytest.importorskip('cv2')

from engine.proteus_core import MotionSaltUpscaler as M  # noqa: E402
from engine.runners import TrtRunner  # noqa: E402
from engine.tensor_core import (CpuDetail, TensorCore, float_to_int16, space_to_depth,  # noqa: E402
                                upsample_bicubic)

LEGACY = pathlib.Path(__file__).resolve().parents[2] / 'proteus_core.py'
SLIDERS = dict(anti_alias_deblur=-50, reduce_noise=100, recover_details=79, dehalo=65, sharpen=5,
               revert_compression=100, recover_original=0)


def legacy_class():
    """The frozen numpy engine, taken from the legacy file without its GPU imports."""
    tree = ast.parse(LEGACY.read_text())
    cls = next(x for x in tree.body if isinstance(x, ast.ClassDef) and x.name == 'MotionSaltUpscaler')
    ns = {}
    exec('import numpy as np, cv2, math, time, os, subprocess, json, threading, shutil', ns)
    exec(compile(ast.Module(body=[cls], type_ignores=[]), str(LEGACY), 'exec'), ns)
    return ns['MotionSaltUpscaler']


def fake_model(x, scale):
    """Deterministic, uses every input channel group, goes outside [0,1] sometimes."""
    cur, params, prev, packed = x[..., :3], x[..., 3:9], x[..., 9:12], x[..., 12:]
    base = cur * 0.7 + prev * 0.2 + params.mean(-1, keepdims=True) * 0.1
    hr = np.repeat(np.repeat(base, scale, axis=1), scale, axis=2)
    n, h, w, _ = packed.shape
    up = packed.reshape(n, h, w, scale, scale, 3).transpose(0, 1, 3, 2, 4, 5).reshape(n, h * scale, w * scale, 3)
    return (hr * 0.6 + up * 0.5 - 0.02).astype(np.float32)


class Runner:
    def __init__(self, th, tw, scale):
        self.scale = scale
        self.input = torch.zeros((1, th, tw, {1: 15, 2: 24}[scale]))

    def run(self):
        return torch.from_numpy(np.ascontiguousarray(fake_model(self.input.numpy(), self.scale)))


def build(scale, th, tw, ov, recover=0, gpu_detail=True):
    Legacy = legacy_class()
    ref = Legacy.__new__(Legacy)
    ref.SCALE, ref.TILE_H, ref.TILE_W, ref.OVERLAP = scale, th, tw, ov
    ref.log = lambda *_: None
    ref.IS_IMAGE_INPUT, ref._USE_ORT, ref._NP_IO_DTYPE = False, True, np.float32
    ref.input_name = 'x'
    ref.ort_sess = types.SimpleNamespace(run=lambda _o, feed: [fake_model(feed['x'], scale)])
    ref.FULL_FEATHER_MASK = Legacy.make_feather_mask(th * scale, tw * scale, ov * scale)
    ref.set_pass_params(dict(SLIDERS, recover_original=recover))
    ref.prev_lr = ref.prev_hr = None
    core = TensorCore(Runner(th, tw, scale), scale, ov, M.make_feather_mask, M.compute_tile_positions,
                      gpu_detail=gpu_detail)
    core.set_sliders([ref.INJECT_OVERLAY[i] for i in range(3, 9)], recover)
    return ref, core


def frames(h, w, n=3):
    rng = np.random.default_rng(h * 1000 + w)
    return [rng.integers(0, 65536, (h, w, 3), dtype=np.uint16) for _ in range(n)]


def run_both(ref, core, frame):
    want = ref.process_frame(frame)
    lr = torch.from_numpy(frame.astype(np.float32) / 65535.0)
    got = float_to_int16(core.process(lr)).numpy().view(np.uint16)
    return want.astype(np.int32), got.astype(np.int32)


SIZES = [(37, 53), (48, 64), (96, 128), (5, 7), (48, 200), (130, 40)]  # odd, exact, multiple, tiny, strips


@pytest.mark.parametrize('scale', [1, 2])
@pytest.mark.parametrize('h,w', SIZES)
def test_frames_match_reference(scale, h, w):
    ref, core = build(scale, 48, 64, 16)
    for frame in frames(h, w):  # first-frame refinement, then temporal state
        want, got = run_both(ref, core, frame)
        assert want.shape == got.shape
        assert np.abs(want - got).max() <= 2


@pytest.mark.parametrize('scale', [1, 2])
@pytest.mark.parametrize('gpu_detail', [True, False])
def test_detail_recovery_matches(scale, gpu_detail):
    for h, w in [(21, 34), (6, 9)]:
        ref, core = build(scale, 48, 64, 16, recover=70, gpu_detail=gpu_detail)
        for frame in frames(h, w, 2):
            want, got = run_both(ref, core, frame)
            assert np.abs(want - got).max() <= 16  # 2.5e-4 of full scale: float resampling


def test_weights_cached_per_size_and_sliders_updated_in_place():
    ref, core = build(2, 48, 64, 16)
    first, second = frames(96, 128, 2)
    run_both(ref, core, first)
    weights = dict(core._weights)
    pointer = core.sliders.data_ptr()
    new = dict(SLIDERS, sharpen=90, anti_alias_deblur=100)
    ref.set_pass_params(new)
    core.set_sliders([ref.INJECT_OVERLAY[i] for i in range(3, 9)])
    want, got = run_both(ref, core, second)
    assert np.abs(want - got).max() <= 2
    assert core.sliders.data_ptr() == pointer
    assert core._weights.keys() == weights.keys() and all(core._weights[k] is v for k, v in weights.items())


@pytest.mark.parametrize('scale', [1, 2])
def test_space_to_depth_and_bicubic_match(scale):
    x = np.random.default_rng(1).random((12, 18, 3), dtype=np.float32)
    np.testing.assert_array_equal(space_to_depth(torch.from_numpy(x), scale).numpy(), M.pixel_shuffle_down(x, scale))
    want = cv2.resize(x, (18 * scale, 12 * scale), interpolation=cv2.INTER_CUBIC)
    np.testing.assert_allclose(upsample_bicubic(torch.from_numpy(x), scale).numpy(), want, atol=2e-5)


def test_int16_packing_matches_uint16_truncation():
    x = torch.tensor([0.0, 0.25, 0.5, 0.50002, 0.99999, 1.0])
    want = (x.numpy() * 65535).astype(np.uint16)
    np.testing.assert_array_equal(float_to_int16(x).numpy().view(np.uint16), want)


def test_cpu_detail_reuses_buffers():
    d = CpuDetail()
    lr = np.random.default_rng(2).random((10, 12, 3), dtype=np.float32)
    hr = np.zeros((20, 24, 3), np.float32) + 0.5
    want = M.apply_recover_original_detail(None, hr, lr, 2, 40)
    np.testing.assert_allclose(d(hr, lr, 2, 40), want, atol=1e-6)
    buffer = d.up
    d(hr, lr, 2, 40)
    assert d.up is buffer


class Context:
    def __init__(self, src, dst):
        self.src, self.dst, self.calls = src, dst, 0

    def set_tensor_address(self, *_):
        pass

    def execute_async_v3(self, _):
        self.calls += 1
        self.dst.copy_(self.src * 2)
        return True


class Stream:
    cuda_stream = 0

    def synchronize(self):
        pass


def trt_runner(graph_factory):
    a, b, logs = torch.zeros(4), torch.zeros(4), []
    ctx = Context(a, b)
    r = TrtRunner(ctx, 'i', 'o', a, b, Stream(), lambda _s: contextlib.nullcontext(), graph_factory, logs.append)
    return r, ctx, logs


def test_graph_capture_failure_falls_back_cleanly():
    ended = []

    class Broken:
        def capture_begin(self):
            pass

        def capture_end(self):
            ended.append(1)
            raise RuntimeError('operation not supported in graph capture')

    r, ctx, logs = trt_runner(Broken)
    assert r.capture_graph() is False and r.graph is None and ended
    assert 'capture failed' in logs[-1]
    r.input.fill_(3)
    assert r.run().tolist() == [6] * 4


def test_graph_that_replays_wrong_data_is_rejected_and_good_graph_is_used():
    class Graph:
        replays = 0
        target = None

        def capture_begin(self):
            pass

        def capture_end(self):
            pass

        def replay(self):
            Graph.replays += 1
            Graph.target()

    r, ctx, logs = trt_runner(Graph)
    Graph.target = lambda: r.output.fill_(99)
    assert r.capture_graph() is False
    Graph.target = lambda: ctx.execute_async_v3(0)
    assert r.capture_graph() is True
    before = Graph.replays
    r.run()
    assert Graph.replays == before + 1
    r2, _, _ = trt_runner(None)
    assert r2.capture_graph() is False
