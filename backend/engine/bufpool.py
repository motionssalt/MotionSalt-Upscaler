"""Fixed pool of reusable host buffers with a free-list.

release(buf, event) hands a buffer back while the GPU may still be reading it; acquire() waits for
that event before giving the buffer out again, so a producer never overwrites data in flight.
"""
import threading
import time
from collections import deque


class PoolClosed(RuntimeError):
    pass


class BufferPool:
    def __init__(self, factory, size):
        self.cond = threading.Condition()
        self.items = [factory() for _ in range(size)]
        self.free = deque((b, None) for b in self.items)
        self.closed = False

    def acquire(self, timeout=None):
        deadline = None if timeout is None else time.monotonic() + timeout
        with self.cond:
            while not self.free:
                if self.closed:
                    raise PoolClosed('buffer pool closed')
                left = None if deadline is None else deadline - time.monotonic()
                if left is not None and left <= 0:
                    raise TimeoutError('no free buffer')
                self.cond.wait(left)
            if self.closed:
                raise PoolClosed('buffer pool closed')
            buf, event = self.free.popleft()  # FIFO: the oldest release is the most likely to be done
        if event is not None:
            event.synchronize()  # outside the lock so release() is never blocked
        return buf

    def release(self, buf, event=None):
        with self.cond:
            if not any(buf is b for b in self.items):
                raise ValueError('buffer does not belong to this pool')
            if any(buf is b for b, _ in self.free):
                raise ValueError('buffer released twice')
            self.free.append((buf, event))
            self.cond.notify()

    def close(self):
        with self.cond:
            self.closed = True
            self.cond.notify_all()
