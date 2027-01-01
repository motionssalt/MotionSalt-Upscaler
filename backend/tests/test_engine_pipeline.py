import itertools
import threading
import time

import pytest

from engine.pipeline import Cancelled, run_pipeline


def source(n):
    it = iter(range(n))
    return lambda: next(it, None)


def no_leftover_threads():
    assert not [t for t in threading.enumerate() if t.name in ('msu-decode', 'msu-encode')]


def test_order_and_count_preserved():
    out = []
    assert run_pipeline(source(100), lambda x: x * 2, out.append) == 100
    assert out == [x * 2 for x in range(100)]
    no_leftover_threads()


def test_full_queue_applies_back_pressure():
    produced, gate, out = [], threading.Event(), []
    read = source(50)

    def counting_read():
        v = read()
        if v is not None:
            produced.append(v)
        return v

    def write(x):
        gate.wait(5)
        out.append(x)
    t = threading.Thread(target=lambda: run_pipeline(counting_read, lambda x: x, write, depth=2, out_depth=2))
    t.start()
    time.sleep(0.4)
    assert len(produced) <= 8
    gate.set()
    t.join(5)
    assert out == list(range(50))


def test_cancel_in_the_middle():
    cancel, out = threading.Event(), []

    def write(x):
        out.append(x)
        if x == 5:
            cancel.set()
    started = time.monotonic()
    counter = itertools.count()
    with pytest.raises(Cancelled):
        run_pipeline(lambda: next(counter), lambda x: x, write, cancel=cancel)
    assert time.monotonic() - started < 3
    no_leftover_threads()


@pytest.mark.parametrize('stage', ['read', 'process', 'write'])
def test_a_failing_stage_surfaces_and_never_hangs(stage):
    aborted = []

    def boom(x):
        if x == 7:
            raise RuntimeError(stage + ' broke')
        return x
    read = source(1000)
    with pytest.raises(RuntimeError, match=stage + ' broke'):
        run_pipeline((lambda: boom(read())) if stage == 'read' else read,
                     boom if stage == 'process' else (lambda x: x),
                     boom if stage == 'write' else (lambda x: None), abort=lambda: aborted.append(1))
    assert aborted == [1]
    no_leftover_threads()


def test_abort_unblocks_a_stuck_writer():
    unblock = threading.Event()

    def write(x):
        unblock.wait(10)

    def process(x):
        if x == 3:
            raise ValueError('gpu died')
        return x
    started = time.monotonic()
    with pytest.raises(ValueError):
        run_pipeline(source(10), process, write, abort=unblock.set)
    assert time.monotonic() - started < 3
