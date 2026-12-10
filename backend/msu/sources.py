from concurrent.futures import ThreadPoolExecutor
import copy
import os
from pathlib import Path
import shutil
import signal
import subprocess
import sys
import threading
import time
from urllib.parse import unquote, urlsplit
from uuid import uuid4

from engine.schema import encoder_only_notes, validate_params
from . import priority
from .errors import ApiError, busy, not_found, not_ready
from .media import HOSTED, IMAGES, VIDEOS, direct_response, drive_link, extract_jpeg, inspect_media, validate_url

MAX_BYTES = 4*1024**3


class MediaStore:
    def __init__(self, ctx, fetch=direct_response):
        self.ctx = ctx
        self.fetch = fetch
        self.root = Path(ctx.content_dir) / f'msu-{ctx.session_id}'
        self.records, self.previews, self.pins = {}, {}, {}
        self.lock = threading.RLock()
        self.pool = ThreadPoolExecutor(max_workers=2,thread_name_prefix='msu-source')
        self.preview_pool = ThreadPoolExecutor(max_workers=1,thread_name_prefix='msu-preview')
        self.closed = threading.Event()

    def close(self):
        self.closed.set()
        self.pool.shutdown(wait=False,cancel_futures=True)
        self.preview_pool.shutdown(wait=False,cancel_futures=True)

    def snapshot(self, record):
        return copy.deepcopy({k:v for k,v in record.items() if not k.startswith('_')})

    def _get(self, records, ident, name):
        if ident not in records:
            raise not_found(name)
        return records[ident]

    def list(self):
        with self.lock:
            return [self.snapshot(x) for x in reversed(list(self.records.values()))]

    def get(self, ident):
        with self.lock:
            return self.snapshot(self._get(self.records,ident,'Source'))

    def path(self, ident):
        with self.lock:
            r = self._get(self.records,ident,'Source')
            if r['state'] != 'ready':
                raise not_ready('Source is not ready')
            return r['_path']

    def add(self,url):
        canonical,is_drive = drive_link(url)
        public_url = validate_url(url)
        with self.lock:
            if sum(r['state'] in ('queued','downloading','probing') for r in self.records.values()) >= 4 or len(self.records)>=50:
                raise busy('Too many sources; wait for an active download or delete old sources.')
            ident = uuid4().hex[:16]
            row = dict(id=ident,url=f'{public_url.scheme}://{public_url.hostname}',state='queued',progress={},error=None,
                       filename=None, meta=None,created_at=time.time())
            self.records[ident] = row
            self.pool.submit(self._download, row, canonical, is_drive)
            return self.snapshot(row)

    def delete(self,ident):
        with self.lock:
            r = self._get(self.records,ident,'Source')
            if self.pins.get(ident,0) or r['state'] not in ('ready','failed'):
                raise busy('Source is in use')
            shutil.rmtree(self.root/'sources'/ident,ignore_errors=True)
            self.records.pop(ident)

    def pin(self,ident):
        with self.lock:
            path = self.path(ident)
            self.pins[ident] = self.pins.get(ident,0)+1
            return path

    def unpin(self,ident):
        with self.lock:
            n = self.pins.get(ident,0)
            if n>1:
                self.pins[ident] = n-1
            else:
                self.pins.pop(ident,None)

    def frame(self,ident,t,w,thumbnail=False):
        path = self.pin(ident)
        try:
            meta = self.get(ident)['meta']
            if meta['kind']=='image':
                t=0
            elif meta['duration_s'] and t>=meta['duration_s']:
                raise ApiError(422,'no_frame','Choose a timestamp before the end of the video.')
            if thumbnail:
                return path.with_name('thumbnail.jpg').read_bytes()
            return extract_jpeg(path,t,w)
        finally:
            self.unpin(ident)

    def _progress(self,r,n,total,elapsed):
        rate = n/max(elapsed,.1)
        p = dict(bytes=n,total=total,pct=min(100,round(100*n/total,1)) if total else None,
                 speed_bps=rate,eta_s=max(0,total-n)/rate if total and rate else None)
        with self.lock:
            r['progress'] = p
        self.ctx.bus.emit('info','download','source',f'Downloaded {n/1048576:.1f} MiB',kind='progress',
                          data={'source_id':r['id']},progress=dict(stage_id='source',pct=p['pct'], current=n,total=total,rate=rate,eta=p['eta_s']))

    def _hosted(self,url,out,row):
        if not shutil.which('yt-dlp'):
            # Setup already installs this utility; avoid a concurrent pip resolver.
            raise not_ready('Run Setup before using YouTube or Vimeo links.')
        # Only recognized HTTPS video identifiers reach yt-dlp. Disable local
        # config, helper plugins and inherited proxies.
        u = urlsplit(url)
        if u.hostname in {'vimeo.com','www.vimeo.com','player.vimeo.com'}:
            import re
            if not re.fullmatch(r'/(?:video/)?\d+(?:/[a-zA-Z0-9]+)?/?',u.path):
                raise ApiError(422,'invalid_url','Use a direct Vimeo video page.')
            url = 'https://'+u.hostname+u.path
        else:
            from urllib.parse import parse_qs
            import re
            vid = u.path.rsplit('/',1)[-1] if u.hostname=='youtu.be' or u.path.startswith(('/shorts/','/live/')) else parse_qs(u.query).get('v',[''])[0]
            if not re.fullmatch(r'[A-Za-z0-9_-]{11}',vid):
                raise ApiError(422,'invalid_url','Use a direct YouTube video page, not a playlist.')
            url = 'https://www.youtube.com/watch?v='+vid
        command = [sys.executable,'-m','yt_dlp','--ignore-config','--no-plugin-dirs','--no-playlist','--no-warnings',
                   '--socket-timeout','20','--retries','2','--newline','--progress','--max-filesize',str(MAX_BYTES),
                   '--merge-output-format','mp4','--no-cache-dir','--restrict-filenames','-o',str(out/'video.%(ext)s'),url]
        log = out/'download.log'
        with log.open('w') as fout, log.open('r') as fin, subprocess.Popen(priority.low_priority(command),stdout=fout,stderr=fout,start_new_session=True,
                    env=priority.child_env({k:v for k,v in os.environ.items() if 'proxy' not in k.lower() and not k.startswith('YT_DLP')})) as proc:
            try:
                end = time.monotonic()+1800
                while proc.poll() is None:
                    line = fin.readline()
                    if line.startswith('[download]'):
                        self.ctx.bus.info('download','hosted',line.strip()[:300])
                    if self.closed.wait(.15) or time.monotonic()>end:
                        raise ApiError(422,'download_failed','Hosted video download was interrupted or timed out.')
                if proc.returncode:
                    raise ApiError(422,'hosted_failed','Hosted video could not be downloaded. Try a direct file or a public Drive link.')
            finally:
                if proc.poll() is None:
                    os.killpg(proc.pid,signal.SIGKILL)
                    proc.wait()
        log.unlink(missing_ok=True)
        path = next((p for p in out.glob('video.*') if p.suffix.lower() in VIDEOS),None)
        if not path:
            raise ApiError(422,'hosted_failed','The hosted page did not return a video.')
        return path

    def _download(self,row,url,is_drive):
        ident = row['id']
        stage = 'source:'+ident
        folder = self.root/'sources'/ident
        partial = folder/'download.part'
        self.ctx.activity.begin(stage,'Download source')
        try:
            folder.mkdir(parents=True,exist_ok=True)
            with self.lock:
                row['state']='downloading'
            self.ctx.bus.state('source',ident,'downloading')
            if urlsplit(url).hostname in HOSTED:
                path = self._hosted(url,folder,row)
            else:
                with self.fetch(url) as (res,actual_url), partial.open('wb') as f:
                    if not 200<=res.status<300 or 'html' in res.headers.get('Content-Type','').lower():
                        raise ApiError(422,'private_drive' if is_drive else 'not_media',
                                       'Set this Drive file to Anyone with the link.' if is_drive else 'The link is not a direct media file or is private.')
                    total = int(res.headers.get('Content-Length') or 0) or None
                    n,last,start = 0,0,time.monotonic()
                    for chunk in res.stream(256*1024,decode_content=False):
                        if self.closed.is_set() or time.monotonic()-start>1800:
                            raise ApiError(422,'download_failed','Source download timed out or was interrupted.')
                        if n==0 and chunk[:512].lstrip().lower().startswith((b'<!doctype',b'<html')):
                            raise ApiError(422,'private_drive' if is_drive else 'not_media','Set this Drive file to Anyone with the link.' if is_drive else 'This link returned HTML, not a media file.')
                        n += len(chunk)
                        if n>MAX_BYTES or (total and total>MAX_BYTES) or shutil.disk_usage(folder).free<256*1024**2:
                            raise ApiError(422,'size_limit','File is too large or the Colab disk is nearly full.')
                        f.write(chunk)
                        now=time.monotonic()
                        if now-last>=1:
                            self._progress(row,n,total,now-start)
                            last=now
                    if not n or (total and n!=total):
                        raise ApiError(422,'incomplete_download','Media download was incomplete.')
                    self._progress(row,n,total or n,time.monotonic()-start)
                    name=Path(unquote(urlsplit(actual_url).path)).name
                    suffix=Path(name.lower()).suffix
                path=folder/('media'+(suffix if suffix in IMAGES|VIDEOS else '.bin'))
                partial.replace(path)
            with self.lock:
                row['state']='probing'
            self.ctx.activity.update(stage,stage='Inspect source media')
            self.ctx.bus.state('source',ident,'probing')
            meta,suffix = inspect_media(path)
            if path.suffix not in IMAGES|VIDEOS or (meta['kind']=='image' and path.suffix not in IMAGES):
                new=path.with_suffix(suffix)
                path.rename(new)
                path=new
            (folder/'thumbnail.jpg').write_bytes(extract_jpeg(path))
            with self.lock:
                row.update(state='ready',meta=meta,_path=path,filename=path.name)
            self.ctx.bus.state('source',ident,'ready')
        except Exception as exc:
            msg = exc.message if isinstance(exc,ApiError) else 'Could not read the public media link or write to Colab storage.'
            with self.lock:
                row.update(state='failed',error=dict(code=exc.code if isinstance(exc,ApiError) else 'download_failed',message=msg))
            shutil.rmtree(folder,ignore_errors=True)
            self.ctx.bus.error('download','source',msg,data={'source_id':ident})
        finally:
            self.ctx.activity.end(stage)

    def create_preview(self,ident,t,params):
        clean,errors=validate_params(params)
        if errors:
            raise ApiError(422,'invalid_params','Fix the preview settings.',errors)
        if self.ctx.setup.status()['state']!='done':
            raise not_ready('Complete setup before starting a preview.')
        guard=getattr(self.ctx,'memguard',None)
        if guard is not None and not guard.optional_load_allowed():
            raise busy('Memory is tight right now; previews are paused until the machine has room.')
        if self.ctx.jobs.active_job_id():
            raise busy('A job is running; previews wait until it finishes so the job keeps all memory.')
        with self.lock:
            if sum(r['state'] in ('queued','running') for r in self.previews.values())>=2 or len(self.previews)>=100:
                raise busy('Preview capacity reached; wait for earlier previews or start a new session.')
            source=self.get(ident)
            if source['meta'] and source['meta']['kind']=='image':
                t=0
            if source['meta'] and source['meta']['duration_s'] and t>=source['meta']['duration_s']:
                raise ApiError(422,'no_frame','Choose a timestamp before the end of the video.')
            path=self.pin(ident)
            pid=uuid4().hex[:16]
            row=dict(id=pid,source_id=ident,t=t,state='queued',error=None,timings={},width=None,height=None,in_width=None,in_height=None,
                     notes=encoder_only_notes(clean,source['meta']['kind']),created_at=time.time())
            self.previews[pid]=row
            self.preview_pool.submit(self._preview,row,path,clean)
            return self.snapshot(row)

    def shed_optional(self):
        """Drop finished previews (files on disk, decoded copies in the page cache). Returns how many."""
        n=0
        with self.lock:
            for pid,row in list(self.previews.items()):
                if row['state'] in ('done','failed'):
                    shutil.rmtree(self.root/'previews'/pid,ignore_errors=True)
                    row.update(state='failed',error=dict(code='preview_dropped',message='Preview was freed to save memory.'))
                    n+=1
        return n

    def preview(self,pid):
        with self.lock:
            return self.snapshot(self._get(self.previews,pid,'Preview'))

    def preview_path(self,pid,before=False):
        if self.preview(pid)['state']!='done':
            raise not_ready('Preview is not ready.')
        return self.root/'previews'/pid/('before.png' if before else 'after.png')

    def _preview(self,row,path,params):
        ident,pid=row['source_id'],row['id']
        folder=self.root/'previews'/pid
        try:
            folder.mkdir(parents=True,exist_ok=True)
            with self.lock:
                row['state']='running'
            self.ctx.bus.state('preview',pid,'running')
            data=self.ctx.engine.run(pid,dict(op='preview',source=str(path), t=row['t'],params=params,
                                             before=str(folder/'before.png'),after=str(folder/'after.png')))
            with self.lock:
                row.update(state='done',**data)
            self.ctx.bus.state('preview',pid,'done')
        except Exception as exc:
            msg=self.ctx.bus.error('engine','preview',str(exc),data={'preview_id':pid})['message']
            with self.lock:
                row.update(state='failed',error=dict(code='preview_failed',message=msg))
            shutil.rmtree(folder,ignore_errors=True)
        finally:
            self.unpin(ident)
