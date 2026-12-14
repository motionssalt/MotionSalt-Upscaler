# Kroteus V15.5 / Proteus V3 backup

This backup preserves the public KZM.FX Kroteus V15.5 Colab notebook and the four TensorRT engine files it downloads for the Proteus V3 pipeline.

## Contents

- `notebook/Kroteus_V15.5_redacted.ipynb`: notebook export with the embedded Hugging Face token removed.
- `models/*.trt`: serialized TensorRT engines for 1x/2x and FP16/FP32 operation.
- `SHA256SUMS`: integrity hashes for the engine files.

## Wiring

1. The setup cell installs/imports Python, CUDA, PyTorch, TensorRT, OpenCV, and supporting packages.
2. It uses Hugging Face repositories `legend2008/kzm-cache-v4` for cached dependency wheels and `legend2008/proteus-v3-backup` for the TensorRT engines.
3. Engines are placed in `/tmp/models`.
4. The selected engine is loaded with `trt.Runtime.deserialize_cuda_engine()`.
5. Frames are converted to tensors, processed in tiled CUDA/TensorRT inference, and assembled into an image or video output.
6. FFmpeg handles video input/output and audio handling; the neural upscaling itself is performed by the TensorRT engine.

## Engine selection

- `prob-v3-fgnet-fp16-576x672-1x.trt`: FP16, 1x
- `prob-v3-fgnet-fp16-576x672-2x.trt`: FP16, 2x
- `prob-v3-fgnet-fp32-576x672-1x.trt`: FP32, 1x
- `prob-v3-fgnet-fp32-576x672-2x.trt`: FP32, 2x

## Security note

The original notebook contained a Hugging Face access token in plaintext. It is intentionally absent from this backup. Any replacement credential should be stored as a secret or environment variable, never committed to Git.

The `.trt` files are compiled TensorRT engines, not encrypted archives. They are less portable and harder to reverse engineer than ordinary framework checkpoints, but anyone who obtains the files can copy and use them on a compatible TensorRT/CUDA system.
