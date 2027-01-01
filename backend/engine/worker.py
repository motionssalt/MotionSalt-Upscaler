"""One command per child process; stdout is an isolated JSONL channel."""
import contextlib
import json
import os
import sys
import threading


def main():
    fd = os.dup(sys.stdout.fileno())
    with os.fdopen(fd, 'w', encoding='utf-8', buffering=1) as wire:
        os.dup2(sys.stderr.fileno(), sys.stdout.fileno())  # native TRT/CUDA stdout is not protocol data
        lock = threading.Lock()
        def send(kind, **data):
            with lock:
                wire.write(json.dumps({'kind': kind, **data}, ensure_ascii=True) + '\n')
        try:
            req = json.loads(sys.stdin.readline())
            with contextlib.redirect_stdout(sys.stderr):
                from engine.proteus_core import MotionSaltUpscaler
                from engine.schema import validate_params, to_engine_kwargs
                clean, errors = validate_params(req.get('params', {}))
                if errors:
                    raise ValueError("Invalid worker model parameters")
                with MotionSaltUpscaler(req['source'], **to_engine_kwargs(clean), log=lambda msg: send('log', message=str(msg)),
                                        on_speed=lambda rep: send('speed', speed=rep)) as engine:
                    if req['op'] == 'preview':
                        result = engine.preview_frame(req['t'], req['before'], req['after'])
                    elif req['op'] == 'run':
                        path = engine.run(output_dir=req['output_dir'], progress_cb=lambda msg: send('progress', message=msg))
                        result = {'path': path, 'speed': engine.speed_report()}
                    elif req['op'] == 'benchmark':
                        result = engine.benchmark(frames=int(req.get('frames', 200)),
                                                  progress_cb=lambda msg: send('progress', message=msg))
                    elif req['op'] == 'probe':
                        result = {'mode': 'ONNX' if engine._USE_ORT else 'TensorRT'}
                    else:
                        raise ValueError('Unknown operation')
            send('result', result=result)
        except Exception as exc:
            send('error', message=str(exc))
            return 1
    return 0


if __name__ == '__main__':
    raise SystemExit(main())
