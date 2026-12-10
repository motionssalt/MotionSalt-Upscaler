"""Merge the four driver results into one markdown report and apply the K1 acceptance thresholds.

Thresholds are applied to the `after` runs (the fix). `before` runs (tag notebook-stable-2026-12-10-4) are
reported next to them to show whether the regression is reproducible; they only have to be sane.
"""
import json
import sys
from pathlib import Path

T = dict(hb_p99_ms=1000, hb_max_ms=3000, ctl_p95_ms=500, ctl_max_ms=3000, gap_max_s=35, gap_med=(22, 28), cpu_min=150)


def load(folder):
    rows = {}
    for f in sorted(Path(folder).rglob("*.json")):
        d = json.loads(f.read_text())
        rows[(d["mode"], d["cpu"])] = d
    return rows


def check_after(d):
    bad = []
    if d["problems"]:
        return ["driver problem: " + "; ".join(d["problems"])]
    h, c, s, t = d["hb_ms"], d["control_ms"], d["status"], d["tunnel"]
    if h["timeouts"] or h["p99"] > T["hb_p99_ms"] or h["max"] > T["hb_max_ms"]:
        bad.append(f"heartbeat p99 {h['p99']} ms / max {h['max']} ms / timeouts {h['timeouts']}")
    if c["timeouts"] or c["p95"] > T["ctl_p95_ms"] or c["max"] > T["ctl_max_ms"]:
        bad.append(f"control p95 {c['p95']} ms / max {c['max']} ms / timeouts {c['timeouts']}")
    need = int(d["seconds"] / 30) - 1
    if s["updates"] < need or (s["gap_max"] or 999) > T["gap_max_s"] or not s["gap_median"] or not (T["gap_med"][0] <= s["gap_median"] <= T["gap_med"][1]):
        bad.append(f"status updates {s['updates']} (need >= {need}), gap median {s['gap_median']} s, max {s['gap_max']} s")
    if t["cards_changed"] != 0 or not t["cloudflared_pids_start"] or t["cloudflared_pids_start"] != t["cloudflared_pids_end"]:
        bad.append(f"tunnel changed: cards {t['cards_changed']}, pids {t['cloudflared_pids_start']} -> {t['cloudflared_pids_end']}")
    if t["health_total"] and t["health_ok"] / t["health_total"] < 0.9:
        bad.append(f"health through the tunnel {t['health_ok']}/{t['health_total']}")
    cpu = d["container_cpu_pct"]
    if not cpu or sum(cpu) / len(cpu) < T["cpu_min"]:
        bad.append(f"container was not saturated (mean cpu {sum(cpu)/len(cpu) if cpu else 'n/a'} %)")
    if d["downloads"]["ok"] < 1:
        bad.append("no download completed through the tunnel")
    if not d.get("cell_ended"):
        bad.append("cell did not end after shutdown")
    return bad


def row(d):
    if d["problems"]:
        return "| " + " | ".join([d["mode"], d["cpu"]] + ["driver problem"] + [""] * 7) + " |"
    h, c, s, t = d["hb_ms"], d["control_ms"], d["status"], d["tunnel"]
    cpu = d["container_cpu_pct"]
    return (f"| {d['mode']} | {d['cpu']} | {h['p50']} / {h['p99']} / {h['max']} | {c['p50']} / {c['p95']} / {c['max']} | "
            f"{s['updates']} (gap {s['gap_median']} / {s['gap_max']} s) | {s['loop_lag_ms_max']} | "
            f"{t['health_ok']}/{t['health_total']}, cards {t['connected_cards']}, pids same={t['cloudflared_pids_start'] == t['cloudflared_pids_end'] and bool(t['cloudflared_pids_start'])} | "
            f"{round(sum(cpu)/len(cpu)) if cpu else 'n/a'} | {d['downloads']['ok']} ok / {d['downloads']['fail']} fail |")


def main(folder, out):
    rows = load(folder)
    lines = ["# Keep-alive CPU-saturation test (Docker, real ipykernel, real cloudflared)", "",
             "Kernel in a container limited like free Colab (12 GB; `cpuset` = pinned to 2 cores like a 2-vCPU VM, `quota` = `--cpus=2` CFS quota). "
             "Load: setup-like (pip install numpy/scipy/pandas, then 3 busy processes) and job-like (engine worker with ffmpeg x264 4 threads + 3 busy processes + 4K frames) "
             "applied through the production `ctx.setup.command` and `ctx.engine.run`, plus two parallel 64 MiB downloads through the real tunnel. "
             "Measured from the host on other cores. Not a Colab test: a real Colab VM, its idle policy and the browser are not involved.", "",
             "| code | cpu model | heartbeat ms p50/p99/max | control ms p50/p95/max | status updates | max loop lag ms | tunnel | container CPU % | downloads |",
             "|---|---|---|---|---|---|---|---|---|"]
    for key in sorted(rows):
        lines.append(row(rows[key]))
    failed = []
    lines += ["", "## Verdict"]
    for cpu in ("cpuset", "quota"):
        a, b = rows.get(("after", cpu)), rows.get(("before", cpu))
        if a is None:
            failed.append(f"after/{cpu}: missing result")
            continue
        bad = check_after(a)
        lines.append(f"- after / {cpu}: " + ("PASS" if not bad else "FAIL: " + "; ".join(bad)))
        failed += [f"after/{cpu}: {x}" for x in bad]
        if b and not b["problems"] and not a["problems"]:
            bp99, ap99 = b["hb_ms"]["p99"], a["hb_ms"]["p99"]
            bc, ac = b["control_ms"]["p95"], a["control_ms"]["p95"]
            lines.append(f"  - before vs after ({cpu}): heartbeat p99 {bp99} -> {ap99} ms, control p95 {bc} -> {ac} ms; "
                         + ("regression reproduced and reduced" if (bp99 > 1.5 * ap99 or bc > 1.5 * ac) else "no clear difference in these metrics on this runner"))
        elif b is None:
            lines.append(f"  - before/{cpu}: missing result")
    Path(out).write_text("\n".join(lines) + "\n")
    print("\n".join(lines))
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1], sys.argv[2]))
