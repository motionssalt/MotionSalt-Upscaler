# Kroteus V15.5 / Proteus V3 backup — 2026-12-17 revision

This is the revised public Colab export downloaded on 2026-12-17. It still uses the same four Proteus V3 TensorRT engines as the earlier backup, but the pipeline code has changed.

## Revision changes observed

- GPU-based original-detail recovery was added, with a CPU fallback.
- CUDA stream/buffer handling and frame buffering were revised for throughput.
- Tile-position and weight-buffer caching were added.
- TensorRT inference is wrapped with `torch.inference_mode()`.
- Rotation detection reads FFprobe side-data as well as legacy tags.
- Frame-progress output is throttled and FFmpeg startup wait time is shorter.
- Several UI defaults changed, including detail recovery, output resize, quality, and color metadata.
- The standalone runtime-restart cell from the prior export is no longer present.

## Model wiring

The setup cell still retrieves dependency cache data from `legend2008/kzm-cache-v4` and TensorRT engines from `legend2008/proteus-v3-backup`, places them in `/tmp/models`, and loads the selected `.trt` file with `trt.Runtime.deserialize_cuda_engine()`.

The four model assets and their SHA-256 hashes are unchanged from the previous backup and are attached to the corresponding GitHub release.

## Security

The original notebook contained a plaintext Hugging Face credential. It was removed from this public backup. Store any replacement credential in a secret or environment variable, never in the notebook or Git history.
