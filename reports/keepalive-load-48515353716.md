# Keep-alive CPU-saturation test (Docker, real ipykernel, real cloudflared)

Kernel in a container limited like free Colab (12 GB; `cpuset` = pinned to 2 cores like a 2-vCPU VM, `quota` = `--cpus=2` CFS quota). Load: setup-like (pip install numpy/scipy/pandas, then 3 busy processes) and job-like (engine worker with ffmpeg x264 4 threads + 3 busy processes + 4K frames) applied through the production `ctx.setup.command` and `ctx.engine.run`, plus two parallel 64 MiB downloads through the real tunnel. Measured from the host on other cores. Not a Colab test: a real Colab VM, its idle policy and the browser are not involved.

| code | cpu model | heartbeat ms p50/p99/max | control ms p50/p95/max | status updates | max loop lag ms | tunnel | container CPU % | downloads |
|---|---|---|---|---|---|---|---|---|
| after | cpuset | 0.4 / 3.3 / 4.8 | 2.7 / 7.8 / 28.9 | 14 (gap 25.0 / 25.0 s) | 1 | 61/62, cards 1, pids same=True | 204 | 1026 ok / 10 fail |
| after | quota | 0.9 / 48.6 / 49.8 | 3.7 / 11.3 / 68.9 | 14 (gap 25.0 / 25.1 s) | 0 | 58/61, cards 1, pids same=True | 201 | 304 ok / 4 fail |
| before | cpuset | 0.5 / 3.6 / 4.8 | 9.0 / 20.7 / 36.2 | 0 (gap None / None s) | None | 63/64, cards 1, pids same=True | 205 | 762 ok / 2 fail |
| before | quota | 0.4 / 55.4 / 56.1 | 4.1 / 11.9 / 71.6 | 0 (gap None / None s) | None | 56/64, cards 1, pids same=True | 202 | 269 ok / 3 fail |

## Verdict
- after / cpuset: PASS
  - before vs after (cpuset): heartbeat p99 3.6 -> 3.3 ms, control p95 20.7 -> 7.8 ms; regression reproduced and reduced
- after / quota: PASS
  - before vs after (quota): heartbeat p99 55.4 -> 48.6 ms, control p95 11.9 -> 11.3 ms; no clear difference in these metrics on this runner
