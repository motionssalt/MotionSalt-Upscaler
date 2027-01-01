"""Real ffmpeg decode -> device path -> encode on CPU with a stand-in model (no GPU in CI)."""
import shutil
import subprocess

import numpy as np
import pytest

torch = pytest.importorskip('torch')
cv2 = pytest.importorskip('cv2')
if not shutil.which('ffmpeg'):
    pytest.skip('ffmpeg missing', allow_module_level=True)

from engine import proteus_core as core  # noqa: E402


class Upscale:
    """Nearest-neighbour upscale of the current frame: brightness survives, so order is checkable."""

    def __init__(self, scale):
        self.scale = scale
        self.input = torch.zeros((1, 48, 64, {1: 15, 2: 24}[scale]))

    def run(self):
        return self.input[..., :3].repeat_interleave(self.scale, 1).repeat_interleave(self.scale, 2).clone()


class Engine(core.MotionSaltUpscaler):
    PREFLIGHT = 2

    def _load_model(self):
        self.device, self.stream = torch.device('cpu'), None
        self.TILE_H, self.TILE_W, self.OVERLAP = 48, 64, 16
        self.MODEL_IS_ONNX, self._USE_ORT = True, False
        self.runner = Upscale(self.SCALE)
        self.engine_info = dict(backend='fake', precision='fp32', cuda_graph=False)


def clip(path, frames=12, size='96x64'):
    w, h = map(int, size.split('x'))
    raw = b''.join(np.full((h, w, 3), 20 + i * 15, np.uint8).tobytes() for i in range(frames))
    subprocess.run(['ffmpeg', '-v', 'error', '-y', '-f', 'rawvideo', '-pix_fmt', 'bgr24', '-s', size, '-r', '8',
                    '-i', '-', '-c:v', 'ffv1', '-pix_fmt', 'bgr0', str(path)], input=raw, check=True)


def brightness(path):
    cap = cv2.VideoCapture(str(path))
    out = []
    while True:
        ok, frame = cap.read()
        if not ok:
            return out
        out.append(float(frame.mean()))


@pytest.mark.parametrize('multipass', ['OFF', 'ON'])
def test_video_keeps_every_frame_in_order(tmp_path, multipass):
    clip(tmp_path / 'in.mkv')
    logs, speeds, progress = [], [], []
    with Engine(str(tmp_path / 'in.mkv'), encoder='FFV1 16bit Lossless', input_video_resolution='No Resize',
                output_video_resize='Original AI Output', multipass=multipass, log=logs.append,
                on_speed=speeds.append) as engine:
        out = engine.run(output_dir=str(tmp_path / 'out'), progress_cb=progress.append)
    levels = brightness(out)
    assert len(levels) == 12
    assert all(b > a + 5 for a, b in zip(levels, levels[1:]))
    assert speeds[-1]['frames'] == 12 and speeds[-1]['stages']['encode']['ms'] > 0
    assert speeds[-1]['engine']['backend'] == 'fake'
    assert any(m.startswith('Final Speed:') for m in logs) and any('frame 12/12' in p for p in progress)


def test_speed_report_can_be_switched_off(tmp_path):
    clip(tmp_path / 'in.mkv', 4)
    speeds = []
    with Engine(str(tmp_path / 'in.mkv'), encoder='FFV1 16bit Lossless', input_video_resolution='No Resize',
                output_video_resize='Original AI Output', speed_report=False, log=lambda _: None,
                on_speed=speeds.append) as engine:
        out = engine.run(output_dir=str(tmp_path / 'out'))
        assert engine.speed_report() is None
    assert not speeds and len(brightness(out)) == 4


def test_corrupt_input_fails_instead_of_hanging(tmp_path):
    (tmp_path / 'in.mp4').write_bytes(b'not a video')
    with Engine(str(tmp_path / 'in.mp4'), encoder='FFV1 16bit Lossless', log=lambda _: None) as engine:
        with pytest.raises(RuntimeError):
            engine.run(output_dir=str(tmp_path / 'out'))


def test_benchmark_reports_every_frame():
    with Engine('warmup.png', log=lambda _: None) as engine:
        result = engine.benchmark(frames=30, width=96, height=64)
    assert result['frames'] == 30 and result['speed']['frames'] == 30 and result['speed']['fps'] > 0


@pytest.mark.parametrize('rotate', [90, 270, -90, 180, 0])
@pytest.mark.parametrize('source', ['tag', 'side_data'])
def test_rotation(tmp_path, monkeypatch, rotate, source):
    stream = dict(width=1920, height=1080, r_frame_rate='24/1', nb_frames='3')
    if source == 'tag':
        stream['tags'] = {'rotate': str(rotate)}
    else:
        stream['side_data_list'] = [{'side_data_type': 'Display Matrix', 'rotation': rotate}]
    import json
    import types
    monkeypatch.setattr(core, 'probe_file', lambda _p: types.SimpleNamespace(stdout=json.dumps({'streams': [stream]}), stderr=''))
    engine = Engine.__new__(Engine)
    engine.log = lambda _: None
    w, h, _, _ = engine.get_media_info(str(tmp_path / 'v.mp4'))
    assert (w, h) == ((1080, 1920) if abs(rotate) % 180 == 90 else (1920, 1080))


def test_probe_is_cached_per_file_version(tmp_path):
    clip(tmp_path / 'a.mkv', 2)
    core._probe.cache_clear()
    core.probe_file(str(tmp_path / 'a.mkv'))
    core.probe_file(str(tmp_path / 'a.mkv'))
    assert core._probe.cache_info().hits == 1
