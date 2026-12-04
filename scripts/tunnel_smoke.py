"""Real end-to-end smoke test of this project's own server + tunnel module (run on GitHub Actions).

For each provider: real backend server (fake engine/no GPU), real tunnel, GET /api/v1/health through the
public URL without token (401) and with token (200), a WebSocket hello + one more message through the
tunnel, clean shutdown. Plus the full automatic chain and a kill-the-tunnel watchdog test.
Never prints the token. Writes a markdown report (path = argv[1]).
Usage: tunnel_smoke.py REPORT.md [--only a,b] [--require a,b]
"""
import json
import os
import signal
import socket
import sys
import tempfile
import time
import traceback
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "backend"))
from msu import tunnel as T  # noqa: E402
from msu import tunnel_bin as B  # noqa: E402
from msu.context import Context  # noqa: E402
from msu.launcher import start_server  # noqa: E402
from msu.tunnel_diag import Redactor, TunnelFailure  # noqa: E402

OKHTTP = {"User-Agent": "okhttp/4.12.0"}
lines = []


def out(text=""):
    print(text, flush=True)
    lines.append(text)


def ws_check(url, token, ip_route):
    from websockets.sync.client import connect
    host = url.split("//", 1)[1].split("/")[0]
    uri = "wss://" + host + "/api/v1/stream?token=" + token
    sock = None
    try:
        sock = socket.create_connection((host, 443), timeout=10)
        how = "system"
    except OSError:
        ips = T._public_dns(host)
        if not ips:
            raise
        sock = socket.create_connection((ips[0], 443), timeout=10)
        how = "public-dns"
    with connect(uri, sock=sock, server_hostname=host, open_timeout=20, additional_headers=OKHTTP) as ws:
        hello = json.loads(ws.recv(timeout=20))
        assert hello.get("kind") == "hello", hello
        second = json.loads(ws.recv(timeout=25))
        return how, second.get("kind", "?")


def full_checks(ctx, tunnel):
    base = tunnel.url
    status, body, route = T._get(base + "/api/v1/health", 15, headers=OKHTTP)
    assert T.is_our_401(status, body), f"no-token answer was {status} {body[:80]!r}"
    status, body, route2 = T._get(base + "/api/v1/health", 15,
                                  headers={**OKHTTP, "Authorization": "Bearer " + ctx.token})
    assert status == 200 and json.loads(body)["session_id"] == ctx.session_id, f"token answer {status} {body[:80]!r}"
    how, kind = ws_check(base, ctx.token, route)
    return f"401 without token (via {route}), 200 with token (via {route2}), websocket hello + '{kind}' ({how})"


def main():
    report = Path(sys.argv[1])
    only = require = None
    if "--only" in sys.argv:
        only = sys.argv[sys.argv.index("--only") + 1].split(",")
    if "--require" in sys.argv:
        require = sys.argv[sys.argv.index("--require") + 1].split(",")
    tmp = tempfile.mkdtemp(prefix="msu-smoke-")
    out(f"# Tunnel smoke test\n\nrunner: {os.uname().sysname} {os.uname().machine}, python {sys.version.split()[0]}\n")
    ctx = Context(content_dir=tmp, log_dir=tmp)
    redact = Redactor([ctx.token])
    ctx.bus.add_secret(ctx.token)
    server = start_server(ctx)
    registry = T.Registry(tmp)
    results = {}
    try:
        t0 = time.monotonic()
        try:
            binary, version = B.ensure_cloudflared(tmp, log=lambda m: out("  bin: " + m))
            out(f"binary: {version} ({time.monotonic() - t0:.1f}s download+verify)")
        except TunnelFailure as exc:
            binary, version = None, None
            out(f"binary: FAILED {exc.kind}: {exc}")
        strategies = {s.key: s for s in T.default_chain(binary) + T.optional_strategies()}
        for key, strat in strategies.items():
            if only and key not in only:
                continue
            t1 = time.monotonic()
            tunnel = None
            try:
                tunnel = T.open_tunnel(server.port, binary=binary, binary_error=None if binary else "no binary",
                                       strategies=[strat], timeouts=T.Timeouts(url=30, reach=90, total=150, rounds=1),
                                       redact=redact, registry=registry, log=lambda m: out("  " + m))
                took = time.monotonic() - t1
                detail = full_checks(ctx, tunnel)
                results[key] = (True, f"PASS in {took:.1f}s: {detail}")
            except Exception as exc:  # noqa: BLE001
                tail = ""
                if isinstance(exc, TunnelFailure) and exc.attempts:
                    tail = " | " + exc.attempts[-1].kind + ": " + exc.attempts[-1].detail.replace("\n", " / ")[-300:]
                results[key] = (False, f"FAIL {type(exc).__name__}: {str(exc)[:200]}{tail}")
                traceback.print_exc()
            finally:
                if tunnel:
                    pid_dead = None
                    tunnel.close()
                    pid_dead = not tunnel.alive()
                    results[key] = (results[key][0], results[key][1] + f"; stopped cleanly={pid_dead}")
            out(f"- {key}: {results[key][1]}")
            time.sleep(3)

        if not only or "chain" in only:
            t1 = time.monotonic()
            try:
                tunnel = T.open_tunnel(server.port, binary=binary, binary_error=None if binary else "no binary",
                                       timeouts=T.Timeouts(), redact=redact, registry=registry,
                                       log=lambda m: out("  " + m))
                detail = full_checks(ctx, tunnel)
                results["chain"] = (True, f"PASS via {tunnel.label} in {time.monotonic() - t1:.1f}s: {detail}")
                # watchdog: kill the tunnel process, expect automatic re-open on a fresh address
                old = tunnel.url
                reopened = []
                keeper = T.TunnelKeeper(
                    tunnel, lambda: T.open_tunnel(server.port, binary=binary, redact=redact, registry=registry,
                                                  timeouts=T.Timeouts(), log=lambda m: out("  " + m)),
                    on_reconnected=reopened.append, probe_every=9999, sleep=time.sleep)
                for pid in [x["pid"] for x in registry._read()]:
                    try:
                        os.killpg(pid, signal.SIGKILL)
                    except OSError:
                        pass
                end = time.monotonic() + 200
                while time.monotonic() < end and not keeper.reconnects:
                    keeper.poll()
                    time.sleep(1)
                assert keeper.reconnects == 1 and keeper.tunnel.url != old, "watchdog did not re-open"
                detail2 = full_checks(ctx, keeper.tunnel)
                results["keeper"] = (True, f"PASS: killed process, re-opened via {keeper.tunnel.label}: {detail2}")
                keeper.tunnel.close()
            except Exception as exc:  # noqa: BLE001
                results.setdefault("chain", (False, f"FAIL {type(exc).__name__}: {str(exc)[:200]}"))
                results.setdefault("keeper", (False, f"FAIL {type(exc).__name__}: {str(exc)[:200]}"))
                traceback.print_exc()
            out(f"- chain: {results['chain'][1]}")
            out(f"- keeper: {results['keeper'][1]}")
    finally:
        server.stop()
        ctx.close()
    leftover = [x for x in registry._read()]
    out(f"\nleftover registered tunnel processes: {len(leftover)}")
    report.write_text("\n".join(lines) + "\n")
    required = require if require is not None else ["cloudflared-http2", "chain", "keeper"]
    failed = [k for k in required if k in results and not results[k][0]]
    out("required failures: " + (", ".join(failed) or "none"))
    report.write_text("\n".join(lines) + "\n")
    return 1 if failed or leftover else 0


if __name__ == "__main__":
    sys.exit(main())
