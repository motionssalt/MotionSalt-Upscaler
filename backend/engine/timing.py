"""Per-stage wall-time aggregation for the engine (no torch/numpy dependency).

CPU stages are timed with perf_counter. GPU stages use pairs of CUDA events that are read back
later with query(), so timing never adds a synchronize() to the hot path.
"""
import contextlib
import threading
import time
from collections import deque

STAGES = ('decode_wait', 'upload', 'inference', 'blend', 'detail', 'pack', 'download', 'encode')
LABELS = {'decode_wait': 'decode wait', 'upload': 'host to GPU', 'inference': 'model', 'blend': 'blend',
          'detail': 'detail recovery', 'pack': 'pack', 'download': 'GPU to host', 'encode': 'encode write'}
MAX_PENDING = 4096


class StageTimer:
    def __init__(self, enabled=True, event_factory=None, window=60, clock=time.perf_counter):
        self.enabled = enabled
        self.event_factory = event_factory  # None on CPU: "GPU" stages then use the wall clock
        self.clock = clock
        self.window = window
        self.lock = threading.Lock()
        self.reset()

    def reset(self):
        with self.lock:
            self.total = {k: 0.0 for k in STAGES}
            self.recent = deque(maxlen=self.window)
            self.current = {}
            self.pending = deque()
            self.frames = 0
            self.started = None

    def start(self):
        if self.enabled and self.started is None:
            self.started = self.clock()

    def add(self, stage, seconds):
        if not self.enabled:
            return
        with self.lock:
            self.total[stage] += seconds
            self.current[stage] = self.current.get(stage, 0.0) + seconds

    @contextlib.contextmanager
    def cpu(self, stage):
        if not self.enabled:
            yield
            return
        t = self.clock()
        try:
            yield
        finally:
            self.add(stage, self.clock() - t)

    @contextlib.contextmanager
    def gpu(self, stage):
        """Time work queued on the current CUDA stream."""
        if not self.enabled:
            yield
            return
        if self.event_factory is None:
            with self.cpu(stage):
                yield
            return
        a, b = self.event_factory(), self.event_factory()
        a.record()
        try:
            yield
        finally:
            b.record()
            with self.lock:
                if len(self.pending) < MAX_PENDING:
                    self.pending.append((stage, a, b))
            self.collect()

    def collect(self, wait=False):
        """Fold finished event pairs into the totals. wait=True only at the end of a pass."""
        while True:
            with self.lock:
                if not self.pending:
                    return
                stage, a, b = self.pending[0]
                if not wait and not b.query():
                    return
                self.pending.popleft()
            if wait:
                b.synchronize()
            self.add(stage, a.elapsed_time(b) / 1000.0)

    def frame_done(self):
        if not self.enabled:
            return
        with self.lock:
            self.frames += 1
            self.recent.append((self.clock(), self.current))
            self.current = {}

    def snapshot(self):
        """JSON-ready report, or None when disabled or nothing has finished."""
        if not self.enabled:
            return None
        with self.lock:
            if not self.frames:
                return None
            elapsed = max(1e-9, self.clock() - (self.started if self.started is not None else self.recent[0][0]))
            fps = self.frames / elapsed
            recent_fps = fps
            if len(self.recent) > 1:
                span = self.recent[-1][0] - self.recent[0][0]
                if span > 0:
                    recent_fps = (len(self.recent) - 1) / span
            stages = {}
            for k in STAGES:
                stages[k] = {'ms': round(1000 * self.total[k] / self.frames, 2),
                             'recent_ms': round(1000 * sum(f.get(k, 0.0) for _, f in self.recent) / len(self.recent), 2)}
        # decode_wait is the GPU loop starving; the rest are costs of the stage itself
        bottleneck = max(STAGES, key=lambda k: stages[k]['ms'])
        return {'frames': self.frames, 'fps': round(fps, 2), 'recent_fps': round(recent_fps, 2),
                'stages': stages, 'bottleneck': bottleneck, 'bottleneck_label': LABELS[bottleneck]}


def format_report(report):
    if not report:
        return 'Speed: no frames measured'
    parts = ', '.join(f"{LABELS[k]} {v['ms']:.1f}ms" for k, v in report['stages'].items() if v['ms'] >= 0.05)
    return (f"Speed: {report['fps']:.2f} fps over {report['frames']} frames; {parts}; "
            f"bottleneck: {report['bottleneck_label']}")
