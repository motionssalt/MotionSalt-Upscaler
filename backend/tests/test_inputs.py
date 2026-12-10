"""F4: upload through the tunnel + files already in the Colab input folder. Auth, caps, path safety, cleanup."""
import os
import shutil
import subprocess
import time

import pytest
from fastapi.testclient import TestClient

from msu import inputs
from msu.context import Context
from msu.server import create_app


@pytest.fixture
def api(tmp_path):
    if not shutil.which('ffmpeg'):
        pytest.skip('ffmpeg is required')
    clip = tmp_path / 'clip-src.mp4'
    subprocess.run(['ffmpeg', '-v', 'error', '-f', 'lavfi', '-i', 'testsrc2=s=128x96:r=12:d=2', '-c:v', 'mpeg4', str(clip)], check=True)
    ctx = Context(content_dir=str(tmp_path / 'content'), log_dir=str(tmp_path / 'logs'))
    with TestClient(create_app(ctx), headers={'Authorization': 'Bearer ' + ctx.token}) as c:
        yield ctx, c, clip
    ctx.close()


def wait_ready(c, ident):
    for _ in range(300):
        r = c.get(f'/api/v1/sources/{ident}').json()
        if r['state'] in ('ready', 'failed'):
            return r
        time.sleep(.02)
    pytest.fail(str(r))


def settle(path):
    old = time.time() - 60
    os.utime(path, (old, old))


# ---- advertised ----------------------------------------------------------------------------------------------
def test_capabilities_advertise_new_inputs(api):
    ctx, c, _ = api
    caps = c.get('/api/v1/capabilities').json()
    assert caps['features']['upload'] is True and caps['features']['local_files'] is True
    assert caps['limits']['upload_max_bytes'] == inputs.UPLOAD_MAX_BYTES
    assert caps['limits']['local_folder'] == inputs.INPUT_FOLDER_NAME
    assert inputs.input_dir(ctx.content_dir).is_dir()   # exists from the start so it shows in Colab's file panel


def test_every_new_endpoint_requires_auth(api):
    ctx, c, clip = api
    bare = TestClient(c.app)
    for method, url, kw in [('post', '/api/v1/sources/upload?filename=a.mp4', dict(content=b'x')),
                            ('post', '/api/v1/sources/local', dict(json={'name': 'a.mp4'})),
                            ('get', '/api/v1/colab-files', {}),
                            ('delete', '/api/v1/colab-files?name=a.mp4', {})]:
        r = getattr(bare, method)(url, **kw)
        assert r.status_code == 401, (url, r.status_code)


# ---- method 1: upload through the tunnel ---------------------------------------------------------------------
def test_upload_end_to_end(api):
    ctx, c, clip = api
    data = clip.read_bytes()
    r = c.post('/api/v1/sources/upload?filename=My%20holiday.MP4', content=data, headers={'Content-Type': 'application/octet-stream'})
    assert r.status_code == 201, r.text
    s = r.json()
    assert s['state'] == 'ready' and s['origin'] == 'upload' and s['filename'] == 'My holiday.MP4'
    assert s['meta']['kind'] == 'video' and s['meta']['width'] == 128 and s['meta']['size_bytes'] == len(data)
    assert c.get(f"/api/v1/sources/{s['id']}/thumbnail").content.startswith(b'\xff\xd8')
    assert c.get(f"/api/v1/sources/{s['id']}/frame?t=0.5&w=64").content.startswith(b'\xff\xd8')
    assert not list((ctx.sources.root / 'sources' / s['id']).glob('*.part'))
    assert c.delete(f"/api/v1/sources/{s['id']}").status_code == 204
    assert not (ctx.sources.root / 'sources' / s['id']).exists()


def test_upload_over_limit_by_content_length_is_refused_and_leaves_nothing(api, monkeypatch):
    ctx, c, clip = api
    monkeypatch.setattr(inputs, 'UPLOAD_MAX_BYTES', 1000)
    r = c.post('/api/v1/sources/upload?filename=big.mp4', content=b'x' * 2000)
    assert r.status_code == 413 and r.json()['error']['code'] == 'upload_too_large'
    assert r.json()['error']['detail']['max_bytes'] == 1000
    assert c.get('/api/v1/sources').json()['sources'] == []


def test_upload_over_limit_without_content_length_is_cut_off(api, monkeypatch):
    ctx, c, clip = api
    monkeypatch.setattr(inputs, 'UPLOAD_MAX_BYTES', 300_000)

    def gen():                           # chunked: no Content-Length, so only the streaming cap can stop it
        for _ in range(40):
            yield b'z' * 20_000
    r = c.post('/api/v1/sources/upload?filename=big.mp4', content=gen())
    assert r.status_code == 413, r.text
    assert c.get('/api/v1/sources').json()['sources'] == []
    assert not list((ctx.sources.root / 'sources').glob('*/*'))


@pytest.mark.parametrize('name', ['../evil.mp4', '..%2Fevil.mp4', 'a/b.mp4', 'a%5Cb.mp4', '.hidden.mp4', 'x.exe', 'noext', 'nul%00.mp4', '%20'])
def test_upload_rejects_unsafe_or_unsupported_names(api, name):
    ctx, c, clip = api
    r = c.post(f'/api/v1/sources/upload?filename={name}', content=b'abc')
    assert r.status_code == 422, (name, r.status_code, r.text)
    assert c.get('/api/v1/sources').json()['sources'] == []
    assert not (ctx.sources.root / 'evil.mp4').exists()


def test_upload_not_media_fails_cleanly(api):
    ctx, c, clip = api
    r = c.post('/api/v1/sources/upload?filename=fake.mp4', content=b'this is not a video' * 100)
    assert r.status_code == 422 and r.json()['error']['code'] == 'not_media'
    assert c.get('/api/v1/sources').json()['sources'] == []
    assert not list((ctx.sources.root / 'sources').glob('*'))


def test_upload_empty_body_refused(api):
    ctx, c, clip = api
    assert c.post('/api/v1/sources/upload?filename=a.mp4', content=b'').status_code == 422


def test_upload_refused_when_disk_would_fill(api, monkeypatch):
    ctx, c, clip = api
    monkeypatch.setattr(inputs, 'DISK_RESERVE_BYTES', 1 << 60)
    r = c.post('/api/v1/sources/upload?filename=a.mp4', content=clip.read_bytes())
    assert r.status_code == 507 and r.json()['error']['code'] == 'disk_full'
    assert c.get('/api/v1/sources').json()['sources'] == []


def test_upload_counts_towards_source_capacity(api):
    ctx, c, clip = api
    data = clip.read_bytes()
    ids = []
    for i in range(3):
        r = c.post(f'/api/v1/sources/upload?filename=c{i}.mp4', content=data)
        assert r.status_code == 201
        ids.append(r.json()['id'])
    assert len(c.get('/api/v1/sources').json()['sources']) == 3


# ---- method 2: files already in the Colab folder -------------------------------------------------------------
def put(ctx, clip, name='big movie.mp4', old=True):
    dest = inputs.input_dir(ctx.content_dir) / name
    shutil.copy(clip, dest)
    if old:
        settle(dest)
    return dest


def test_listing_shows_only_videos_in_the_folder(api):
    ctx, c, clip = api
    folder = inputs.input_dir(ctx.content_dir)
    put(ctx, clip)
    (folder / 'notes.txt').write_text('x')
    (folder / '.hidden.mp4').write_bytes(b'x')
    (folder / 'sub').mkdir()
    shutil.copy(clip, folder / 'sub' / 'inner.mp4')
    outside = ctx.content_dir + '/outside.mp4'
    shutil.copy(clip, outside)
    os.symlink(outside, folder / 'link.mp4')
    r = c.get('/api/v1/colab-files').json()
    assert r['folder'] == inputs.INPUT_FOLDER_NAME
    assert [f['name'] for f in r['files']] == ['big movie.mp4']
    f = r['files'][0]
    assert f['settled'] is True and f['in_use'] is False and f['size_bytes'] == clip.stat().st_size
    assert r['disk_free_gb'] > 0 and r['total_bytes'] == f['size_bytes']


def test_recent_file_is_flagged_and_refused_until_settled(api):
    ctx, c, clip = api
    put(ctx, clip, 'fresh.mp4', old=False)
    f = c.get('/api/v1/colab-files').json()['files'][0]
    assert f['settled'] is False
    r = c.post('/api/v1/sources/local', json={'name': 'fresh.mp4'})
    assert r.status_code == 409 and r.json()['error']['code'] == 'file_changing'
    settle(inputs.input_dir(ctx.content_dir) / 'fresh.mp4')
    assert c.post('/api/v1/sources/local', json={'name': 'fresh.mp4'}).status_code == 202


def test_pick_runs_in_place_and_never_deletes_the_users_file(api):
    ctx, c, clip = api
    path = put(ctx, clip)
    r = c.post('/api/v1/sources/local', json={'name': path.name})
    assert r.status_code == 202, r.text
    s = wait_ready(c, r.json()['id'])
    assert s['state'] == 'ready' and s['origin'] == 'colab_folder' and s['filename'] == path.name
    assert s['meta']['width'] == 128
    assert c.get(f"/api/v1/sources/{s['id']}/thumbnail").content.startswith(b'\xff\xd8')
    assert c.get(f"/api/v1/sources/{s['id']}/frame?t=0.2&w=64").content.startswith(b'\xff\xd8')
    assert c.get('/api/v1/colab-files').json()['files'][0]['in_use'] is True
    assert c.delete(f'/api/v1/colab-files?name={path.name}').status_code == 409      # selected: not deletable
    assert c.delete(f"/api/v1/sources/{s['id']}").status_code == 204
    assert path.is_file(), 'removing the source must not delete the file the user uploaded'
    assert not (ctx.sources.root / 'sources' / s['id']).exists()
    assert c.delete(f'/api/v1/colab-files?name={path.name}').status_code == 204      # explicit delete frees space
    assert not path.exists()


def test_pick_fails_cleanly_when_the_file_is_not_media(api):
    ctx, c, clip = api
    bad = inputs.input_dir(ctx.content_dir) / 'broken.mp4'
    bad.write_bytes(b'not a video' * 50)
    settle(bad)
    s = wait_ready(c, c.post('/api/v1/sources/local', json={'name': 'broken.mp4'}).json()['id'])
    assert s['state'] == 'failed' and s['error']['code'] == 'not_media'
    assert bad.is_file()


def test_file_removed_after_pick_is_reported(api):
    ctx, c, clip = api
    path = put(ctx, clip)
    s = wait_ready(c, c.post('/api/v1/sources/local', json={'name': path.name}).json()['id'])
    path.unlink()
    r = c.post('/api/v1/jobs', json={'source_id': s['id'], 'params': {}})
    assert r.status_code in (409, 410, 422), r.text
    with pytest.raises(Exception):
        ctx.sources.path(s['id'])


@pytest.mark.parametrize('name', ['../clip-src.mp4', '/etc/passwd', 'sub/x.mp4', '..\\x.mp4', '.hidden.mp4', 'a\x00.mp4', 'x.sh', ' '])
def test_pick_rejects_traversal_and_bad_names(api, name):
    ctx, c, clip = api
    r = c.post('/api/v1/sources/local', json={'name': name})
    assert r.status_code in (404, 422), (name, r.status_code)
    r = c.delete('/api/v1/colab-files', params={'name': name})
    assert r.status_code in (404, 422), (name, r.status_code)


def test_symlink_pointing_outside_the_folder_is_refused(api):
    ctx, c, clip = api
    outside = ctx.content_dir + '/secret.mp4'
    shutil.copy(clip, outside)
    settle(outside)
    os.symlink(outside, inputs.input_dir(ctx.content_dir) / 'link.mp4')
    assert c.post('/api/v1/sources/local', json={'name': 'link.mp4'}).status_code in (404, 422)
    assert c.delete('/api/v1/colab-files', params={'name': 'link.mp4'}).status_code in (404, 422)
    assert os.path.exists(outside)


def test_unknown_picks_are_404(api):
    ctx, c, clip = api
    assert c.post('/api/v1/sources/local', json={'name': 'nope.mp4'}).status_code == 404


def test_old_url_flow_still_works_beside_new_methods(api):
    ctx, c, clip = api
    r = c.post('/api/v1/sources', json={'url': 'ftp://example.com/x.mp4'})
    assert r.status_code == 422
