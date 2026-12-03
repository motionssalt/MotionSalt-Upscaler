import shutil

from fastapi import APIRouter, Depends
from pydantic import BaseModel

from .errors import ApiError


class Clean(BaseModel):
    sources: bool = True
    outputs: bool = False


def build_router(ctx,require_auth):
    r=APIRouter(prefix='/api/v1',dependencies=[Depends(require_auth)])
    @r.get('/selftest')
    def report(): return ctx.selftest.status()
    @r.post('/selftest',status_code=202)
    def test(): return ctx.selftest.start()
    @r.post('/shutdown',status_code=202)
    def shutdown():
        if not ctx.shutdown_cb:
            raise ApiError(501,'unsupported','Stop the server process to end this local session.')
        ctx.shutdown_cb()
        return {'state':'stopping'}
    @r.get('/storage')
    def storage():
        def size(sub): return sum(p.stat().st_size for p in (ctx.sources.root/sub).rglob('*') if p.is_file())/1e6
        gb=shutil.disk_usage(ctx.content_dir).free/1e9
        return {'disk_free_gb':round(gb,2),'sources_mb':round(size('sources'),2),'outputs_mb':round(size('outputs'),2),'low_disk':gb<1}
    @r.delete('/storage')
    def clean(body:Clean):
        count=dict(sources=0,outputs=0)
        for enabled,manager,name in ((body.sources,ctx.sources,'sources'),(body.outputs,ctx.jobs,'outputs')):
            if enabled:
                for entry in manager.list():
                    try:
                        manager.delete(entry['id'])
                        count[name]+=1
                    except ApiError as exc:
                        if exc.status not in (404,409): raise
        return count
    return r
