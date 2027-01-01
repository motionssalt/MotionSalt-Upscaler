"""Supervise a single isolated model command with cancellation and restart."""
import json
import os
import re
import signal
import subprocess
import sys
import threading
import time
from pathlib import Path

from . import priority
from .errors import busy

FRAME = re.compile(r'\bframe (\d+)/(\d+)')
PROGRESS_MIN_GAP = 1.0   # seconds between bus events of the same noisy kind (tqdm bars, ffmpeg progress)


class Throttle:
    """Lets at most one event per `gap` seconds through per key; counts what it swallowed."""
    def __init__(self, gap=PROGRESS_MIN_GAP, clock=time.monotonic):
        self.gap, self.clock, self.last, self.skipped = gap, clock, {}, 0

    def ok(self, key):
        now = self.clock()
        if now - self.last.get(key, -1e9) >= self.gap:
            self.last[key] = now
            return True
        self.skipped += 1
        return False


class WorkerError(RuntimeError):
    pass


class WorkerCancelled(WorkerError):
    pass


class RateCap:
    """At most `per_second` events per second; the swallowed count is reported once, in one line."""
    def __init__(self, per_second=30, clock=time.monotonic):
        self.per_second, self.clock = per_second, clock
        self.window, self.count, self.hidden = 0.0, 0, 0

    def admit(self):
        """-> (allowed, hidden_before): hidden_before is how many lines were dropped since the last admitted one."""
        now = self.clock()
        if now - self.window >= 1.0:
            self.window, self.count = now, 0
        if self.count < self.per_second:
            self.count += 1
            hidden, self.hidden = self.hidden, 0
            return True, hidden
        self.hidden += 1
        return False, 0


class EngineWorker:
    def __init__(self, ctx, command=None):
        self.ctx = ctx
        self.command = command or [sys.executable, '-u', '-m', 'engine.worker']
        self.lock = threading.Lock()
        self.proc = self.owner = None
        self.last_error = ''
        self.cancelled = False
        self.closed = False

    def status(self):
        with self.lock:
            return {'state': 'working' if self.proc else ('unloaded' if not self.last_error else 'failed'),
                    'mode': None, 'message': self.last_error}

    @staticmethod
    def kill(proc):
        try:
            os.killpg(proc.pid, signal.SIGKILL)
        except ProcessLookupError:
            pass

    def pause_for(self, seconds, still_wanted=lambda: True):
        """Freeze the engine process group briefly (memory guard back-pressure). Always resumes."""
        with self.lock:
            proc = self.proc
        if proc is None:
            return False
        try:
            os.killpg(proc.pid, signal.SIGSTOP)
        except (ProcessLookupError, PermissionError):
            return False
        try:
            end = time.monotonic() + seconds
            while time.monotonic() < end and still_wanted():
                time.sleep(0.1)
        finally:
            try:
                os.killpg(proc.pid, signal.SIGCONT)
            except (ProcessLookupError, PermissionError):
                pass
        return True

    def pid(self):
        with self.lock:
            return self.proc.pid if self.proc else None

    def cancel(self, owner):
        with self.lock:
            if self.proc is None or self.owner != owner:
                return False
            self.cancelled = True
            self.kill(self.proc)
            return True

    def close(self):
        with self.lock:
            self.closed = True
            if self.proc:
                self.cancelled = True
                self.kill(self.proc)

    def run(self, owner, payload, on_event=None, cancellation=None):
        with self.lock:
            if self.closed:
                raise WorkerCancelled('Session is closed')
            if cancellation is not None and cancellation.is_set():
                raise WorkerCancelled('Operation cancelled')
            if self.proc is not None:
                raise busy('GPU worker is already in use')
            cwd = str(Path(__file__).resolve().parents[1])
            env = priority.child_env(dict(os.environ, PYTHONPATH=cwd, PYTHONUNBUFFERED='1'))
            proc = subprocess.Popen(priority.low_priority(self.command), cwd=cwd, env=env, stdin=subprocess.PIPE,
                                    stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True,
                                    errors='replace', start_new_session=True, bufsize=1)
            self.owner, self.proc, self.cancelled, self.last_error = owner, proc, False, ''
        task = 'engine:' + owner
        stage = 'worker_start'
        self.ctx.activity.begin(task, stage, alive_fn=lambda: proc.poll() is None, pid_fn=lambda: proc.pid)
        started = time.monotonic()
        stage_started = started

        noisy = Throttle()
        cap = RateCap()

        def stderr():
            for line in proc.stderr:
                text = line.strip()
                if not text:
                    continue
                # tqdm redraws a bar with \r every few hundred ms; keep one line per second
                if ('it/s' in text or 's/it' in text or '%|' in text) and not noisy.ok('bar'):
                    continue
                allowed, hidden = cap.admit()
                if hidden:
                    self.ctx.bus.info('engine', stage, f'({hidden} similar engine output lines hidden)')
                if allowed:
                    self.ctx.bus.info('engine', stage, text[-2000:])
        reader = threading.Thread(target=stderr, daemon=True)
        reader.start()
        result = error = None
        try:
            try:
                proc.stdin.write(json.dumps(payload) + '\n')
                proc.stdin.close()
            except BrokenPipeError:
                pass
            for raw in proc.stdout:
                try:
                    data = json.loads(raw)
                except ValueError:
                    self.ctx.bus.warn('engine', stage, 'Worker returned malformed protocol data')
                    continue
                kind = data.get('kind')
                message = data.get('message', '')
                if kind == 'result':
                    result = data['result']
                    continue
                if kind == 'error':
                    error = message
                    continue
                if message.startswith('Stage: '):
                    stage = message[7:]
                    stage_started = time.monotonic()
                    self.ctx.activity.update(task, stage=stage, ffmpeg=None)
                    data['stage'] = stage
                    self.ctx.bus.emit('info','engine',stage,stage,kind='stage',data={'task':owner})
                elif message.startswith('ffmpeg progress: '):
                    ffmpeg = json.loads(message.removeprefix('ffmpeg progress: '))
                    if 'total_size' in ffmpeg:
                        ffmpeg['size'] = ffmpeg['total_size']
                    self.ctx.activity.update(task, ffmpeg=ffmpeg)
                    if noisy.ok('ffmpeg'):
                        self.ctx.bus.info('ffmpeg', stage, message)
                elif kind == 'progress' and (m := FRAME.search(message)):
                    i,n = map(int,m.groups())
                    rate = i/max(.01,time.monotonic()-stage_started)
                    p = dict(stage_id=stage,pct=100*i/max(1,n),current=i,total=n,rate=rate,eta=max(0,n-i)/rate)
                    data['progress'] = p
                    if noisy.ok('frame') or i >= n:
                        self.ctx.bus.emit('info','engine',stage,message,kind='progress',progress=p)
                elif message.startswith('WARNING:'):
                    self.ctx.bus.warn('engine', stage, message)
                elif message:
                    self.ctx.bus.info('ffmpeg' if message.startswith('ffmpeg:') else 'engine', stage, message)
                if on_event:
                    on_event(data)
            code = proc.wait(timeout=10)
            with self.lock:
                if self.cancelled:
                    raise WorkerCancelled('Operation cancelled')
            if code != 0 or result is None:
                raise WorkerError(error or f'Engine exited unexpectedly (status {code})')
            return result
        except Exception as exc:
            if not isinstance(exc, WorkerCancelled):
                with self.lock:
                    self.last_error = self.ctx.bus.error('engine', stage, str(exc))['message']
            raise
        finally:
            # Also reap grandchildren that could survive an unexpectedly exited worker.
            self.kill(proc)
            proc.wait(timeout=5)
            reader.join(3)
            for pipe in (proc.stdin, proc.stdout, proc.stderr):
                pipe.close()
            self.ctx.activity.end(task)
            with self.lock:
                self.proc, self.owner = None, None
