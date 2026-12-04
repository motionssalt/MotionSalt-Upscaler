"""Colab session lifetime and safe, self-contained pairing card."""
import threading
import time
import urllib.request
from contextlib import ExitStack

from .connection import encode_code
from .pairing_card import error_card, pairing_card, progress_card
from .context import Context
from .launcher import start_server
from .tunnel import open_ngrok, open_quick


def run(binary, *, ngrok_token=None, content_dir="/content", log_dir="/content/logs",
        display_card=None, wait=True, tunnel_factory=None):
    started = time.monotonic()
    if display_card is None:
        from IPython.display import HTML, display
        handle = display(HTML(""), display_id=True)
        display_card = lambda card: handle.update(HTML(card))
    stop = threading.Event()
    with ExitStack() as stack:
        ctx = Context(content_dir=content_dir, log_dir=log_dir)
        stack.callback(ctx.close)
        ctx.shutdown_cb = stop.set
        display_card(progress_card(2, time.monotonic() - started))
        try:
            server = start_server(ctx)
        except Exception as exc:
            display_card(error_card('The local API did not start.', type(exc).__name__))
            return
        stack.callback(server.stop)
        ctx.bus.info("system", "connection", f"Local server ready in {time.monotonic()-started:.2f}s")
        display_card(progress_card(3, time.monotonic() - started))
        try:
            if tunnel_factory:
                tunnel = tunnel_factory(server.port)
            elif ngrok_token:
                tunnel = open_ngrok(ngrok_token, server.port)
            else:
                tunnel = open_quick(binary, server.port)
        except Exception as exc:
            display_card(error_card('The secure tunnel did not open.', type(exc).__name__))
            return
        stack.callback(tunnel.close)
        ctx.bus.info("system", "connection", f"Tunnel ready in {time.monotonic()-started:.2f}s")
        display_card(pairing_card(encode_code(tunnel.url, ctx.token, ctx.session_id)))

        def keep_alive():
            while not stop.wait(30):
                req = urllib.request.Request(f"http://127.0.0.1:{server.port}/api/v1/health",
                                             headers={"Authorization": "Bearer " + ctx.token})
                try:
                    with urllib.request.urlopen(req, timeout=3):
                        pass
                except OSError:
                    ctx.bus.warn("system", "connection", "Local API health check failed")

        if wait:
            thread = threading.Thread(target=keep_alive, daemon=True)
            thread.start()
            def finish():
                stop.set()
                thread.join(4)
            stack.callback(finish)
            try:
                while not stop.wait(1):
                    if not tunnel.alive():
                        display_card(error_card("The tunnel closed. Start a new session and reconnect.", "Tunnel process exited."))
                        break
            except KeyboardInterrupt:
                display_card(error_card("Session stopped.", "The Colab cell was stopped."))
