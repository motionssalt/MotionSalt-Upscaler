"""Session-scoped job queue and explicit temporary sharing."""
from collections import deque
from concurrent.futures import ThreadPoolExecutor
import copy
import hashlib
import mimetypes
import os
from pathlib import Path
import shutil
import threading
import time
from urllib.parse import urlsplit
from uuid import uuid4

import requests
from requests_toolbelt.multipart.encoder import MultipartEncoder, MultipartEncoderMonitor

from engine.schema import effective_pass_count, validate_params
from engine.timing import format_report
from .errors import ApiError, busy, not_found, not_ready
from .media import IMAGES, extract_jpeg
from .worker import WorkerCancelled


def identifier():
    return uuid4().hex[:16]


def _file_sha256(path: Path) -> str:
    h = hashlib.sha256()
    with path.open('rb') as f:
        while True:
            chunk = f.read(1024 * 1024)
            if not chunk:
                break
            h.update(chunk)
    return h.hexdigest()


def temp_state():
    return dict(state='idle',host=None,progress={},url=None,expires_in=None,expires_at=None,error=None,task_id=None)


class Jobs:
    def __init__(self,ctx,uploader=None):
        self.ctx=ctx
        self.root=ctx.sources.root/'outputs'
        self.lock=threading.RLock()
        self.rows={}
        self.pending=deque()
        self.worker=ThreadPoolExecutor(1,thread_name_prefix='msu-jobs')
        self.uploads=ThreadPoolExecutor(1,thread_name_prefix='msu-share')
        self.active=None
        self.draining=False
        self.closed=False
        self.uploader=uploader or self._upload_host

    def close(self):
        with self.lock:
            self.closed=True
            for ident in list(self.pending):
                self.cancel(ident)
            if self.active:
                self.cancel(self.active)
        self.worker.shutdown(wait=False,cancel_futures=True)
        self.uploads.shutdown(wait=False,cancel_futures=True)

    def _get(self,ident):
        if ident not in self.rows:
            raise not_found('Job')
        return self.rows[ident]

    def _snapshot(self,row):
        out=copy.deepcopy({k:v for k,v in row.items() if not k.startswith('_')})
        if row['id'] in self.pending:
            out['queue_position']=self.pending.index(row['id'])+1
        if row['state']=='running':
            p=out['progress']
            p['elapsed_s']=round(time.time()-row['started_at'],1)
            out['watchdog']=dict(state=self.ctx.heartbeat.state,since_output_s=max(0,time.time()-self.ctx.bus.last_output_ts))
        return out

    def get(self,ident):
        with self.lock:
            return self._snapshot(self._get(ident))

    def list(self):
        with self.lock:
            return [self._snapshot(r) for r in reversed(list(self.rows.values()))]

    def active_job_id(self):
        with self.lock:
            return self.active

    def queue_length(self):
        with self.lock:
            return len(self.pending)

    def create(self,source_id,params):
        clean,errors=validate_params(params)
        if errors:
            raise ApiError(422,'invalid_params','Fix the job settings.',errors)
        if self.ctx.setup.status()['state']!='done':
            raise not_ready('Complete setup before starting a job.')
        with self.lock:
            if getattr(self.ctx,'stopping',False):
                raise busy('This session is stopping.')
            if self.closed or len(self.pending)>=self.ctx.limits['max_queue'] or len(self.rows)>=200:
                raise busy('Job queue is full or session is closing.')
            path=self.ctx.sources.pin(source_id)
            ident=identifier()
            passes=effective_pass_count(clean)
            stages=[('load','Load model'),('pass1',f'Pass 1 of {passes}')]
            if passes==2:
                stages.extend([('between','Between-pass lossless resize'),('pass2','Pass 2 of 2')])
            stages.append(('final','Finalise output'))
            row=dict(id=ident,source_id=source_id,params=clean,state='queued',created_at=time.time(),
                     started_at=None,finished_at=None,queue_position=None,stage=None,
                     stages=[dict(id=k,title=v,state='pending',pct=0,took_s=None) for k,v in stages],
                     progress=dict(pct=0,frame=None,frames=None,fps=None,eta_s=None,elapsed_s=0),
                     watchdog=dict(state='idle',since_output_s=0),error=None,output=None,speed=None,
                     _temp=temp_state(),_source=path,_path=None,_cancel=threading.Event(),_stage_started=None)
            self.rows[ident]=row
            self.pending.append(ident)
            self.ctx.bus.state('job',ident,'queued')
            if not self.draining:
                self.draining=True
                self.worker.submit(self._drain)
            return self._snapshot(row)

    def _stage(self,row,key):
        stages=row['stages']
        ix=next((i for i,s in enumerate(stages) if s['id']==key),None)
        if ix is None or (row['stage'] and row['stage']['index']>=ix):
            return
        if row['stage']:
            prev=stages[row['stage']['index']]
            prev.update(state='done',pct=100,took_s=round(time.monotonic()-row['_stage_started'],2))
        s=stages[ix]
        s['state']='running'
        row['_stage_started']=time.monotonic()
        row['stage']=dict(id=key,title=s['title'],index=ix,total=len(stages))
        row['progress'].update(pct=max(row['progress']['pct'],100*ix/len(stages)),frame=None,frames=None,fps=None,eta_s=None)

    def _event(self,row,event):
        with self.lock:
            if event.get('kind')=='speed':
                row['speed']=event['speed']
                return
            stage=event.get('stage','').lower()
            if stage.startswith('pass 1') or stage=='pass of 1 started':
                self._stage(row,'pass1')
            elif stage.startswith('pass 2'):
                self._stage(row,'pass2')
            elif stage.startswith('between-pass'):
                self._stage(row,'between')
            elif stage.startswith(('finalising','encoding saved')):
                self._stage(row,'final')
            p=event.get('progress')
            if p:
                if row['stage']['id']=='load':
                    self._stage(row,'pass1')
                i=row['stage']['index']
                row['stages'][i]['pct']=p['pct']
                row['progress'].update(pct=max(row['progress']['pct'],min(99.9,(100*i+p['pct'])/len(row['stages']))),
                                       frame=p['current'],frames=p['total'],fps=p['rate'],eta_s=p['eta'])

    def _drain(self):
        while True:
            with self.lock:
                if not self.pending or self.closed:
                    self.draining=False
                    return
                ident=self.pending.popleft()
                row=self.rows[ident]
                self.active=ident
                row.update(state='running',started_at=time.time())
                self._stage(row,'load')
            self._execute(row)
            with self.lock:
                self.active=None

    def _execute(self,row):
        ident=row['id']
        work=self.root/ident
        self.ctx.activity.begin('job:'+ident,'Starting job')
        self.ctx.bus.state('job',ident,'running')
        if getattr(self.ctx, 'on_job_change', None):
            try:
                self.ctx.on_job_change()
            except Exception:  # noqa: BLE001
                pass
        try:
            work.mkdir(parents=True,exist_ok=True)
            payload=dict(op='run',source=str(row['_source']),params=row['params'],output_dir=str(work))
            while not row['_cancel'].is_set():
                try:
                    result=self.ctx.engine.run(ident,payload,lambda e:self._event(row,e),cancellation=row['_cancel'])
                    break
                except ApiError as e:
                    if e.code!='busy':
                        raise
                    if row['_cancel'].wait(.25):
                        raise WorkerCancelled('Job cancelled')
            else:
                raise WorkerCancelled('Job cancelled')
            path=Path(result['path']).resolve()
            if path.parent!=work.resolve() or not path.is_file() or not path.stat().st_size:
                raise RuntimeError('Engine did not produce a non-empty output in the job folder.')
            try:
                (work/'thumbnail.jpg').write_bytes(extract_jpeg(path))
            except ApiError:
                self.ctx.bus.warn('engine','final','No thumbnail for this output.')
            with self.lock:
                if row['_cancel'].is_set():
                    raise WorkerCancelled('Job cancelled')
                size=path.stat().st_size
                digest=_file_sha256(path)
                kind='image' if path.suffix.lower() in IMAGES else 'video'
                row.update(state='completed',_path=path,output=dict(filename=path.name,size_bytes=size,sha256=digest,kind=kind,
                    mime=mimetypes.guess_type(path.name)[0] or 'application/octet-stream'))
                row['progress'].update(pct=100,eta_s=0)
                if result.get('speed'):
                    row['speed']=result['speed']
                    self.ctx.bus.success('engine','final',format_report(result['speed']))
                for stage in row['stages']:
                    stage.update(state='done',pct=100)
        except Exception as exc:
            with self.lock:
                if isinstance(exc,WorkerCancelled) or row['_cancel'].is_set():
                    row['state']='cancelled'
                else:
                    message=self.ctx.bus.error('engine','job',str(exc))['message']
                    row.update(state='failed',error=dict(code='job_failed',message=message))
                if row['stage']:
                    row['stages'][row['stage']['index']]['state']=row['state']
            shutil.rmtree(work,ignore_errors=True)
        finally:
            self.ctx.sources.unpin(row['source_id'])
            with self.lock:
                row['finished_at']=time.time()
                row['progress']['elapsed_s']=round(row['finished_at']-row['started_at'],1)
            self.ctx.activity.end('job:'+ident)
            self.ctx.bus.state('job',ident,row['state'])
            if getattr(self.ctx, 'on_job_change', None):
                try:
                    self.ctx.on_job_change()
                except Exception:  # noqa: BLE001
                    pass

    def cancel_all(self):
        """Cancel the running job and everything queued. Returns how many jobs were cancelled."""
        n=0
        with self.lock:
            for ident in list(self.pending):
                self.cancel(ident)
                n+=1
            if self.active:
                self.cancel(self.active)
                n+=1
        return n

    def cancel(self,ident):
        with self.lock:
            row=self._get(ident)
            if row['state']=='queued':
                self.pending.remove(ident)
                self.ctx.sources.unpin(row['source_id'])
                row.update(state='cancelled',finished_at=time.time())
                self.ctx.bus.state('job',ident,'cancelled')
            elif row['state']=='running':
                row['_cancel'].set()
                self.ctx.engine.cancel(ident)
            return self._snapshot(row)

    def output(self,ident):
        with self.lock:
            row=self._get(ident)
            if row['state']!='completed':
                raise not_ready('Output is not ready.')
            return row['_path'],dict(row['output'])

    def delete(self,ident):
        with self.lock:
            row=self._get(ident)
            if self.active==ident or row['state'] in ('queued','running') or row['_temp']['state']=='uploading':
                raise busy('Wait until the job or temporary upload finishes.')
            shutil.rmtree(self.root/ident,ignore_errors=True)
            del self.rows[ident]

    def temp(self,ident,create=False,force=False):
        with self.lock:
            row=self._get(ident)
            state=row['_temp']
            if state['state']=='ready' and state['expires_at']<=time.time():
                row['_temp']=state=temp_state()
            if create:
                path,_=self.output(ident)
                if state['state'] not in ('uploading','ready') or (force and state['state']=='ready'):
                    row['_temp']=state=temp_state()
                    state.update(state='uploading',task_id=identifier())
                    self.uploads.submit(self._share,row,path,state)
            return copy.deepcopy(state)

    def _share(self,row,path,state):
        task='temp:'+row['id']
        self.ctx.activity.begin(task,'Upload temporary link')
        try:
            for host,validity,text in [('litterbox',72*3600,'72 hours'),('tmpfiles',3600,'about 60 minutes')]:
                self.ctx.bus.info('download','temp_link',f'Uploading explicitly requested result to {host}')
                with self.lock:
                    state.update(host=host,progress={})
                started=time.monotonic()
                last=0.0
                def progress(n,total):
                    nonlocal last
                    now=time.monotonic()
                    if n!=total and now-last<1:
                        return
                    last=now
                    with self.lock:
                        state['progress']=dict(bytes=n,total=total,pct=100*n/max(total,1),speed_bps=n/max(.01,now-started))
                    self.ctx.bus.info('download','temp_link',f'Uploaded {n}/{total} bytes')
                try:
                    url=self.uploader(host,path,progress)
                except Exception:
                    self.ctx.bus.warn('download','temp_link',f'{host} could not create the link')
                else:
                    with self.lock:
                        state.update(state='ready',url=url,expires_at=time.time()+validity,expires_in=text)
                    self.ctx.bus.success('download','temp_link','Temporary link ready')
                    return
            with self.lock:
                state.update(state='failed',error='Both temporary hosts failed. You can still download directly while Colab is running.')
            self.ctx.bus.error('download','temp_link',state['error'])
        finally:
            self.ctx.activity.end(task)

    @staticmethod
    def _upload_host(host,path,progress):
        if host=='litterbox':
            endpoint='https://litterbox.catbox.moe/resources/internals/api.php'
            field='fileToUpload'
            fields={'reqtype':'fileupload','time':'72h'}
        else:
            endpoint='https://tmpfiles.org/api/v1/upload'
            field='file'
            fields={}
        with path.open('rb') as f:
            fields[field]=(path.name,f,mimetypes.guess_type(path.name)[0] or 'application/octet-stream')
            multi=MultipartEncoder(fields=fields)
            monitor=MultipartEncoderMonitor(multi,lambda m:progress(m.bytes_read,m.len))
            with requests.post(endpoint,data=monitor,headers={'Content-Type':monitor.content_type},timeout=(15,180),allow_redirects=False) as r:
                r.raise_for_status()
                url=r.text.strip() if host=='litterbox' else r.json()['data']['url']
        u=urlsplit(url)
        if host=='litterbox' and u.scheme=='https' and u.netloc=='litter.catbox.moe' and u.path:
            return url
        if host=='tmpfiles' and u.scheme in ('http','https') and u.netloc=='tmpfiles.org' and u.path:
            return 'https://tmpfiles.org/dl/'+u.path.lstrip('/').removeprefix('dl/')
        raise ValueError('Unexpected temporary host URL')
