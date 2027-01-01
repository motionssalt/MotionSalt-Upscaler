import pytest

from engine.timing import STAGES, StageTimer, format_report


class Clock:
    t = 0.0

    def __call__(self):
        return self.t


def test_averages_fps_and_bottleneck():
    c = Clock()
    timer = StageTimer(clock=c, window=2)
    timer.start()
    for i in range(4):
        with timer.cpu('inference'):
            c.t += 0.2 if i >= 2 else 0.1
        with timer.cpu('encode'):
            c.t += 0.05
        timer.frame_done()
    r = timer.snapshot()
    assert r['frames'] == 4 and set(r['stages']) == set(STAGES)
    assert r['stages']['inference'] == {'ms': 150.0, 'recent_ms': 200.0}
    assert r['fps'] == pytest.approx(5.0)
    assert r['recent_fps'] == pytest.approx(4.0)
    assert r['bottleneck'] == 'inference'
    assert 'bottleneck: model' in format_report(r)


def test_disabled_and_empty():
    def boom():
        raise AssertionError('no events when disabled')
    off = StageTimer(enabled=False, event_factory=boom, clock=boom)
    off.start()
    with off.cpu('encode'), off.gpu('inference'):
        pass
    off.frame_done()
    off.collect(wait=True)
    assert off.snapshot() is None
    assert StageTimer().snapshot() is None
    assert 'no frames' in format_report(None)


def test_gpu_events_are_never_synchronized_until_the_end():
    synced = []

    class Event:
        done = False

        def record(self):
            pass

        def query(self):
            return Event.done

        def synchronize(self):
            synced.append(self)

        def elapsed_time(self, other):
            return 4.0

    timer = StageTimer(event_factory=Event)
    with timer.gpu('inference'):
        pass
    assert not synced and len(timer.pending) == 1
    timer.collect(wait=True)
    timer.frame_done()
    assert timer.snapshot()['stages']['inference']['ms'] == 4.0
