import shutil
from pathlib import Path

from msu.setup import WEIGHTS
from test_jobs import poll
from test_sources import source_api


def test_synthetic_pipeline_and_status(source_api,tmp_path):
    ctx,api=source_api
    assert api.post('/api/v1/selftest').status_code==409
    ctx.setup.state='done'
    ctx.probes.gpu=lambda: dict(name='Mock T4',util=10)
    models=tmp_path/'models';models.mkdir()
    for name in WEIGHTS:
        with (models/name).open('wb') as out:
            out.truncate(1000001)
    calls=[]
    def fake(owner,payload):
        calls.append(payload['op'])
        if payload['op']=='probe':
            return {'mode':'Fake'}
        assert Path(payload['source']).is_file()
        if payload['op']=='preview':
            return {'width':384,'height':256}
        path=Path(payload['output_dir'])/'upscaled.mp4'
        shutil.copyfile(payload['source'],path)
        return {'path':str(path)}
    ctx.engine.run=fake
    assert api.post('/api/v1/selftest').status_code==202
    result=poll(api,'/api/v1/selftest',{'done','failed'})
    assert result['state']=='done',result
    assert len(result['checks'])==9 and all(c['state']=='pass' for c in result['checks'])
    assert not result['quiet_gaps'] and calls==['probe','preview','run']
