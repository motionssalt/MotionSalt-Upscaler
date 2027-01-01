import shutil
import threading

from fastapi import APIRouter, Depends
from pydantic import BaseModel

from .errors import ApiError


class StopInput(BaseModel):
    release_runtime: bool = True


class Clean(BaseModel):
    sources: bool = True
    outputs: bool = False


def build_router(ctx,require_auth):
    r=APIRouter(prefix='/api/v1',dependencies=[Depends(require_auth)])
    @r.get('/selftest')
    def report(): return ctx.selftest.status()
    @r.post('/selftest',status_code=202)
    def test(): return ctx.selftest.start()
    @r.get('/benchmark')
    def speed(): return ctx.benchmark.status()
    @r.post('/benchmark',status_code=202)
    def speed_test(): return ctx.benchmark.start()
    @r.post('/shutdown',status_code=202)
    def shutdown(body: StopInput | None = None):
        """The one Stop. Cancels the running job and the queue, refuses new work, then ends the session in order:
        status flush, server and tunnel closed, and (Colab) the runtime released so the GPU and quota are freed.
        The reply goes out first; the stop itself starts 0.6 s later so the phone always gets this answer.
        Old apps call it without a body: that also releases the runtime."""
        if not ctx.shutdown_cb:
            raise ApiError(501,'unsupported','Stop the server process to end this local session.')
        release=True if body is None else body.release_runtime
        first=not ctx.stopping
        ctx.stopping=True
        ctx.release_runtime=release
        cancelled=ctx.jobs.cancel_all()
        if first:
            ctx.bus.info('system','session','Stop requested from the app' + ('; the Colab runtime will be released.' if release else '.'))
            timer=threading.Timer(0.6,ctx.shutdown_cb)
            timer.daemon=True
            timer.start()
        return {'state':'stopping','jobs_cancelled':cancelled,'release_runtime':release}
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
