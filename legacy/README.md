# Legacy (Gradio) version

The original MotionSalt Upscaler runs entirely inside one Colab cell and shows a Gradio web UI.
It still works and is kept for anyone who prefers it.

- Notebook: [`MotionSalt_Upscaler.ipynb`](../MotionSalt_Upscaler.ipynb) (unchanged path, so old Colab links keep working)
- Open in Colab: https://colab.research.google.com/github/motionssalt/MotionSalt-Upscaler/blob/main/MotionSalt_Upscaler.ipynb
- Frozen snapshot tag: [`legacy-v15.5`](https://github.com/motionssalt/MotionSalt-Upscaler/tree/legacy-v15.5)
- The legacy notebook downloads root `proteus_core.py` from `main` on every run. That file is FROZEN - never edit it. The new engine lives in `backend/engine/`.

## Legacy vs new

| | Legacy (Gradio) | New (App) |
|---|---|---|
| Colab start time | about 5 minutes | about 30 seconds (connect only) |
| Interface | Gradio page | native Android app |
| Setup | inside the cell, blocking | step by step from the app with progress |
| Logs | last 400 lines, silent gaps | full live logger with heartbeat, never silent |
| Preview | none | single-frame before/after preview |
| Result | auto temp upload | direct download, temp link only on request |
