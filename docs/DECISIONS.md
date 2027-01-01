# DECISIONS
Mirror of the `decisions` list in BUILD_STATE.json with fuller reasoning. Newest last.

1. Legacy state file archived (git mv) to docs/legacy/BUILD_STATE.legacy.json - the prompt requires a new root BUILD_STATE.json.
2. PAT redacted in docs/BUILD_PROMPT.md - public repo.
3. Backend package name `msu`; engine in `backend/engine`; server never imports numpy/cv2/torch/tensorrt (probes run in subprocesses).
4. Gradle wrapper not committed (cannot download the wrapper jar from the builder sandbox); CI uses gradle/actions/setup-gradle with a pinned Gradle version.
5. UI round 1 (design docs UI_RESEARCH.md, UI_DESIGN.md): material3 1.5.0 stable + BOM 2026.11.01 on compileSdk 37.1; seed #1FA39A, default dark; five-destination shell (bar/rail), no Navigation library; session foreground service of type specialUse (no Android 15 6h dataSync timeout) and dataSync with onTimeout for downloads; Roborazzi screenshots on the JVM.
6. Engine update: the original KZM.FX notebook carries a no-copying notice and its licence is unclear. Techniques were re-implemented in our own code after reading the backup; no blocks were pasted. The `.trt` files are used as the developer's model files and KZM.FX is credited in the app, notebook, README, release notes and log. `backups/` is untouched.
7. Engine work happened on branch `engine-update` and reaches `main` only when CI is green, because the notebook serves users from `main`.
8. torch owns the CUDA context; pycuda was removed from setup (compiled from source, now unused). TensorRT is pinned to 10.16.1.11, the version the reference notebook uses.
9. The notebook's new defaults (colour tags 1/1/1, quality 18) were not adopted: our tags 1/5/6 match the matrix ffmpeg actually applies, and changing quality would change users' output.
10. The old engine writes a 1 px black frame border (feather weight is 0 at frame edges). Kept, because the brief requires numerically equivalent output.
11. `msu/priority.py` (nice, thread caps) and keep-alive are unchanged: no measurement yet shows they slow a GPU job.
12. Engine load order: current TensorRT build, then the previous build, then ONNX with a WARNING.
