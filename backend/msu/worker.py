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

from .errors import busy

FRAME = re.compile(r'\bframe (\d+)/(\d+)')


class WorkerError(RuntimeError):
    pass


class WorkerCancelled(WorkerError):
    pass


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
            env = dict(os.environ, PYTHONPATH=cwd, PYTHONUNBUFFERED='1')
            proc = subprocess.Popen(self.command, cwd=cwd, env=env, stdin=subprocess.PIPE,
                                    stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True,
                                    errors='replace', start_new_session=True, bufsize=1)
            self.owner, self.proc, self.cancelled, self.last_error = owner, proc, False, ''
        task = 'engine:' + owner
        stage = 'worker_start'
        self.ctx.activity.begin(task, stage, alive_fn=lambda: proc.poll() is None, pid_fn=lambda: proc.pid)
        started = time.monotonic()
        stage_started = started

        def stderr():
            for line in proc.stderr:
                if line.strip():
                    self.ctx.bus.info('engine', stage, line.strip()[-2000:])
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
                    self.ctx.bus.info('ffmpeg', stage, message)
                elif kind == 'progress' and (m := FRAME.search(message)):
                    i,n = map(int,m.groups())
                    rate = i/max(.01,time.monotonic()-stage_started)
                    p = dict(stage_id=stage,pct=100*i/max(1,n),current=i,total=n,rate=rate,eta=max(0,n-i)/rate)
                    data['progress'] = p
                    self.ctx.bus.emit('info','engine',stage,message,kind='progress',progress=p)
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
