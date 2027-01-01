"""Speed test the app can start: synthetic frames through the real engine, no user video needed."""
import copy
import threading
import time

from .errors import busy, not_ready

FRAMES = 200


class Benchmark:
    def __init__(self, ctx):
        self.ctx = ctx
        self.lock = threading.RLock()
        self.row = dict(state='idle', started_at=None, finished_at=None, frames=FRAMES, done=0,
                        speed=None, error=None, summary='')

    def status(self):
        with self.lock:
            return copy.deepcopy(self.row)

    def start(self):
        with self.lock:
            if self.row['state'] == 'running' or self.ctx.jobs.active_job_id() or self.ctx.jobs.queue_length():
                raise busy('Wait for the current job before starting the speed test.')
            if self.ctx.setup.status()['state'] != 'done':
                raise not_ready('Run Colab setup before the speed test.')
            self.row.update(state='running', started_at=time.time(), finished_at=None, done=0,
                            speed=None, error=None, summary='')
            threading.Thread(target=self._run, daemon=True, name='msu-benchmark').start()
            return self.status()

    def _event(self, event):
        with self.lock:
            if event.get('kind') == 'speed':
                self.row['speed'] = event['speed']
            elif event.get('kind') == 'progress':
                words = event.get('message', '').split()
                if words and '/' in words[-1]:
                    self.row['done'] = int(words[-1].split('/')[0])

    def _run(self):
        self.ctx.activity.begin('benchmark', 'Speed test')
        try:
            result = self.ctx.engine.run('benchmark', dict(
                op='benchmark', source='benchmark.mp4', frames=FRAMES,
                params={'speed_report': True, 'recover_original': 0}), self._event)
            speed = result['speed']
            with self.lock:
                self.row.update(state='done', done=result['frames'], speed=speed,
                                summary=f"{speed['fps']} fps on {result['width']}x{result['height']} frames; "
                                        f"bottleneck: {speed['bottleneck_label']}")
        except Exception as exc:  # noqa: BLE001
            message = self.ctx.bus.error('system', 'benchmark', str(exc))['message']
            with self.lock:
                self.row.update(state='failed', error=message, summary='Speed test failed.')
        finally:
            with self.lock:
                self.row['finished_at'] = time.time()
            self.ctx.activity.end('benchmark')
