# DECISIONS
Mirror of the `decisions` list in BUILD_STATE.json with fuller reasoning. Newest last.

1. Legacy state file archived (git mv) to docs/legacy/BUILD_STATE.legacy.json - the prompt requires a new root BUILD_STATE.json.
2. PAT redacted in docs/BUILD_PROMPT.md - public repo.
3. Backend package name `msu`; engine in `backend/engine`; server never imports numpy/cv2/torch/tensorrt (probes run in subprocesses).
4. Gradle wrapper not committed (cannot download the wrapper jar from the builder sandbox); CI uses gradle/actions/setup-gradle with a pinned Gradle version.
5. UI round 1 (design docs UI_RESEARCH.md, UI_DESIGN.md): material3 1.5.0 stable + BOM 2026.11.01 on compileSdk 37.1; seed #1FA39A, default dark; five-destination shell (bar/rail), no Navigation library; session foreground service of type specialUse (no Android 15 6h dataSync timeout) and dataSync with onTimeout for downloads; Roborazzi screenshots on the JVM.
