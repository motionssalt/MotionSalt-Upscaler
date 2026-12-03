from fastapi import APIRouter, Depends, Query
from fastapi.responses import FileResponse, Response
from pydantic import BaseModel, Field


class SourceInput(BaseModel):
    url: str = Field(min_length=1,max_length=4096)


class PreviewInput(BaseModel):
    t: float = Field(default=0,ge=0,allow_inf_nan=False)
    params: dict = Field(default_factory=dict)


def build_router(ctx, require_auth):
    router=APIRouter(prefix='/api/v1',dependencies=[Depends(require_auth)])
    @router.post('/sources', status_code=202)
    def add(body: SourceInput):
        return ctx.sources.add(body.url.strip())
    @router.get('/sources')
    def listing():
        return {'sources':ctx.sources.list()}
    @router.get('/sources/{ident}')
    def get(ident: str):
        return ctx.sources.get(ident)
    @router.delete('/sources/{ident}', status_code=204)
    def delete(ident: str):
        ctx.sources.delete(ident)
    @router.get('/sources/{ident}/frame')
    def frame(ident: str,t: float=Query(0,ge=0,allow_inf_nan=False),w: int=Query(960,ge=32,le=1920)):
        return Response(ctx.sources.frame(ident,t,w),media_type='image/jpeg')
    @router.get('/sources/{ident}/thumbnail')
    def thumb(ident: str):
        return Response(ctx.sources.frame(ident,0,960,True),media_type='image/jpeg')
    @router.post('/sources/{ident}/preview',status_code=202)
    def preview(ident: str,body: PreviewInput):
        return ctx.sources.create_preview(ident,body.t,body.params)
    @router.get('/previews/{pid}')
    def preview_status(pid: str):
        return ctx.sources.preview(pid)
    @router.get('/previews/{pid}/image')
    def preview_img(pid: str):
        return FileResponse(ctx.sources.preview_path(pid),media_type='image/png')
    @router.get('/previews/{pid}/before')
    def preview_before(pid: str):
        return FileResponse(ctx.sources.preview_path(pid,True),media_type='image/png')
    return router
