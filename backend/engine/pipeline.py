"""Decode -> GPU -> encode, overlapped through bounded queues (stdlib only).

read()          -> item or None at end of stream      (reader thread)
process(item)   -> result                             (calling thread: it owns the CUDA stream)
write(result)   -> None                               (writer thread)
abort()         -> unblock read()/write() (kill the ffmpeg processes); called once, on failure only.
"""
import queue
import threading

_END = object()
_POLL = 0.05


class Cancelled(RuntimeError):
    pass


def run_pipeline(read, process, write, depth=4, out_depth=3, cancel=None, timer=None, abort=None):
    """Returns the number of frames written. Raises the first error from any stage."""
    inbox, outbox = queue.Queue(depth), queue.Queue(out_depth)
    stop = threading.Event()
    errors, lock = [], threading.Lock()
    written = [0]

    def fail(exc):
        with lock:
            first = not errors
            errors.append(exc)
        stop.set()
        if first and abort:
            try:
                abort()
            except Exception:  # noqa: BLE001 - the original error matters more
                pass

    def put(q, item):
        while not stop.is_set():
            try:
                q.put(item, timeout=_POLL)
                return True
            except queue.Full:
                pass
        return False

    def get(q):
        while not stop.is_set():
            if cancel is not None and cancel.is_set():
                fail(Cancelled('cancelled'))
                break
            try:
                return q.get(timeout=_POLL)
            except queue.Empty:
                pass
        return _END

    def reader():
        try:
            while not stop.is_set():
                item = read()
                if item is None:
                    break
                if not put(inbox, item):
                    return
            put(inbox, _END)
        except BaseException as exc:  # noqa: BLE001
            fail(exc)

    def writer():
        try:
            while True:
                item = get(outbox)
                if item is _END:
                    return
                write(item)
                written[0] += 1
                if timer:
                    timer.frame_done()
        except BaseException as exc:  # noqa: BLE001
            fail(exc)

    threads = [threading.Thread(target=reader, daemon=True, name='msu-decode'),
               threading.Thread(target=writer, daemon=True, name='msu-encode')]
    for t in threads:
        t.start()
    try:
        while True:
            if cancel is not None and cancel.is_set():
                raise Cancelled('cancelled')
            if timer:
                with timer.cpu('decode_wait'):
                    item = get(inbox)
            else:
                item = get(inbox)
            if item is _END:
                break
            if not put(outbox, process(item)):
                break
        put(outbox, _END)
    except BaseException as exc:  # noqa: BLE001
        fail(exc)
    for t in threads:
        while t.is_alive():
            t.join(_POLL)
            if cancel is not None and cancel.is_set() and not stop.is_set():
                fail(Cancelled('cancelled'))
            if stop.is_set():
                t.join(5)
                break
    if errors:
        raise errors[0]
    return written[0]
