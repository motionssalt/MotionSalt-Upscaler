FROM python:3.12-slim-bookworm
RUN apt-get update && apt-get install -y --no-install-recommends ffmpeg procps ca-certificates curl \
 && rm -rf /var/lib/apt/lists/*
RUN pip install --no-cache-dir ipykernel ipython fastapi "uvicorn[standard]" "qrcode[pil]" requests requests-toolbelt numpy
