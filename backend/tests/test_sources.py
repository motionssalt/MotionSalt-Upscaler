import contextlib
import functools
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
import shutil
import subprocess
import threading
import time

import pytest
from fastapi.testclient import TestClient
from msu.context import Context
from msu.errors import ApiError
from msu.media import direct_response, drive_link, public_addresses
from msu.server import create_app


@pytest.fixture
def source_api(tmp_path):
    if not shutil.which('ffmpeg'):
        pytest.skip('ffmpeg is required')
    subprocess.run(['ffmpeg','-v','error','-f','lavfi','-i','testsrc2=s=128x96:r=12:d=2','-c:v','mpeg4',str(tmp_path/'clip.mp4')],check=True)
    (tmp_path/'private.html').write_text('<html>Private</html>')
    server=ThreadingHTTPServer(('127.0.0.1',0),functools.partial(SimpleHTTPRequestHandler,directory=tmp_path))
    thread=threading.Thread(target=server.serve_forever,daemon=True)
    thread.start()
    ctx=Context(content_dir=str(tmp_path),log_dir=str(tmp_path))
    @contextlib.contextmanager
    def fetch(url):
        name = 'private.html' if 'drive.usercontent' in url else url.rsplit('/',1)[-1]
        import msu.media as media
        from urllib.parse import urlsplit
        # Only the in-process fixture may opt in to loopback and its random port.
        original=media.validate_url
        patch=pytest.MonkeyPatch()
        patch.setattr(media,'validate_url',lambda x: urlsplit(x) if x.startswith('http://127.0.0.1:') else original(x))
        try:
            with direct_response(f'http://127.0.0.1:{server.server_port}/{name}',lambda *_:['127.0.0.1']) as reply:
                yield reply
        finally:
            patch.undo()
    ctx.sources.fetch=fetch
    try:
        with TestClient(create_app(ctx),headers={'Authorization':'Bearer '+ctx.token}) as api:
            yield ctx,api
    finally:
        ctx.close()
        server.shutdown()
        server.server_close()
        thread.join(2)


def await_state(api,url):
    for _ in range(200):
        r=api.get(url).json()
        if r['state'] in ('ready','failed','done'):
            return r
        time.sleep(.02)
    pytest.fail(str(r))


def test_download_frames_preview_and_error(source_api):
    ctx,api = source_api
    result=api.post('/api/v1/sources',json={'url':'https://example.com/clip.mp4'})
    assert result.status_code == 202
    url='/api/v1/sources/'+result.json()['id']
    ready=await_state(api,url)
    assert ready['state']=='ready',ready
    assert ready['progress']['pct']==100
    assert ready['meta']['width']==128 and ready['meta']['fps']==12
    frames=[api.get(url+'/frame',params={'t':t}) for t in (0,.5,1.25)]
    assert all(r.status_code==200 and r.content.startswith(b'\xff\xd8') for r in frames)
    assert len({r.content for r in frames})==3
    assert api.get(url+'/frame?t=2').status_code==422
    assert api.get(url+'/thumbnail').status_code==200
    assert api.post(url+'/preview',json={'t':.5}).status_code==409
    ctx.setup.state='done'
    def fake(_id,payload):
        assert payload['t']==.5 and payload['params']['scale']=='1x'
        import numpy as np, cv2
        big=(np.random.RandomState(1).rand(1080,1920,3)*65535).astype('uint16')
        for k in ('before','after'):
            assert cv2.imwrite(payload[k],big)
        return {'width':1920,'height':1080}
    ctx.engine.run=fake
    p=api.post(url+'/preview',json={'t':.5,'params':{'scale':'1x'}}).json()
    assert await_state(api,'/api/v1/previews/'+p['id'])['state']=='done'
    assert api.get('/api/v1/previews/'+p['id']+'/before').headers['content-type']=='image/png'
    # regression (invisible preview): server-side 8-bit, bounded-size delivery for phones
    from io import BytesIO
    from PIL import Image
    small=api.get('/api/v1/previews/'+p['id']+'/image',params={'w':640,'fmt':'jpeg'})
    assert small.status_code==200 and small.headers['content-type']=='image/jpeg' and len(small.content)<len(api.get('/api/v1/previews/'+p['id']+'/image').content)
    img=Image.open(BytesIO(small.content)); assert img.size==(640,360) and img.mode=='RGB'
    assert api.get('/api/v1/previews/'+p['id']+'/image',params={'fmt':'bmp'}).status_code==422
    for link,message in [('https://example.com/private.html','not a direct media'),('https://drive.google.com/file/d/ABC/view','Anyone with the link')]:
        item=api.post('/api/v1/sources',json={'url':link}).json()
        assert message in await_state(api,'/api/v1/sources/'+item['id'])['error']['message']
    assert api.delete(url).status_code==204


def test_drive_and_private_ip_guard():
    assert drive_link('https://drive.google.com/file/d/ABC/view?resourcekey=z')[0].endswith('id=ABC&export=download&confirm=t&resourcekey=z')
    with pytest.raises(ApiError,match='Only public'):
        public_addresses('127.0.0.1',80)
