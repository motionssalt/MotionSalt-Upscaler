"""Exercise the real panel in a phone-width sandboxed Chromium iframe."""
from pathlib import Path
import re
import sys

from playwright.sync_api import expect, sync_playwright

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / 'backend'))
from msu.connection import encode_code
from msu.pairing_card import error_card, pairing_card, progress_card


def contrast(a, b):
    def luminance(rgb):
        vals = [int(i) / 255 for i in re.findall(r'\d+', rgb)[:3]]
        return sum(w * (v / 12.92 if v <= .04045 else ((v + .055) / 1.055)**2.4)
                   for w, v in zip((.2126, .7152, .0722), vals, strict=True))
    x, y = sorted((luminance(a), luminance(b)))
    return (y + .05) / (x + .05)


def main():
    out = Path(sys.argv[1]) if len(sys.argv) > 1 else ROOT / 'docs/ui/colab'
    out.mkdir(parents=True, exist_ok=True)
    code = encode_code('https://demo.example', 'fixture-not-a-secret', 'fixture')
    cards = {'starting': progress_card(0, 1.1), 'connecting': progress_card(3, 8.2, (1.1, 2.2, .3)),
             'connected': pairing_card(code), 'error': error_card('The secure tunnel did not open.', 'TimeoutError')}
    with sync_playwright() as playwright:
        browser = playwright.chromium.launch()
        for theme in ('light', 'dark'):
            page = browser.new_page(viewport={'width': 390, 'height': 760}, color_scheme=theme, reduced_motion='reduce')
            for state, markup in cards.items():
                page.set_content('<body style="margin:0;padding:0"><iframe title="Colab output" sandbox="allow-scripts allow-popups" style="width:100%;height:750px;border:0"></iframe>')
                page.locator('iframe').evaluate('(frame, markup) => frame.srcdoc = markup', '<meta name="viewport" content="width=device-width">' + markup)
                frame = page.frame_locator('iframe')
                section = frame.locator(f'[data-state="{state}"]')
                expect(section).to_be_visible()
                assert section.evaluate('el => el.scrollWidth <= el.clientWidth && el.getBoundingClientRect().right <= document.documentElement.clientWidth')
                for selector in ['h2', 'p', '.msu-primary', 'summary']:
                    for item in section.locator(selector).all():
                        colors = item.evaluate('el => {const s=getComputedStyle(el);return [s.color,s.backgroundColor==="rgba(0, 0, 0, 0)"?getComputedStyle(el.closest("section")).backgroundColor:s.backgroundColor]}')
                        assert contrast(*colors) >= 4.5, (theme, state, selector, colors)
                section.screenshot(path=out / f'{state}-{theme}.png')
                if state == 'connected':
                    primary = section.get_by_role('link', name='Continue to App')
                    assert primary.bounding_box()['height'] >= 56
                    assert primary.get_attribute('href').startswith('intent://connect?code=MSU1.')
                    assert section.get_by_role('link', name='Open directly').get_attribute('href').startswith('motionsalt-upscaler://')
                    qr = section.get_by_role('img', name='Pairing QR code')
                    expect(qr).to_be_hidden()
                    section.get_by_text('Pair another device').click()
                    expect(qr).to_be_visible()
                    assert qr.bounding_box()['width'] <= 168
                    section.screenshot(path=out / f'pair-another-device-{theme}.png')
                    # Exercise explicit clipboard success and failure, including manual selection,
                    # independent of clipboard permissions on the CI runner.
                    section.evaluate('el => { const w=el.ownerDocument.defaultView; Object.defineProperty(w.navigator,"clipboard",{configurable:true,value:{writeText(value){w.copied=value;return Promise.resolve()}}}) }')
                    section.get_by_role('button', name='Copy code').click()
                    expect(section.get_by_role('status')).to_have_text('Connection code copied.')
                    assert section.evaluate('el => el.ownerDocument.defaultView.copied') == code
                    section.evaluate('el => {const w=el.ownerDocument.defaultView; Object.defineProperty(w.navigator,"clipboard",{value:undefined});el.ownerDocument.execCommand=()=>false}')
                    expect(section.get_by_role('button', name='Copy code')).to_be_visible(timeout=3000)
                    section.get_by_role('button', name='Copy code').click()
                    expect(section.get_by_role('status')).to_have_text('Code selected. Use Copy in your browser.')
                    assert section.locator('input').evaluate('i => i.selectionStart===0&&i.selectionEnd===i.value.length')
            page.close()
        browser.close()


if __name__ == '__main__':
    main()
