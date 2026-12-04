# UI rebuild verification — `wip/ui`

This is an evidence log, not a release sign-off. A mocked backend is not a live Colab session, and JVM screenshots are not physical Android acceptance tests.

| Area | Evidence checked | Still open |
| --- | --- | --- |
| Foundation | U3 light, dark and 200% gallery; clean MainActivity launch test passed in run [47234670278](https://github.com/motionssalt/MotionSalt-Upscaler/actions/runs/47234670278) even though the full run failed | Every component/variant, all-screen 200% layout, TalkBack and tablet/landscape |
| Pairing, setup, disconnect | New loopback integration harness tests code and incoming intent, setup failure/retry, disconnect, and recovery | Final CI verdict; QR hardware path, actual Android browser intent dispatch and full screenshot matrix |
| Source and preview | Backend regression for backward-compatible bounded 8-bit images; JVM preview regression and synthetic Before/After screenshot on an earlier revision; decode-loading and scrubber follow-up in [47237094223](https://github.com/motionssalt/MotionSalt-Upscaler/actions/runs/47237094223) | Confirm original failure and fix on physical Android with a real Colab preview; final scrubber capture |
| Jobs and notification | JVM state mapper and progress/controls tests; backend capability hides unsupported pause; swipe-repost regression dispatched in [47238310739](https://github.com/motionssalt/MotionSalt-Upscaler/actions/runs/47238310739) | Verify an actual SystemUI swipe on Android 14+/HiOS, notification permission/channel settings, delayed swipe after disconnect, and process-death recovery |
| Logs | 50,000-line SQLite fixture, paging/search/heartbeat tests; lazy list capture | Physical-device performance and full state/theme coverage |
| Result/settings | Temp-link state tests and download state mapping | Real player/storage provider, resume transfers and full settings/About captures |
| Notebook card | [Backend/Chromium CI passed](https://github.com/motionssalt/MotionSalt-Upscaler/actions/runs/47235141176), ten [fixture screenshots](ui/colab), 390px sandboxed iframe checks repeated locally with all 63 backend tests passing | Live Colab startup time and Brave/Android deep-link behavior |
| Release | Legacy notebook, engine and host frontend unchanged; changes on `wip/ui` only | Green Android checks on release revision, full acceptance review, signed universal + per-ABI APKs |

See [design quality bar](UI_DESIGN.md#10-accessibility-and-quality-bar-checklist-per-screen-ticked-in-docsuiverificationmd) and [findings](FINDINGS.md) for exact test results and platform constraints.
