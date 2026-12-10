"""Ordered, retryable Colab dependency setup, isolated from the API process."""
import concurrent.futures
import copy
import os
import queue
import shutil
import signal
import subprocess
import sys
import threading
import time
from collections import deque
from pathlib import Path

import requests

from . import priority
from .errors import ApiError, busy

STEPS = {'gpu_check': 'Detect GPU', 'pip_cache': 'Warm pip cache', 'dependencies': 'Install dependencies',
         'ffmpeg': 'Verify ffmpeg', 'weights': 'Download weights', 'engine_load': 'Check engine',
         'warmup': 'Warm up model'}
GROUPS = {
    'numpy': (['numpy>=2,<3'], 'import numpy; assert numpy.__version__.split(".")[0] == "2"'),
    'opencv': (['opencv-python-headless'], 'import cv2'),
    'tensorrt_cu12': (['tensorrt-cu12>=10,<11'], 'from importlib.metadata import version; assert version("tensorrt-cu12").startswith("10.")'),
    'tensorrt': (['tensorrt>=10,<11'], 'import tensorrt; assert tensorrt.__version__.startswith("10.")'),
    'onnxruntime_gpu': (['onnxruntime-gpu'], 'import onnxruntime as o; assert "CUDAExecutionProvider" in o.get_available_providers()'),
    'utilities': (['tqdm', 'yt-dlp'], 'import tqdm, yt_dlp'),
    'pycuda': (['pycuda'], 'import pycuda.driver'),
}
WEIGHTS = [f'prob-v3-fgnet-{precision}-576x672-{scale}x.trt' for precision in ('fp16', 'fp32') for scale in (1, 2)] + ['prob-v3-fgnet-fp32-576x672-2x.onnx']
WEIGHTS_ROOT = 'https://github.com/motionssalt/MotionSalt-Upscaler/releases/download/v15.5-weights/'


def row(key, title):
    return dict(id=key, title=title, state='pending', percent=0, message='', bytes=None,
                total_bytes=None, speed_bps=None, started_at=None, took_s=None, sub=[], error=None)


class SetupManager:
    def __init__(self, ctx, runner=None):
        self.ctx = ctx
        self.lock = threading.RLock()
        self.closed = threading.Event()
        self.thread = None
        self.current = None
        self.proc = None
        self.state = 'idle'
        self.started_at = self.finished_at = None
        self.steps = [row(k, v) for k, v in STEPS.items()]
        self.runner = runner or LocalSetup(self)
        self.must_warmup = False
        self.excerpt = deque(maxlen=12)

    def status(self):
        with self.lock:
            return dict(state=self.state, percent=round(sum(s['percent'] for s in self.steps)/len(self.steps), 1),
                        current_step=self.current['id'] if self.current else None, started_at=self.started_at,
                        finished_at=self.finished_at, steps=copy.deepcopy(self.steps))

    def start(self, warmup=False, retry=False, step=None):
        with self.lock:
            if self.state == 'running':
                raise busy('Setup is already running')
            if self.closed.is_set():
                raise busy('Session is closing')
            if step is not None and step not in STEPS:
                raise ApiError(422, 'invalid_step', 'Unknown setup step')
            if self.state == 'done' and not retry:
                return self.status()
            failed = next((i for i, s in enumerate(self.steps) if s['state'] == 'failed'), 0)
            index = list(STEPS).index(step) if step else failed
            first_incomplete = next((i for i, s in enumerate(self.steps) if s['state'] not in ('done', 'skipped')), index)
            index = min(index, first_incomplete)
            if not retry:
                self.must_warmup = warmup
            for i in range(index, len(self.steps)):
                key = self.steps[i]['id']
                self.steps[i] = row(key, STEPS[key])
            self.state, self.started_at, self.finished_at = 'running', time.time(), None
            self.thread = threading.Thread(target=self._run, args=(index,), daemon=True, name='msu-setup')
            self.thread.start()
            return self.status()

    def log(self, message, source='setup', level='info'):
        with self.lock:
            e = self.ctx.bus.emit(level, source, self.current['id'] if self.current else 'setup', str(message)[-2500:])
            self.excerpt.append(e['message'])
            return e['message']

    def progress(self, message, percent=None, **fields):
        with self.lock:
            clean = self.log(message)
            if self.current:
                if percent is not None:
                    self.current['percent'] = percent
                self.current.update(message=clean, **fields)
                self.ctx.bus.emit('debug', 'setup', self.current['id'], clean, kind='progress',
                                  progress={'stage_id': self.current['id'], 'pct': self.current['percent'],
                                            'current': fields.get('bytes'), 'total': fields.get('total_bytes'),
                                            'rate': fields.get('speed_bps')})

    def _run(self, index):
        self.ctx.activity.begin('setup', 'starting setup', pid_fn=lambda: self.proc.pid if self.proc else None)
        try:
            for step in self.steps[index:]:
                with self.lock:
                    self.current = step
                    self.excerpt.clear()
                    step.update(state='running', started_at=time.time())
                self.ctx.activity.update('setup', stage=step['id'])
                self.progress(step['title'], 0)
                if self.closed.is_set():
                    raise RuntimeError('Session closed')
                skip = None
                if step['id'] == 'warmup' and not self.must_warmup:
                    skip = 'Optional warmup not requested'
                else:
                    skip = self.runner(step['id'])
                with self.lock:
                    took = round(time.time()-step['started_at'], 2)
                    msg = self.log(skip or f"{step['title']} complete in {took:g}s", level='success')
                    step.update(state='skipped' if skip else 'done', message=msg, percent=100, took_s=took)
        except Exception as exc:
            with self.lock:
                message = self.log(str(exc), level='error')
                self.current.update(state='failed', message=message, error={'message': message, 'log_excerpt': list(self.excerpt)},
                                    took_s=round(time.time()-self.current['started_at'], 2))
                outcome = 'failed'
        else:
            outcome = 'done'
        finally:
            with self.lock:
                self.current, self.finished_at = None, time.time()
                self.ctx.activity.end('setup')
                self.state = locals().get("outcome", "failed")

    def close(self):
        self.closed.set()
        if self.thread:
            self.thread.join(3)

    def command(self, args, *, timeout=120, check=True, env=None):
        if self.closed.is_set():
            raise RuntimeError('Session closed')
        # heavy setup work (pip, engine builds) runs niced with capped thread pools so the kernel stays responsive
        with subprocess.Popen(priority.low_priority(args), env=priority.child_env(env), stdout=subprocess.PIPE,
                              stderr=subprocess.STDOUT, text=True, errors='replace', bufsize=1,
                              start_new_session=True) as proc:
            self.proc = proc
            lines = queue.Queue(maxsize=256)
            def collect():
                for line in proc.stdout:
                    if self.closed.is_set():
                        break
                    while proc.poll() is None and not self.closed.is_set():
                        try:
                            lines.put(line.strip(), timeout=.1)
                            break
                        except queue.Full:
                            continue
                    else:
                        try:
                            lines.put_nowait(line.strip())
                        except queue.Full:
                            pass
            reader = threading.Thread(target=collect, daemon=True)
            reader.start()
            deadline = time.monotonic()+timeout
            try:
                while reader.is_alive() or proc.poll() is None or not lines.empty():
                    if self.closed.is_set() or time.monotonic() > deadline:
                        raise RuntimeError(f'{Path(args[0]).name} stopped or exceeded {timeout:g}s')
                    try:
                        line = lines.get(timeout=.2)
                    except queue.Empty:
                        continue
                    if line:
                        self.log(line, source='pip' if args[1:3] == ['-m', 'pip'] else 'setup')
                if check and proc.returncode:
                    raise RuntimeError(f'{Path(args[0]).name} exited with status {proc.returncode}; see log excerpt')
                return proc.returncode == 0
            finally:
                if proc.poll() is None:
                    os.killpg(proc.pid, signal.SIGKILL)
                self.proc = None


class LocalSetup:
    def __init__(self, manager):
        self.m = manager
        self.cache = Path('/tmp/kzm_pip_cache')
        self.models = Path(manager.ctx.content_dir) / 'models'
        self.gpu = False

    def __call__(self, step):
        return getattr(self, step)()

    def gpu_check(self):
        gpu = self.m.ctx.probes.gpu()
        self.gpu = bool(gpu)
        self.m.log(f"GPU: {gpu['name']}" if gpu else 'No GPU: switch to a T4 in Colab. Only compatible 2x ONNX CPU processing is available.', level='info' if gpu else 'warn')

    def pip_cache(self):
        self.cache.mkdir(parents=True, exist_ok=True)
        marker = self.cache / '.motionsalt-cache-v4'
        if marker.is_file():
            return 'Pip cache already populated'
        if not self.gpu:
            return 'Skip GPU cache on CPU-only runtime'
        env = dict(os.environ, HF_HUB_ENABLE_HF_TRANSFER='1', HF_HUB_DISABLE_IMPLICIT_TOKEN='1', PYTHONUNBUFFERED='1')
        snapshot = ('from huggingface_hub import snapshot_download; import sys; '
                    'snapshot_download("motionssalt/proteus-v3-pip-cache", repo_type="dataset", '
                    'local_dir=sys.argv[1], allow_patterns=["kzm_cache_v4/**"], '
                    'ignore_patterns=["*cu13*"], token=False, max_workers=8)')
        if (not self.m.command([sys.executable, '-m', 'pip', 'install', '-q', 'huggingface_hub>=0.28,<1', 'hf_transfer'], timeout=300, check=False)
            or not self.m.command([sys.executable, '-u', '-c', snapshot, str(self.cache)], timeout=1800, env=env, check=False)):
            self.m.log('Cache unavailable; continue with cold installs', level='warn')
            return 'Cache unavailable'
        subtree = self.cache / 'kzm_cache_v4'
        if not subtree.is_dir():
            return 'Cache snapshot did not contain the expected prefix'
        shutil.copytree(subtree, self.cache, dirs_exist_ok=True, copy_function=os.replace)
        shutil.rmtree(subtree)
        marker.touch()

    def dependencies(self):
        env = dict(os.environ, PIP_CACHE_DIR=str(self.cache), PYTHONUNBUFFERED='1')
        groups = list(GROUPS.items())
        with self.m.lock:
            self.m.current['sub'] = children = [row(k, k.replace('_',' ')) for k in GROUPS]
        for i, (key, (packages, probe)) in enumerate(groups):
            child = children[i]
            start = time.time()
            with self.m.lock:
                child.update(state='running', started_at=start)
            self.m.progress('Checking ' + key, 100*i/len(groups))
            try:
                if not self.gpu and key in {'tensorrt', 'tensorrt_cu12', 'pycuda'}:
                    state = 'skipped'
                else:
                    if not self.gpu and key == 'onnxruntime_gpu':
                        packages, probe = ['onnxruntime'], 'import onnxruntime'
                    cmd = [sys.executable, '-c', probe]
                    if self.m.command(cmd, check=False):
                        state = 'skipped'
                    else:
                        self.m.command([sys.executable, '-m', 'pip', 'install', '-v', *packages], timeout=1800, env=env)
                        self.m.command(cmd)
                        state = 'done'
            except Exception as exc:
                with self.m.lock:
                    child.update(state='failed', message=str(exc), took_s=round(time.time()-start, 2))
                raise
            with self.m.lock:
                child.update(state=state, percent=100, took_s=round(time.time()-start, 2))

    def ffmpeg(self):
        if not (shutil.which('ffmpeg') and shutil.which('ffprobe')):
            self.m.command(['apt-get', 'update', '-qq'], timeout=600)
            self.m.command(['apt-get', 'install', '-y', '-q', 'ffmpeg'], timeout=600)
        for program in ('ffmpeg','ffprobe'):
            self.m.command([program, '-version'])

    def weights(self):
        self.models.mkdir(parents=True, exist_ok=True)
        names = WEIGHTS if self.gpu else WEIGHTS[-1:]
        start = time.monotonic()
        lock = threading.Lock()
        counts, totals = {}, {}
        last = 0
        def fetch(name):
            nonlocal last
            path = self.models / name
            if path.is_file() and path.stat().st_size > 1_000_000:
                self.m.log(f'Already present: {name}', 'download')
                with lock:
                    counts[name] = totals[name] = path.stat().st_size
                return
            temp = path.with_suffix(path.suffix + '.part')
            try:
                with requests.get(WEIGHTS_ROOT + name, stream=True, timeout=(15,30), headers={'Accept-Encoding':'identity'}) as response, temp.open('wb') as out:
                    response.raise_for_status()
                    with lock:
                        totals[name] = int(response.headers.get('Content-Length') or 0)
                        counts[name] = 0
                    for block in response.iter_content(1024*1024):
                        if self.m.closed.is_set():
                            raise RuntimeError('Session closed')
                        out.write(block)
                        with lock:
                            counts[name] += len(block)
                            now = time.monotonic()
                            if now-last >= 1:
                                last = now
                                n, total = sum(counts.values()), sum(totals.values())
                                complete_total = len(totals) == len(names) and all(totals.values())
                                self.m.progress(f'Downloading {name}', 100*n/total if complete_total else None,
                                                bytes=n, total_bytes=total if complete_total else None, speed_bps=int(n/max(.1,now-start)))
                if counts[name] <= 1_000_000 or (totals[name] and counts[name] != totals[name]):
                    raise RuntimeError(f'Incomplete model download: {name}')
                temp.replace(path)
            finally:
                temp.unlink(missing_ok=True)
        with concurrent.futures.ThreadPoolExecutor(max_workers=5) as ex:
            list(ex.map(fetch, names))

    def engine_load(self):
        self.m.command([sys.executable, '-c', 'from engine.proteus_core import MotionSaltUpscaler, release_cuda_context'],
                       env=self.engine_env())

    def engine_env(self):
        return dict(os.environ, PYTHONPATH=str(Path(__file__).resolve().parents[1]), PYTHONUNBUFFERED='1')

    def warmup(self):
        self.m.command([sys.executable, '-c', 'from engine.proteus_core import MotionSaltUpscaler; '
                        'm=MotionSaltUpscaler("warmup.png"); m.cleanup()'], timeout=900, env=self.engine_env())
