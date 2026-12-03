"""Colab session lifetime and safe, self-contained pairing card."""
import base64
import html
import io
import threading
import time
import urllib.request
from contextlib import ExitStack

import qrcode

from .connection import deep_link, encode_code, intent_link
from .context import Context
from .launcher import start_server
from .tunnel import open_ngrok, open_quick


def pairing_card(code):
    img = io.BytesIO()
    qrcode.make(deep_link(code)).save(img, format="PNG")
    qr = base64.b64encode(img.getvalue()).decode("ascii")
    code = html.escape(code, quote=True)
    return f'''<section style="font:16px system-ui;padding:16px;border:1px solid #888;border-radius:12px">
<h2>MotionSalt Upscaler — connected</h2><p>Open the Android app or scan this QR code. Keep this cell running.</p>
<p><a href="{intent_link(code)}" target="_blank" rel="noopener" style="padding:8px;border:1px solid;border-radius:8px">Continue to App</a>
 · <a href="{deep_link(code)}" target="_blank" rel="noopener">Open directly</a></p>
<img alt="Pairing QR code" src="data:image/png;base64,{qr}" width="224" height="224"/>
<p><input readonly aria-label="Connection code" size="46" value="{code}" onclick="this.select()"/>
<button type="button" onclick="const i=this.previousElementSibling;i.select();const f=()=>document.execCommand('copy');if(navigator.clipboard){{navigator.clipboard.writeText(i.value).catch(f)}}else{{f()}}">Copy code</button></p>
<p>If opening or copying is blocked, scan the QR or select the code and copy it manually. Do not share it.</p></section>'''


def run(binary, *, ngrok_token=None, content_dir="/content", log_dir="/content/logs",
        display_card=None, wait=True, tunnel_factory=None):
    started = time.monotonic()
    if display_card is None:
        from IPython.display import HTML, display
        display_card = lambda card: display(HTML(card))
    stop = threading.Event()
    with ExitStack() as stack:
        ctx = Context(content_dir=content_dir, log_dir=log_dir)
        stack.callback(ctx.close)
        ctx.shutdown_cb = stop.set
        server = start_server(ctx)
        stack.callback(server.stop)
        ctx.bus.info("system", "connection", f"Local server ready in {time.monotonic()-started:.2f}s")
        if tunnel_factory:
            tunnel = tunnel_factory(server.port)
        elif ngrok_token:
            tunnel = open_ngrok(ngrok_token, server.port)
        else:
            tunnel = open_quick(binary, server.port)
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
                        raise RuntimeError("Tunnel closed. Rerun the Colab cell and reconnect.")
            except KeyboardInterrupt:
                print("MotionSalt session stopped.")
