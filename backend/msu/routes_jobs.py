from fastapi import APIRouter, Depends
from fastapi.responses import FileResponse
from pydantic import BaseModel, Field

from .errors import ApiError, not_found


class JobInput(BaseModel):
    source_id: str
    params: dict = Field(default_factory=dict)


class TempInput(BaseModel):
    force: bool = False


def build_router(ctx,require_auth):
    r=APIRouter(prefix='/api/v1/jobs',dependencies=[Depends(require_auth)])
    @r.post('',status_code=202)
    def create(body: JobInput): return ctx.jobs.create(body.source_id,body.params)
    @r.get('')
    def listing(): return {'jobs':ctx.jobs.list()}
    @r.get('/{ident}')
    def get(ident: str): return ctx.jobs.get(ident)
    @r.post('/{ident}/cancel')
    def cancel(ident: str): return ctx.jobs.cancel(ident)
    @r.post('/{ident}/pause')
    @r.post('/{ident}/resume')
    def unsupported(ident: str):
        ctx.jobs.get(ident)
        raise ApiError(501,'unsupported','Pause is not supported reliably for GPU and FFmpeg processes.')
    @r.delete('/{ident}',status_code=204)
    def delete(ident: str): ctx.jobs.delete(ident)
    @r.api_route('/{ident}/output',methods=['GET','HEAD'])
    def output(ident: str):
        path,meta=ctx.jobs.output(ident)
        return FileResponse(path,media_type=meta['mime'],filename=meta['filename'],content_disposition_type='inline')
    @r.get('/{ident}/thumbnail')
    def thumb(ident: str):
        path,_=ctx.jobs.output(ident)
        p=path.with_name('thumbnail.jpg')
        if not p.is_file(): raise not_found('Thumbnail')
        return FileResponse(p,media_type='image/jpeg')
    @r.get('/{ident}/temp-link')
    def temp(ident: str): return ctx.jobs.temp(ident)
    @r.post('/{ident}/temp-link',status_code=202)
    def create_temp(ident: str,body: TempInput=TempInput()): return ctx.jobs.temp(ident,create=True,force=body.force)
    return r
