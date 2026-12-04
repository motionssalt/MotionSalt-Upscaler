"""Render the notebook pairing panel without loading network assets."""
import base64
import html
import io

import qrcode

from .connection import decode_code, deep_link, intent_link

STEPS = ('Install API dependencies', 'Fetch backend', 'Start server', 'Open secure tunnel')
_STYLE = '''<style>
.msu-card{color-scheme:light dark;--surface:#f4fbf9;--raised:#e3f2ee;--edge:#65837e;--ink:#14221f;--muted:#374e49;--accent:#005048;--button:#006b62;--on-button:#fff;--error:#ffdad6;--on-error:#410002;color:var(--ink);background:var(--surface);border:1px solid var(--edge);border-radius:24px;font:16px/1.5 system-ui,sans-serif;box-sizing:border-box;width:100%;max-width:480px;margin:8px auto;padding:clamp(16px,5vw,24px);overflow-wrap:anywhere;text-align:left}
@media(prefers-color-scheme:dark){.msu-card{--surface:#131f1d;--raised:#253531;--edge:#7a9a93;--ink:#e0efeb;--muted:#b6cbc6;--accent:#80d9c7;--button:#80d9c7;--on-button:#00201b;--error:#642320;--on-error:#ffdad6}}
.msu-card *{box-sizing:border-box}.msu-card h2{font-size:1.625rem;line-height:1.2;margin:8px 0}.msu-card p{color:var(--muted);margin:8px 0 16px}.msu-card .msu-brand{letter-spacing:.1em;font-size:.75rem;font-weight:750;color:var(--accent);text-transform:uppercase;display:flex;gap:8px;align-items:center}
.msu-card .msu-btn,.msu-card summary{font:inherit;font-weight:650;min-height:48px;display:flex;align-items:center;justify-content:center;text-align:center;padding:8px 14px;border-radius:24px;cursor:pointer;color:var(--accent);background:var(--raised);text-decoration:none;border:0}.msu-card .msu-primary{min-height:56px;background:var(--button);color:var(--on-button);font-size:1.0625rem}.msu-card a:focus-visible,.msu-card summary:focus-visible,.msu-card input:focus-visible,.msu-card button:focus-visible{outline:3px solid var(--accent);outline-offset:3px}
.msu-card .msu-secondary{background:transparent;text-decoration:underline}.msu-card details{margin-top:12px}.msu-card summary{justify-content:flex-start}.msu-card summary::before{content:'+';margin-right:8px}.msu-card details[open] summary::before{content:'−'}.msu-card figure{margin:12px 0 0;text-align:center}.msu-card img{display:block;width:min(168px,100%);height:auto;border-radius:8px;margin:0 auto 8px;image-rendering:pixelated}.msu-card figcaption{font-size:.875rem;color:var(--muted)}
.msu-card .msu-code{display:grid;grid-template-columns:minmax(0,1fr) auto;gap:8px;align-items:center;margin:12px 0 4px}.msu-card .msu-codefield{display:block;min-width:0;position:relative}.msu-card .msu-short{position:absolute;pointer-events:none;inset:0;display:flex;align-items:center;padding:0 10px;color:var(--ink);font:14px/1 monospace;overflow:hidden;white-space:nowrap}.msu-card input:not(:focus){color:transparent}.msu-card .msu-codefield:focus-within .msu-short{display:none}.msu-card input{min-width:0;width:100%;height:48px;border:1px solid var(--edge);border-radius:12px;padding:0 10px;color:var(--ink);background:var(--raised);font:14px/1 monospace}.msu-card .msu-feedback{display:block;min-height:1.5em;font-size:.875rem;color:var(--accent)}
.msu-card ol{display:grid;gap:8px;margin:16px 0 0;padding:0;list-style:none}.msu-card li{background:var(--raised);border-radius:12px;padding:9px 12px;display:grid;grid-template-columns:20px minmax(0,1fr) auto;gap:8px;align-items:center}.msu-card small{color:var(--muted)}.msu-card .msu-indicator{color:var(--accent);width:16px;height:16px;display:flex;align-items:center;justify-content:center}.msu-card [data-active] .msu-indicator{border:2px solid var(--edge);border-top-color:var(--accent);border-radius:50%;animation:msu-spin .8s linear infinite}.msu-card .msu-error{background:var(--error);color:var(--on-error);border-radius:14px;padding:12px}.msu-card pre{white-space:pre-wrap;font:14px/1.5 monospace}@keyframes msu-spin{to{transform:rotate(1turn)}}@media(prefers-reduced-motion:reduce){.msu-card [data-active] .msu-indicator{animation:none}}
@media(max-width:300px){.msu-card .msu-code{grid-template-columns:1fr}}
</style>'''
_BRAND = '''<div class="msu-brand"><svg aria-hidden="true" width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M3 18V6l5 6 4-5 4 5 5-6v12"/></svg>MotionSalt Upscaler</div>'''
# Keep both user-gesture links: Android Chromium and iframe policies vary.
_COPY = '''const card=this.closest('.msu-card'),input=card.querySelector('input');const feedback=card.querySelector('output');const button=this;const select=()=>{input.focus();input.select();input.setSelectionRange(0,input.value.length)};const fallback=()=>{select();try{return document.execCommand('copy')}catch(e){return false}};const show=ok=>{clearTimeout(button.msuTimer);button.textContent=ok?'Copied':'Copy code';feedback.textContent=ok?'Connection code copied.':'Code selected. Use Copy in your browser.';if(ok){button.focus();button.msuTimer=setTimeout(()=>{button.textContent='Copy code';feedback.textContent=''},2000)}};if(navigator.clipboard&&navigator.clipboard.writeText){navigator.clipboard.writeText(input.value).then(()=>show(true),()=>show(fallback()))}else{show(fallback())}'''


def _card(state, body):
    return f'{_STYLE}<section class="msu-card" data-state="{state}" aria-label="MotionSalt connection" aria-live="polite">{_BRAND}{body}</section>'


def progress_card(step, elapsed, finished=()):
    rows = []
    for i, name in enumerate(STEPS):
        active = i == step
        done = i < step
        icon = '✓' if done else '○' if not active else ''
        status = 'Done' if done else 'Running' if active else 'Waiting'
        seconds = finished[i] if i < len(finished) else elapsed if done or active else None
        duration = f' · {seconds:.1f}s' if seconds is not None else ''
        attrs = ' data-active aria-current="step"' if active else ''
        rows.append(f'<li{attrs}><span class="msu-indicator" aria-hidden="true">{icon}</span><span>{name}</span><small>{status}{duration}</small></li>')
    title = 'Opening a secure tunnel' if step == 3 else 'Starting MotionSalt'
    text = 'Usually 5 to 15 seconds.' if step == 3 else 'Preparing the connection. Keep this cell running.'
    return _card('connecting' if step == 3 else 'starting', f'<h2>{title}</h2><p>{text}</p><ol>{"".join(rows)}</ol>')


def error_card(message, details):
    return _card('error', '<h2>Could not connect</h2>'
                 f'<p class="msu-error" role="alert">{html.escape(message)}</p>'
                 '<p><strong>Retry:</strong> Re-run this cell.</p>'
                 f'<details><summary>Show details</summary><pre>{html.escape(details)}</pre></details>')


def pairing_card(code):
    decode_code(code)
    img = io.BytesIO()
    qrcode.make(deep_link(code)).save(img, format='PNG')
    qr = base64.b64encode(img.getvalue()).decode('ascii')
    shown = html.escape(code[:14] + '…' + code[-8:], quote=True)
    escaped = html.escape(code, quote=True)
    intent = html.escape(intent_link(code), quote=True)
    direct = html.escape(deep_link(code), quote=True)
    copy = html.escape(_COPY, quote=True)
    return _card('connected', f'''<h2>Connected</h2><p>Keep this cell running. Continue on your Android phone.</p>
<a class="msu-btn msu-primary" href="{intent}" target="_blank" rel="noopener noreferrer">Continue to App</a>
<a class="msu-btn msu-secondary" href="{direct}" target="_blank" rel="noopener noreferrer">Open directly</a>
<div class="msu-code"><span class="msu-codefield"><input type="text" readonly aria-label="Connection code" value="{escaped}" onfocus="this.select()"/><span class="msu-short" aria-hidden="true">{shown}</span></span><button class="msu-btn" type="button" onclick="{copy}">Copy code</button></div>
<output class="msu-feedback" role="status" aria-live="polite"></output>
<p>If the button does nothing, copy the code and paste it in the app. Keep the code private.</p>
<details><summary>Pair another device</summary><figure><img alt="Pairing QR code" src="data:image/png;base64,{qr}" width="168" height="168"/><figcaption>Scan from another phone running the app.</figcaption></figure></details>''')
