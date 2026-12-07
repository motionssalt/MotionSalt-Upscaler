"""Colab session lifetime: local server, automatic startup tunnel chain and the status cards.

`run()` never raises into the notebook. Every failure becomes a card with plain-language reasons,
numbered steps and a redacted "Copy diagnostics" text. There is no provider choice: the chain
(cloudflared http2, cloudflared quic, pinggy, localhost.run) runs by itself, in order.
"""
import os
import tempfile
import threading
import time
import urllib.request
from contextlib import ExitStack

from . import failure
from . import pairing_card as cards
from .connection import encode_code
from .context import Context
from .launcher import start_server
from .tunnel import Registry, Timeouts, open_tunnel
from .tunnel_bin import ensure_cloudflared, verify_binary
from .tunnel_diag import UNKNOWN, Redactor, TunnelFailure, format_probe, probe_network


def _default_display():
    try:
        from IPython.display import HTML, display
        handle = display(HTML(""), display_id=True)
        return lambda card: handle.update(HTML(card))
    except Exception:  # noqa: BLE001 - no notebook: cards simply go nowhere
        return lambda card: None


def usable_dir(preferred, fallback_prefix="msu-content-"):
    """`preferred` if it can be created and written, else a private temp dir (so a missing or read-only
    /content, e.g. outside Colab, never stops the session)."""
    try:
        os.makedirs(preferred, exist_ok=True)
        probe = os.path.join(preferred, f".msu-write-test-{os.getpid()}")
        with open(probe, "w") as handle:
            handle.write("ok")
        os.remove(probe)
        return str(preferred)
    except OSError:
        return tempfile.mkdtemp(prefix=fallback_prefix)


def run(binary=None, *, content_dir="/content", log_dir="/content/logs", display_card=None, wait=True,
        boot=None, started=None, timeouts=None, opener=None, ensure_binary=None, probe=None,
        poll_every=1.0):
    """Start the API, open a public tunnel, show the connection card and keep it alive.

    binary: path of a cloudflared program the notebook already fetched (verified again before use).
    boot: facts from the notebook for diagnostics and cards (ref, ref_note, stages, gpu, note).
    opener/ensure_binary/probe: injection points for tests; production uses the real ones.
    """
    original_content = str(content_dir)
    content_dir = usable_dir(original_content)
    if content_dir != original_content and str(log_dir).startswith(original_content):
        log_dir = content_dir + str(log_dir)[len(original_content):]
    log_dir = usable_dir(log_dir, "msu-logs-") if not os.path.isdir(log_dir) else log_dir
    boot = dict(boot or {})
    started = time.monotonic() if started is None else started
    display_card = display_card or _default_display()
    timeouts = timeouts or Timeouts()
    opener = opener or open_tunnel
    ensure_binary = ensure_binary or ensure_cloudflared
    probe = probe or probe_network
    redact = Redactor()
    state = {"ctx": None}

    def show(card):
        try:
            display_card(card)
        except Exception:  # noqa: BLE001 - a display problem must never stop the session
            pass

    def elapsed():
        return time.monotonic() - started

    def log(message):
        ctx = state["ctx"]
        if ctx is not None:
            ctx.bus.info("system", "connection", redact(message))

    def fail(kind, headline=None, likely=None, steps=None, attempts=(), probe_lines=(), tail=(), extra=()):
        what, why, todo = failure.explain(kind)
        text = failure.build_diagnostics(redact, headline=headline or what, kind=kind, attempts=attempts,
                                         probe_lines=probe_lines, tail=tail, boot=boot, extra=extra)
        show(cards.failure_card(redact(headline or what), likely or why, steps or todo, text, attempts, probe_lines))

    def tunnel_failed(exc, headline=None, steps=None, likely=None):
        try:
            lines = format_probe(probe())
        except Exception:  # noqa: BLE001
            lines = ["The network check could not run."]
        last = exc.attempts[-1].detail.splitlines() if exc.attempts else []
        fail(exc.kind, headline=headline, likely=likely, steps=steps, attempts=exc.attempts,
             probe_lines=lines, tail=last)

    with ExitStack() as stack:
        try:
            registry = Registry(content_dir)
            registry.kill_stale(log=lambda m: None)  # processes of an earlier run of this cell
            ctx = Context(content_dir=content_dir, log_dir=log_dir)
            state["ctx"] = ctx
            redact.add(ctx.token)
            stack.callback(ctx.close)
            stop = threading.Event()
            ctx.shutdown_cb = stop.set
            note = boot.get("note")
            show(cards.progress_card(2, elapsed(), note=note))
            try:
                server = start_server(ctx)
            except Exception as exc:  # noqa: BLE001
                fail(UNKNOWN, headline="The local MotionSalt API did not start.",
                     likely="The server inside this Colab runtime could not start.",
                     extra=[f"server error: {type(exc).__name__}: {str(exc)[:200]}"])
                return
            stack.callback(server.stop)
            log(f"Local server ready in {elapsed():.2f}s")
            show(cards.progress_card(3, elapsed(), note=note))

            # Resolve cloudflared; a missing binary only disables the cloudflared strategies.
            cf_path, cf_error = None, None
            try:
                good, version = (verify_binary(binary) if binary else (False, ""))
                cf_path, version = (binary, version) if good else ensure_binary(content_dir, log=log)
                boot["cloudflared"] = str(version)[:120]
            except TunnelFailure as exc:
                cf_error = str(exc)
                log("cloudflared is not usable: " + cf_error[:160])
            except Exception as exc:  # noqa: BLE001
                cf_error = f"{type(exc).__name__}: {str(exc)[:160]}"

            def status(progress):
                if progress.get("phase") == "opening":
                    show(cards.progress_card(3, elapsed(), attempt=progress, note=note))

            def open_one(on_status):
                return opener(server.port, binary=cf_path, binary_error=cf_error, timeouts=timeouts,
                              redact=redact, registry=registry, on_status=on_status, log=log)

            try:
                tunnel = open_one(status)
            except TunnelFailure as exc:
                tunnel_failed(exc)
                return
            stack.callback(tunnel.close)
            log(f"Tunnel ready via {tunnel.label} in {elapsed():.2f}s")
            code = encode_code(tunnel.url, ctx.token, ctx.session_id)
            show(cards.pairing_card(code, tunnel.label, notice=note))
            if not wait:
                return

            def keep_alive():
                while not stop.wait(30):
                    req = urllib.request.Request(f"http://127.0.0.1:{server.port}/api/v1/health",
                                                 headers={"Authorization": "Bearer " + ctx.token})
                    try:
                        with urllib.request.urlopen(req, timeout=3):
                            pass
                    except OSError:
                        ctx.bus.warn("system", "connection", "Local API health check failed")

            thread = threading.Thread(target=keep_alive, daemon=True, name="msu-keepalive")
            thread.start()

            def finish():
                stop.set()
                thread.join(4)

            stack.callback(finish)
            def tunnel_stopped():
                """Passive: only reads facts about the dead process and updates the card text."""
                try:
                    extra = [f"tunnel provider: {tunnel.label}", f"tunnel process exit code: {tunnel.exit_code()}",
                             f"session ran for: {elapsed():.0f} s", *failure.machine_facts()]
                    what, why, todo = failure.explain(failure.TUNNEL_STOPPED)
                    text = failure.build_diagnostics(redact, headline=what, kind=failure.TUNNEL_STOPPED,
                                                     tail=tunnel.tail(), boot=boot, extra=extra)
                    show(cards.failure_card(what, why, todo, text, title="Tunnel stopped"))
                except Exception:  # noqa: BLE001 - a card problem must never matter to the session
                    pass

            reported_exit = False
            while not stop.wait(poll_every):
                if not reported_exit and not tunnel.alive():
                    reported_exit = True
                    ctx.bus.warn("system", "connection", "The tunnel process stopped; re-run the cell")
                    tunnel_stopped()
        except KeyboardInterrupt:
            show(cards.stopped_card())
        except TunnelFailure as exc:
            tunnel_failed(exc)
        except Exception as exc:  # noqa: BLE001 - the notebook must never show a traceback
            fail(UNKNOWN, headline="MotionSalt hit an unexpected problem while starting.",
                 likely="An internal step failed. This is usually temporary.",
                 extra=[f"error: {type(exc).__name__}: {str(exc)[:240]}"])
