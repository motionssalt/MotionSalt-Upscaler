import hashlib
import shutil
import threading
import time
from pathlib import Path

from msu.worker import WorkerCancelled
from test_sources import source_api, await_state


def poll(api,url,final):
    for _ in range(250):
        obj=api.get(url).json()
        if obj['state'] in final:
            return obj
        time.sleep(.02)
    raise AssertionError(obj)


def test_queue_cancel_range_and_temp_link(source_api):
    ctx,api=source_api
    source=api.post('/api/v1/sources',json={'url':'https://example.com/clip.mp4'}).json()['id']
    assert await_state(api,'/api/v1/sources/'+source)['state']=='ready'
    ctx.setup.state='done'
    started,go,upload_started,upload_end=(threading.Event() for _ in range(4))
    upload_calls=[]
    def run(ident,payload,on_event,cancellation=None):
        started.set()
        on_event({'stage':'Pass 1 of 1 started'})
        for _ in range(500):
            if cancellation.is_set():
                raise WorkerCancelled('cancelled')
            if go.wait(.01):
                break
        assert go.is_set()
        out=Path(payload['output_dir'])/'result.mp4'
        shutil.copyfile(payload['source'],out)
        return {'path':str(out)}
    def uploader(host,path,progress):
        upload_calls.append(host)
        if host=='litterbox':
            progress(1,2)
            upload_started.set()
            assert upload_end.wait(4)
            raise RuntimeError('failed')
        return 'https://tmpfiles.org/dl/123/clip.mp4'
    ctx.engine.run=run
    ctx.jobs.uploader=uploader
    def create():
        response=api.post('/api/v1/jobs',json={'source_id':source})
        assert response.status_code==202
        return '/api/v1/jobs/'+response.json()['id']
    try:
        first=create()
        assert started.wait(3)
        second=create()
        assert api.get(second).json()['queue_position']==1
        assert api.delete('/api/v1/sources/'+source).status_code==409
        before=api.get('/api/v1/logs').json()['last_seq']
        api.post(first+'/cancel')
        assert poll(api,first,{'cancelled'})['state']=='cancelled'
        go.set()
        completed=poll(api,second,{'failed','completed'})
        assert completed['state']=='completed'
        assert api.post(second+'/pause').status_code==501
        assert api.get(second+'/temp-link').json()['state']=='idle' and not upload_calls
        full=api.get(second+'/output')
        assert full.status_code==200
        assert completed['output']['sha256']==hashlib.sha256(full.content).hexdigest()
        assert api.head(second+'/output').headers['content-length']==str(len(full.content))
        left=api.get(second+'/output',headers={'Range':'bytes=0-199'})
        right=api.get(second+'/output',headers={'Range':'bytes=200-','If-Range':full.headers['etag']})
        assert left.status_code==right.status_code==206 and left.content+right.content==full.content
        assert api.get(second+'/output',headers={'Range':f'bytes={len(full.content)+1}-'}).status_code==416
        events=api.get('/api/v1/logs',params={'after':before}).json()['events']
        assert any(e.get('data',{}).get('state')=='completed' for e in events)
        task=api.post(second+'/temp-link').json()['task_id']
        assert upload_started.wait(3)
        in_flight=api.get(second+'/temp-link').json()
        assert in_flight['state']=='uploading' and in_flight['progress']['pct']==50
        upload_end.set()
        ready=poll(api,second+'/temp-link',{'ready','failed'})
        assert ready['state']=='ready' and ready['host']=='tmpfiles' and ready['task_id']==task
        assert upload_calls==['litterbox','tmpfiles']
        assert api.post(second+'/temp-link').json()['task_id']==task
        ctx.jobs.uploader=lambda *a: (_ for _ in ()).throw(OSError('offline'))
        assert api.post(second+'/temp-link',json={'force':True}).json()['task_id']!=task
        assert 'download directly' in poll(api,second+'/temp-link',{'failed'})['error']
        for _ in range(50):
            if api.delete(second).status_code==204:
                break
            time.sleep(.02)
        assert api.get(second).status_code==404
    finally:
        go.set()
        upload_end.set()
