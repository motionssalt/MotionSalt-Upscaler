import threading

from fastapi import APIRouter, Depends, Query, Request
from fastapi.responses import FileResponse, Response
from pydantic import BaseModel, Field


class SourceInput(BaseModel):
    url: str = Field(min_length=1,max_length=4096)


class LocalInput(BaseModel):
    name: str = Field(min_length=1,max_length=255)


class PreviewInput(BaseModel):
    t: float = Field(default=0,ge=0,allow_inf_nan=False)
    params: dict = Field(default_factory=dict)


_DECODE=threading.BoundedSemaphore(2)   # a decoded 4K frame is tens of MB: never more than two at once


def _preview_response(ctx,pid,before,w,fmt):
    """Preview PNGs are 16-bit at the upscaled size (4K class). Without options the file is served unchanged (old apps).
    With `w` (max width) and/or `fmt` the server returns an 8-bit, area-resized image the phone can always decode."""
    path=ctx.sources.preview_path(pid,before)
    if not w and not fmt:
        return FileResponse(path,media_type='image/png')
    import io
    from PIL import Image
    with _DECODE, Image.open(path) as im:
        im=im.convert('RGB')
        if w and im.width>w:
            im=im.resize((w,max(1,round(im.height*w/im.width))),Image.LANCZOS)
        buf=io.BytesIO()
        if fmt=='jpeg':
            im.save(buf,'JPEG',quality=90); mime='image/jpeg'
        else:
            im.save(buf,'PNG'); mime='image/png'
    return Response(buf.getvalue(),media_type=mime)


def build_router(ctx, require_auth):
    router=APIRouter(prefix='/api/v1',dependencies=[Depends(require_auth)])
    @router.post('/sources', status_code=202)
    def add(body: SourceInput):
        return ctx.sources.add(body.url.strip())
    @router.post('/sources/upload', status_code=201)
    async def upload(request: Request,filename: str=Query(...,min_length=1,max_length=255)):
        return await ctx.sources.upload(request,filename)
    @router.post('/sources/local', status_code=202)
    def add_local(body: LocalInput):
        return ctx.sources.add_local(body.name)
    @router.get('/colab-files')
    def colab_files():
        return ctx.sources.input_files()
    @router.delete('/colab-files', status_code=204)
    def delete_colab_file(name: str=Query(...,min_length=1,max_length=255)):
        ctx.sources.delete_input_file(name)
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
    def preview_img(pid: str,w: int=Query(0,ge=0,le=4096),fmt: str=Query('',pattern='^(png|jpeg)?$')):
        return _preview_response(ctx,pid,False,w,fmt)
    @router.get('/previews/{pid}/before')
    def preview_before(pid: str,w: int=Query(0,ge=0,le=4096),fmt: str=Query('',pattern='^(png|jpeg)?$')):
        return _preview_response(ctx,pid,True,w,fmt)
    return router
