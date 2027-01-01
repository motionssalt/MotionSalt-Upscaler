import threading
import time

import pytest

from engine.bufpool import BufferPool, PoolClosed


class Event:
    def __init__(self):
        self.gate = threading.Event()

    def synchronize(self):
        assert self.gate.wait(5)


def test_acquire_waits_for_the_release_event():
    pool = BufferPool(lambda: bytearray(1), 1)
    buf = pool.acquire()
    ev = Event()
    pool.release(buf, ev)
    got = []
    t = threading.Thread(target=lambda: got.append(pool.acquire()))
    t.start()
    time.sleep(0.1)
    assert not got
    ev.gate.set()
    t.join(2)
    assert got[0] is buf


def test_blocks_when_empty_and_fifo_order():
    pool = BufferPool(lambda: bytearray(1), 2)
    a, b = pool.acquire(), pool.acquire()
    with pytest.raises(TimeoutError):
        pool.acquire(timeout=0.05)
    pool.release(b)
    pool.release(a)
    assert pool.acquire() is b and pool.acquire() is a


def test_shutdown_wakes_a_waiting_producer():
    pool = BufferPool(lambda: bytearray(1), 1)
    pool.acquire()
    errors = []

    def producer():
        try:
            pool.acquire()
        except PoolClosed as exc:
            errors.append(exc)
    t = threading.Thread(target=producer)
    t.start()
    time.sleep(0.05)
    pool.close()
    t.join(2)
    assert errors and not t.is_alive()


def test_double_or_foreign_release_is_rejected():
    pool = BufferPool(lambda: bytearray(1), 1)
    a = pool.acquire()
    pool.release(a)
    with pytest.raises(ValueError):
        pool.release(a)
    with pytest.raises(ValueError):
        pool.release(bytearray(1))


def test_many_threads_never_share_a_buffer():
    pool = BufferPool(lambda: bytearray(1), 3)
    held, lock, bad = set(), threading.Lock(), []

    def work():
        for _ in range(200):
            b = pool.acquire(timeout=5)
            with lock:
                if id(b) in held:
                    bad.append(1)
                held.add(id(b))
            with lock:
                held.discard(id(b))
            pool.release(b)
    ts = [threading.Thread(target=work) for _ in range(8)]
    for t in ts:
        t.start()
    for t in ts:
        t.join(10)
    assert not bad
