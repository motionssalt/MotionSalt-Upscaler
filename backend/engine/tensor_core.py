"""Device-resident version of the per-frame path (PyTorch; runs on CPU too, which is how it is tested).

Numerically it mirrors the numpy reference methods in proteus_core.py: same channel layout,
reflect padding, tile grid, feather blend, temporal state, detail recovery and 16-bit truncation.
"""
import torch

from .timing import StageTimer

SLIDER_ORDER = ('anti_alias_deblur', 'reduce_noise', 'recover_details', 'dehalo', 'sharpen', 'revert_compression')


def reflect_index(size, target, device):
    """Indices that reproduce numpy 'reflect' padding at the end of an axis, even when target > 2*size."""
    i = torch.arange(max(size, target), device=device)
    if size == 1:
        return torch.zeros_like(i)
    period = 2 * (size - 1)
    i = i % period
    return torch.where(i >= size, period - i, i)


def reflect_pad_hwc(t, ph, pw, cache):
    h, w = t.shape[0], t.shape[1]
    for axis, size, target in ((0, h, ph), (1, w, pw)):
        if target > size:
            key = (size, target)
            if key not in cache:
                cache[key] = reflect_index(size, target, t.device)
            t = t.index_select(axis, cache[key])
    return t


def upsample_bicubic(hwc, scale):
    """Same as cv2.resize(INTER_CUBIC) by an integer factor (a=-0.75, half-pixel, replicate border)."""
    if scale == 1:
        return hwc
    x = hwc.permute(2, 0, 1).unsqueeze(0)
    x = torch.nn.functional.interpolate(x, size=(hwc.shape[0] * scale, hwc.shape[1] * scale),
                                        mode='bicubic', align_corners=False)
    return x.squeeze(0).permute(1, 2, 0)


def space_to_depth(hr, scale):
    """HxWxC -> (H/s)x(W/s)x(C*s*s), channel order (dy, dx, c) like pixel_shuffle_down."""
    h, w, c = hr.shape
    nh, nw = h // scale, w // scale
    return hr.reshape(nh, scale, nw, scale, c).permute(0, 2, 1, 3, 4).reshape(nh, nw, c * scale * scale)


def frame_to_float(t):
    """uint16 samples stored in an int16 tensor -> float32 in [0,1]."""
    return (t.to(torch.int32) & 0xFFFF).to(torch.float32).div_(65535.0)


def float_to_int16(hr):
    """Truncating x65535 like numpy astype(uint16), stored as int16 bit patterns."""
    q = (hr * 65535.0).to(torch.int32)
    return torch.where(q < 32768, q, q - 65536).to(torch.int16)


class CpuDetail:
    """CPU fallback for detail recovery (MSU_GPU_DETAIL_RECOVERY=0), reusing its buffers per size."""

    def __init__(self):
        self.key = self.up = self.blur = None

    def __call__(self, model_hr, lr, scale, blend=0):
        import cv2
        import numpy as np
        if blend == 0:
            return model_hr
        h, w = lr.shape[:2]
        if self.key != (h, w, scale):
            self.key = (h, w, scale)
            self.up = np.empty((h * scale, w * scale, 3), dtype=np.float32)
            self.blur = np.empty_like(self.up)
        cv2.resize(lr, (w * scale, h * scale), dst=self.up, interpolation=cv2.INTER_CUBIC)
        cv2.GaussianBlur(self.up, (5, 5), 1.0, dst=self.blur)
        np.subtract(self.up, self.blur, out=self.blur)
        self.blur *= blend / 100.0
        self.blur += model_hr
        return np.clip(self.blur, 0.0, 1.0, out=self.blur)


class TensorCore:
    """runner: .input (1,TH,TW,C tensor, persistent), .run() -> output (1,TH*s,TW*s,3)."""

    def __init__(self, runner, scale, overlap, feather_fn, positions_fn, detail_fn=None, timer=None,
                 use_temporal=True, first_passes=3, gpu_detail=True, log=lambda _: None):
        self.runner = runner
        self.device = runner.input.device
        self.scale = scale
        self.overlap = overlap
        self.tile_h, self.tile_w, self.channels = runner.input.shape[1:]
        self.positions = positions_fn
        self.detail_cpu = detail_fn or CpuDetail()
        self.gpu_detail = gpu_detail
        self.timer = timer or StageTimer(enabled=False)
        self.use_temporal = use_temporal
        self.first_passes = first_passes
        self.log = log
        mask = feather_fn(self.tile_h * scale, self.tile_w * scale, overlap * scale)
        self.mask = torch.from_numpy(mask).to(self.device).unsqueeze(-1)  # pre-expanded once
        self.mask3 = self.mask.expand(-1, -1, 3).contiguous()
        self.sliders = torch.zeros(6, dtype=torch.float32, device=self.device)
        self.recover_original = 0
        self._weights, self._pad_idx, self._planes = {}, {}, {}
        self._gauss = None
        self.reset()

    def reset(self):
        self.prev_lr = self.prev_hr = None

    def set_sliders(self, values, recover_original=0):
        """values: six floats in SLIDER_ORDER. Updates the persistent tensor in place."""
        for i, v in enumerate(values):
            self.sliders[i] = float(v)
        self.recover_original = int(recover_original)

    def _grid(self, h, w):
        yp, nh, ph = self.positions(h, self.tile_h, self.overlap)
        xp, nw, pw = self.positions(w, self.tile_w, self.overlap)
        return yp, xp, ph, pw

    def _weight(self, ph, pw, yp, xp):
        key = (ph, pw)
        if key not in self._weights:
            s, th, tw = self.scale, self.tile_h, self.tile_w
            wbuf = torch.zeros((ph * s, pw * s, 1), dtype=torch.float32, device=self.device)
            for y0 in yp:
                for x0 in xp:
                    wbuf[y0 * s:(y0 + th) * s, x0 * s:(x0 + tw) * s] += self.mask
            self._weights[key] = wbuf.clamp_(min=1e-6)
        return self._weights[key]

    def _plane(self, ph, pw):
        if (ph, pw) not in self._planes:
            self._planes[(ph, pw)] = torch.zeros((ph, pw, self.channels), dtype=torch.float32, device=self.device)
        return self._planes[(ph, pw)]

    def _tiles(self, planes, grid, h, w):
        yp, xp, ph, pw = grid
        s, th, tw = self.scale, self.tile_h, self.tile_w
        wbuf = self._weight(ph, pw, yp, xp)
        obuf = torch.zeros((ph * s, pw * s, 3), dtype=torch.float32, device=self.device)
        for y0 in yp:
            for x0 in xp:
                with self.timer.gpu('inference'):
                    self.runner.input[0].copy_(planes[y0:y0 + th, x0:x0 + tw])
                    out = self.runner.run()
                with self.timer.gpu('blend'):
                    tile = out[0].float().clamp(0, 1)
                    obuf[y0 * s:(y0 + th) * s, x0 * s:(x0 + tw) * s].addcmul_(tile, self.mask3)
        with self.timer.gpu('blend'):
            return obuf.div_(wbuf).clamp_(0, 1)[:h * s, :w * s]

    def process(self, lr, is_warmup=False):
        """lr: HxWx3 float32 on the device. Returns the HR frame (float32, device)."""
        h, w = lr.shape[:2]
        s = self.scale
        grid = self._grid(h, w)
        _, _, ph, pw = grid
        planes = self._plane(ph, pw)
        pad = self._pad_idx
        planes[..., 0:3] = reflect_pad_hwc(lr, ph, pw, pad)
        planes[..., 3:9] = self.sliders

        def set_packed(hr):
            planes[..., 12:] = reflect_pad_hwc(space_to_depth(hr, s), ph, pw, pad)

        if self.prev_lr is None:
            prev = lr if self.use_temporal else torch.zeros_like(lr)
            planes[..., 9:12] = reflect_pad_hwc(prev, ph, pw, pad)
            set_packed(upsample_bicubic(lr, s))
            for p in range(self.first_passes):
                self.log(f'First-frame refinement {p + 1}/{self.first_passes}')
                refined = self._tiles(planes, grid, h, w)
                if p < self.first_passes - 1:
                    set_packed(refined)
        else:
            prev = self.prev_lr if self.use_temporal else torch.zeros_like(lr)
            planes[..., 9:12] = reflect_pad_hwc(prev, ph, pw, pad)
            set_packed(self.prev_hr if self.use_temporal else upsample_bicubic(lr, s))
        hr = self._tiles(planes, grid, h, w)
        if self.recover_original > 0:
            with self.timer.gpu('detail'):
                hr = self.recover_detail(hr, lr, self.recover_original)
        if not is_warmup:
            self.prev_lr = lr.clone()
            self.prev_hr = hr.clone()
        return hr

    def recover_detail(self, hr, lr, blend):
        if not self.gpu_detail:
            out = self.detail_cpu(hr.cpu().numpy(), lr.cpu().numpy(), self.scale, blend)
            return torch.from_numpy(out).to(self.device).clamp_(0, 1)
        if self._gauss is None:
            x = torch.arange(-2.0, 3.0)
            g = torch.exp(-x * x / 2.0)  # sigma 1.0, as cv2.getGaussianKernel(5, 1.0)
            g = (g / g.sum()).to(self.device)
            self._gauss = (g.view(1, 1, 1, 5).repeat(3, 1, 1, 1), g.view(1, 1, 5, 1).repeat(3, 1, 1, 1))
        gh, gv = self._gauss
        up = upsample_bicubic(lr, self.scale)
        h, w = up.shape[:2]
        x = up.index_select(1, self._reflect101(w)).index_select(0, self._reflect101(h))
        x = x.permute(2, 0, 1).unsqueeze(0)
        blur = torch.nn.functional.conv2d(torch.nn.functional.conv2d(x, gh, groups=3), gv, groups=3)
        detail = up - blur.squeeze(0).permute(1, 2, 0)
        return hr.add(detail, alpha=blend / 100.0).clamp_(0, 1)

    def _reflect101(self, n, r=2):
        """Indices for padding r on both sides without repeating the edge (cv2 BORDER_REFLECT_101)."""
        key = ('101', n)
        if key not in self._pad_idx:
            i = torch.arange(-r, n + r, device=self.device)
            if n == 1:
                i = torch.zeros_like(i)
            else:
                period = 2 * (n - 1)
                i = i % period
                i = torch.where(i >= n, period - i, i)
            self._pad_idx[key] = i
        return self._pad_idx[key]
