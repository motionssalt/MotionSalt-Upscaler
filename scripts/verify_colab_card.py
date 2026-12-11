"""Render every Colab card state in a phone-width sandboxed Chromium iframe (light and dark).

States: starting, connecting (shows attempt + provider), connected, connected after a reconnect,
failed (real reason, steps, details open), starting with a backend-fallback note, stopped.
Asserts: no horizontal overflow, readable contrast, a visible primary button where the state has one,
working Copy code / Copy diagnostics (clipboard success and manual-selection fallback).
Usage: verify_colab_card.py [OUTDIR]  (default docs/ui/colab)
"""
from pathlib import Path
import re
import sys

from playwright.sync_api import expect, sync_playwright

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / 'backend'))
from msu import failure  # noqa: E402
from msu.connection import encode_code  # noqa: E402
from msu.pairing_card import (error_card, failure_card, pairing_card, progress_card,  # noqa: E402
                              stopped_card)
from msu.tunnel_diag import Attempt, Redactor  # noqa: E402


def contrast(a, b):
    def luminance(rgb):
        vals = [int(i) / 255 for i in re.findall(r'\d+', rgb)[:3]]
        return sum(w * (v / 12.92 if v <= .04045 else ((v + .055) / 1.055)**2.4)
                   for w, v in zip((.2126, .7152, .0722), vals, strict=True))
    x, y = sorted((luminance(a), luminance(b)))
    return (y + .05) / (x + .05)


def build_cards(code):
    attempts = [Attempt('cloudflared', 'Cloudflare (HTTP/2)', 'rate_limited',
                        'failed to unmarshal quick Tunnel: invalid character e looking for beginning of value\nerror code: 1015', 4.2, False, 1),
                Attempt('cloudflared', 'Cloudflare (QUIC)', 'rate_limited', 'skipped', 0.0),
                Attempt('pinggy', 'Pinggy', 'network_blocked', 'Connection closed by 203.0.113.9 port 443', 3.1, False, 255),
                Attempt('localhost.run', 'localhost.run', 'no_url_timeout', 'INF waiting for the tunnel address ' * 4, 25.0)]
    what, why, todo = failure.explain('rate_limited')
    probe = ['DNS api.trycloudflare.com: OK - 104.16.230.132', 'HTTPS api.trycloudflare.com: FAILED - HTTP 429',
             'DNS github.com: OK - 140.82.112.4', 'HTTPS github.com: OK - HTTP 200', 'UDP egress: OK - answered',
             'IP families: IPv4 yes, IPv6 no']
    diag = failure.build_diagnostics(Redactor(['fixture-not-a-secret']), headline=what, kind='rate_limited',
                                     attempts=attempts, probe_lines=probe, tail=['INF Requesting new quick Tunnel', 'ERR error code: 1015'],
                                     boot={'ref': 'main', 'gpu': 'yes', 'stages': [('install', 11.2), ('backend', 1.4)],
                                           'cloudflared': 'cloudflared version 2026.12.0'})
    assert 'fixture-not-a-secret' not in diag and 'MSU1.' not in diag
    gpu_note = 'No GPU found. Choose Runtime > Change runtime type > T4 GPU > Save, then run this cell again. Continuing on the CPU, which is much slower.'
    return {
        'starting': (progress_card(0, 1.1), 'starting', None),
        'starting-fallback-note': (progress_card(0, 1.1, note='The developer backend setting was not valid, so the latest version (main) is used.'), 'starting', None),
        'starting-no-gpu': (progress_card(0, 1.1, note=gpu_note), 'starting', None),
        'connecting': (progress_card(3, 8.2, (1.1, 2.2, .3), attempt={'provider': 'Cloudflare (QUIC)', 'attempt': 2, 'of': 8}), 'connecting', None),
        'connected': (pairing_card(code, 'Cloudflare (HTTP/2)'), 'connected', 'Continue to App'),
        'failed': (failure_card(what, why, todo, diag, attempts, probe), 'error', 'Copy diagnostics'),
        'failed-generic': (error_card('MotionSalt hit an unexpected problem while starting.', 'error: ValueError: example'), 'error', 'Copy diagnostics'),
        'stopped': (stopped_card(), 'stopped', None),
    }


def main():
    out = Path(sys.argv[1]) if len(sys.argv) > 1 else ROOT / 'docs/ui/colab'
    out.mkdir(parents=True, exist_ok=True)
    code = encode_code('https://demo.example', 'fixture-not-a-secret', 'fixture')
    cards = build_cards(code)
    with sync_playwright() as playwright:
        browser = playwright.chromium.launch()
        for theme in ('light', 'dark'):
            page = browser.new_page(viewport={'width': 390, 'height': 760}, color_scheme=theme, reduced_motion='reduce')
            for name, (markup, state, primary_name) in cards.items():
                page.set_content('<body style="margin:0;padding:0"><iframe title="Colab output" sandbox="allow-scripts allow-popups" style="width:100%;height:750px;border:0"></iframe>')
                page.locator('iframe').evaluate('(frame, markup) => frame.srcdoc = markup', '<meta name="viewport" content="width=device-width">' + markup)
                frame = page.frame_locator('iframe')
                section = frame.locator(f'[data-state="{state}"]')
                expect(section).to_be_visible()
                badge = section.locator(".msu-brand img")
                expect(badge).to_be_visible()
                assert badge.evaluate("img => img.complete && img.naturalWidth > 0 && img.src.startsWith(\"data:image/svg+xml;\")")
                if name == "connecting":
                    completed = section.locator("li:not([data-active]) small")
                    expect(completed).to_have_text(["Done · 1.1s", "Done · 2.2s", "Done · 0.3s"])
                    running = section.locator("[data-running-ms]")
                    initial = running.inner_text()
                    expect(running).not_to_have_text(initial, timeout=2000)
                    expect(completed).to_have_text(["Done · 1.1s", "Done · 2.2s", "Done · 0.3s"])
                if state == 'error':
                    section.locator('summary').click()  # details open: the long text must not overflow either
                assert section.evaluate('el => el.scrollWidth <= el.clientWidth && el.getBoundingClientRect().right <= document.documentElement.clientWidth'), (theme, name, 'horizontal overflow')
                assert section.evaluate('el => Array.from(el.querySelectorAll("*")).every(e => e.getBoundingClientRect().right <= el.getBoundingClientRect().right + 1)'), (theme, name, 'child overflow')
                for selector in ['h2', 'p', '.msu-primary', 'summary', '.msu-note', '.msu-error', 'ol.msu-fix li', '.msu-meta', 'li small']:
                    for item in section.locator(selector).all():
                        colors = item.evaluate('el => {const s=getComputedStyle(el);return [s.color,s.backgroundColor==="rgba(0, 0, 0, 0)"?getComputedStyle(el.closest("section")).backgroundColor:s.backgroundColor]}')
                        assert contrast(*colors) >= 4.5, (theme, name, selector, colors)
                if primary_name:
                    primary = section.get_by_role('link' if state == 'connected' else 'button', name=primary_name)
                    expect(primary).to_be_visible()
                    assert primary.bounding_box()['height'] >= 56, (theme, name)
                section.screenshot(path=out / f'{name}-{theme}.png')
                if name == 'connected':
                    assert section.get_by_role('link', name='Continue to App').get_attribute('href').startswith('intent://connect?code=MSU1.')
                    assert section.get_by_role('link', name='Open directly').get_attribute('href').startswith('motionsalt-upscaler://')
                    expect(section.get_by_text('Connected through Cloudflare (HTTP/2).')).to_be_visible()
                    qr = section.get_by_role('img', name='Pairing QR code')
                    expect(qr).to_be_hidden()
                    section.get_by_text('Pair another device').click()
                    expect(qr).to_be_visible()
                    assert qr.bounding_box()['width'] <= 168
                    section.screenshot(path=out / f'pair-another-device-{theme}.png')
                    section.evaluate('el => { const w=el.ownerDocument.defaultView; Object.defineProperty(w.navigator,"clipboard",{configurable:true,value:{writeText(value){w.copied=value;return Promise.resolve()}}}) }')
                    section.get_by_role('button', name='Copy code').click()
                    expect(section.get_by_role('status')).to_have_text('Connection code copied.')
                    assert section.evaluate('el => el.ownerDocument.defaultView.copied') == code
                    section.evaluate('el => {const w=el.ownerDocument.defaultView; Object.defineProperty(w.navigator,"clipboard",{value:undefined});el.ownerDocument.execCommand=()=>false}')
                    expect(section.get_by_role('button', name='Copy code')).to_be_visible(timeout=3000)
                    section.get_by_role('button', name='Copy code').click()
                    expect(section.get_by_role('status')).to_have_text('Code selected. Use Copy in your browser.')
                    assert section.locator('input[type=text]').evaluate('i => i.selectionStart===0&&i.selectionEnd===i.value.length')
                if name == 'failed':
                    expect(section.locator('.msu-error')).to_contain_text('Cloudflare refused to open a tunnel')
                    expect(section.get_by_text('Likely reason').first).to_be_visible()
                    section.evaluate('el => { const w=el.ownerDocument.defaultView; Object.defineProperty(w.navigator,"clipboard",{configurable:true,value:{writeText(value){w.copied=value;return Promise.resolve()}}}) }')
                    section.get_by_role('button', name='Copy diagnostics').click()
                    expect(section.get_by_role('status')).to_contain_text('Diagnostics copied')
                    text = section.evaluate('el => el.ownerDocument.defaultView.copied')
                    assert 'MotionSalt Upscaler diagnostics' in text and 'rate_limited' in text and 'MSU1.' not in text
                    section.evaluate('el => {const w=el.ownerDocument.defaultView; Object.defineProperty(w.navigator,"clipboard",{value:undefined});el.ownerDocument.execCommand=()=>false}')
                    section.get_by_role('button', name='Copy diagnostics').click()
                    expect(section.get_by_role('status')).to_contain_text('Text selected')
                    assert section.locator('textarea').evaluate('t => t.selectionStart===0&&t.selectionEnd===t.value.length')
            page.close()
        browser.close()
    print('rendered', len(cards), 'states x 2 themes ->', out)


if __name__ == '__main__':
    main()
