from fastapi import APIRouter, Depends
from pydantic import BaseModel


class Start(BaseModel):
    warmup: bool = False


class Retry(BaseModel):
    step: str | None = None


def build_router(ctx, require_auth):
    router = APIRouter(prefix='/api/v1/setup', dependencies=[Depends(require_auth)])

    @router.get('/status')
    def status():
        return ctx.setup.status()

    @router.post('/start', status_code=202)
    def start(body: Start = Start()):
        return ctx.setup.start(warmup=body.warmup)

    @router.post('/retry', status_code=202)
    def retry(body: Retry = Retry()):
        return ctx.setup.start(retry=True, step=body.step)

    return router
