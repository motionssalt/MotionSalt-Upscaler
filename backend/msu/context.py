import time
import uuid

from .activity import Activity, Heartbeat, DEFAULT_INTERVAL
from .auth import new_token
from .events import EventBus
from .probes import Probes


class Context:
    """Everything the server shares. Later phases attach .setup/.sources/.jobs/... to it."""

    def __init__(self, token=None, session_id=None, log_dir="/content/logs", content_dir="/content",
                 probes=None, heartbeat_interval=DEFAULT_INTERVAL, ring_size=20000, start_heartbeat=True,
                 start_memguard=None):
        self.token = token or new_token()
        self.session_id = session_id or uuid.uuid4().hex[:12]
        self.content_dir = content_dir
        self.started = time.time()
        self.bus = EventBus(self.session_id, log_dir=log_dir, ring_size=ring_size)
        self.bus.add_secret(self.token)
        self.activity = Activity()
        self.probes = probes or Probes(content_dir)
        self.heartbeat = Heartbeat(self.bus, self.activity, self.probes, interval=heartbeat_interval)
        if start_heartbeat:
            self.heartbeat.start()
        from .setup import SetupManager
        self.setup = SetupManager(self)
        from .sources import MediaStore
        self.sources = MediaStore(self)
        from .jobs import Jobs
        self.jobs = Jobs(self)
        from .worker import EngineWorker
        self.engine = EngineWorker(self)
        from .selftest import SelfTest
        self.selftest = SelfTest(self)
        from .benchmark import Benchmark
        self.benchmark = Benchmark(self)
        self.shutdown_cb = None
        self.stopping = False          # set by POST /shutdown: no new jobs, the session is ending
        self.release_runtime = False   # the user asked for the Colab runtime to be released after cleanup
        self.on_job_change = None
        self.features = {"pause": False, "temp_link": True, "upload": True,
                         "local_files": True, "preview": True, "selftest": True, "benchmark": True, "stop": True}
        from . import inputs
        inputs.ensure_input_dir(content_dir)
        self.limits = {"max_queue": 3, "upload_max_bytes": inputs.UPLOAD_MAX_BYTES,
                       "local_folder": inputs.INPUT_FOLDER_NAME}
        from .memguard import MemoryGuard
        self.memguard = MemoryGuard(self)
        if start_heartbeat if start_memguard is None else start_memguard:
            self.memguard.start()
        from .vitals import VitalsSampler
        self.vitals = VitalsSampler(self)
        if start_heartbeat:
            self.vitals.start()

    def close(self):
        if self.heartbeat.is_alive():
            self.heartbeat.stop()
            self.heartbeat.join(5)
        self.memguard.stop()
        self.vitals.stop()
        self.setup.close()
        self.jobs.close()
        self.sources.close()
        self.engine.close()
        self.bus.close()
