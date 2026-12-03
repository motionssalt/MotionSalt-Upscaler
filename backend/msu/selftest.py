"""On-demand, local-only smoke test using a synthetic 2s clip."""
import copy
from pathlib import Path
import shutil
import subprocess
import threading
import time

from .errors import busy, not_ready
from .media import inspect_media
from .setup import WEIGHTS


class SelfTest:
    def __init__(self,ctx):
        self.ctx=ctx
        self.lock=threading.RLock()
        self.row=dict(state='idle',started_at=None,checks=[],timings={},quiet_gaps=[],summary='')

    def status(self):
        with self.lock:
            return copy.deepcopy(self.row)

    def start(self):
        with self.lock:
            if self.row['state']=='running' or self.ctx.jobs.active_job_id() or self.ctx.jobs.queue_length():
                raise busy('Wait for the current job before starting the self-test.')
            if self.ctx.setup.status()['state']!='done':
                raise not_ready('Run Colab setup before the self-test.')
            checks=[('gpu','T4 / CUDA GPU'),('ffmpeg','FFmpeg and ffprobe'),('disk','Free disk space'),('weights','Model weights'),
                    ('engine','Load model'),('clip','Generate synthetic video'),('preview','Upscale one frame'),('job','Upscale the full clip'),('heartbeat','Log quiet gaps')]
            self.row=dict(state='running',started_at=time.time(),checks=[dict(id=i,title=t,state='pending',message='',took_s=None) for i,t in checks],timings={},quiet_gaps=[],summary='')
            threading.Thread(target=self._run,daemon=True,name='msu-selftest').start()
            return self.status()

    def _run(self):
        ctx=self.ctx
        root=ctx.sources.root/'selftest'
        source=root/'clip.mp4'
        begin=ctx.bus.last_seq
        ctx.activity.begin('selftest','Self-test')
        failed=False
        def check(i,fn):
            nonlocal failed
            start=time.monotonic()
            with self.lock:
                c=next(c for c in self.row['checks'] if c['id']==i)
                c['state']='running'
            ctx.bus.info('system','selftest','Testing '+c['title'])
            ctx.activity.update('selftest',stage=c['title'])
            try:
                msg=fn()
                state='pass'
            except Exception as exc:
                state='fail'
                msg=ctx.bus.error('system','selftest',str(exc))['message']
                failed=True
            took=round(time.monotonic()-start,2)
            with self.lock:
                c.update(state=state,message=msg,took_s=took)
                self.row['timings'][i]=took
            return state=='pass'
        def need(test,message,success):
            if not test:
                raise RuntimeError(message)
            return success
        def gpu():
            g=ctx.probes.gpu()
            return need(g,'No GPU detected. Switch to T4 in Colab and rerun Setup.',g['name'] if g else '')
        def weights():
            directory=Path(ctx.content_dir)/'models'
            return need(all((directory/n).is_file() and (directory/n).stat().st_size>1_000_000 for n in WEIGHTS),'Missing model weights. Retry the weights setup step.','All five model files present')
        def clip():
            root.mkdir(parents=True,exist_ok=True)
            subprocess.run(['ffmpeg','-y','-v','error','-f','lavfi','-i','testsrc2=size=192x128:rate=8:duration=2',
                            '-c:v','libx264','-threads','1','-pix_fmt','yuv420p',str(source)],capture_output=True,check=True,timeout=30)
            meta,_=inspect_media(source)
            return f"Synthetic {meta['duration_s']:.1f}s clip created"
        params={'scale':'2x','encoder':'FFV1 16bit Lossless','input_video_resolution':'No Resize','output_video_resize':'Original AI Output'}
        def engine(op,**fields):
            return ctx.engine.run('selftest',dict(op=op,source=str(source),params=params,**fields))
        def preview():
            data=engine('preview',t=.5,before=str(root/'before.png'),after=str(root/'after.png'))
            return f"Preview output: {data['width']} × {data['height']}"
        def job():
            result=engine('run',output_dir=str(root))
            meta,_=inspect_media(result['path'])
            return f"Upscaled video: {meta['width']} × {meta['height']}, {meta['size_bytes']} bytes"
        def heartbeat():
            seq=begin
            prior=None
            gaps=[]
            while batch:=ctx.bus.since(seq,500):
                seq=batch[-1]['seq']
                for item in batch:
                    if prior and item['ts']-prior['ts']>5:
                        gaps.append(dict(from_seq=prior['seq'],to_seq=item['seq'],gap_s=round(item['ts']-prior['ts'],2)))
                    prior=item
            with self.lock:
                self.row['quiet_gaps']=gaps
            return need(not gaps,f'{len(gaps)} event gaps exceeded 5 seconds. Inspect the session log.','No logged event gap exceeded 5 seconds')
        try:
            ok_gpu=check('gpu',gpu)
            ok_ff=check('ffmpeg',lambda:need(shutil.which('ffmpeg') and shutil.which('ffprobe'),'FFmpeg/ffprobe unavailable.','Tools available'))
            ok_disk=check('disk',lambda:need(shutil.disk_usage(ctx.content_dir).free>=512*1024**2,'At least 512 MiB free disk required.','Enough free disk'))
            ok_weights=check('weights',weights)
            if ok_gpu and ok_weights and ok_ff and ok_disk:
                if check('engine',lambda:engine('probe')['mode']) and check('clip',clip):
                    check('preview',preview)
                    check('job',job)
            check('heartbeat',heartbeat)
        finally:
            shutil.rmtree(root,ignore_errors=True)
            ctx.activity.end('selftest')
            with self.lock:
                for c in self.row['checks']:
                    if c['state']=='pending':
                        c.update(state='skip',message='Earlier required check failed')
                self.row.update(state='failed' if failed else 'done',summary='Self-test failed. Review the checks.' if failed else 'Self-test passed.')
