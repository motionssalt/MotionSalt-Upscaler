import io
import json
import pathlib
import re
import requests
import sys
import zipfile

from msu import colab
from msu.connection import decode_code
from msu.tunnel import Tunnel, open_quick

ROOT = pathlib.Path(__file__).resolve().parents[2]


def test_notebook_cell_smoke(monkeypatch, tmp_path):
    import shutil
    import subprocess
    import urllib.request
    notebook = json.loads((ROOT / 'notebooks/MotionSalt_Upscaler_App.ipynb').read_text())
    assert notebook['nbformat'] == 4 and len(notebook['cells']) == 1
    cards = []
    stages = []
    zip_bytes = io.BytesIO()
    with zipfile.ZipFile(zip_bytes, 'w') as archive:
        archive.writestr('checkout/backend/requirements.txt', '')
    closed = []
    addr = []

    def local_tunnel(port):
        addr.append(f'http://127.0.0.1:{port}')
        return Tunnel(addr[0], lambda: closed.append(True))

    cached = dict(sys.modules)
    pop = sys.modules.pop
    # Execute the notebook itself in an isolated Python process in production;
    # this test supplies the imports and stubs only external side effects.
    def assert_api(card):
        stages.append(re.search(r'data-state="([^"]+)"', card).group(1))
        if stages[-1] != "connected":
            return
        cards.append(card)
        code = decode_code(re.search(r'value="(MSU1\.[^"]+)"', card).group(1))
        response = requests.get(addr[0] + '/api/v1/health', headers={'Authorization': 'Bearer ' + code['token']}, timeout=5)
        assert response.json()['session_id'] == code['id']

    real_run = colab.run
    monkeypatch.setattr(colab, 'run', lambda binary, **kw: real_run(binary, content_dir=str(tmp_path), log_dir=str(tmp_path), display_card=assert_api, wait=False, tunnel_factory=local_tunnel))
    monkeypatch.setattr(shutil, 'which', lambda x: '/fake/cloudflared' if x == 'cloudflared' else None)
    monkeypatch.setattr(subprocess, 'run', lambda *a, **kw: subprocess.CompletedProcess(a, 0))
    monkeypatch.setattr(urllib.request, 'urlopen', lambda *a, **kw: io.BytesIO(zip_bytes.getvalue()))
    try:
        code = ''.join(notebook['cells'][0]['source']).replace('sys.modules.pop(name)', 'pass')
        exec(compile(code, '<colab-cell>', 'exec'), {})
    finally:
        for name in tuple(sys.modules):
            if name not in cached and (name.startswith('msu.') or name.startswith('engine.')):
                pop(name)
    assert cards and 'data:image/png;base64,' in cards[0] and 'Continue to App' in cards[0]
    assert stages == ["starting", "connecting", "connected"]
    assert closed == [True]


def test_quick_tunnel_owns_child(tmp_path):
    binary = tmp_path / 'fake-cloudflared'
    binary.write_text('#!/bin/sh\necho "https://fake-tunnel.trycloudflare.com" >&2\nexec sleep 10\n')
    binary.chmod(0o700)
    tunnel = open_quick(str(binary), 8765, timeout=2)
    try:
        assert tunnel.url == 'https://fake-tunnel.trycloudflare.com' and tunnel.alive()
    finally:
        tunnel.close()
    assert not tunnel.alive()


def test_quick_tunnel_failure_reports_cloudflared_output(tmp_path):
    binary = tmp_path / 'bad-cloudflared'
    binary.write_text('#!/bin/sh\necho "failed to request quick Tunnel: 429 Too Many Requests"\nexit 1\n')
    binary.chmod(0o700)
    import pytest
    with pytest.raises(RuntimeError) as err:
        open_quick(str(binary), 8765, retries=2, timeout=2, log=lambda *_: None)
    assert '429 Too Many Requests' in str(err.value)


def test_quick_tunnel_retries_then_succeeds(tmp_path):
    marker = tmp_path / 'first'
    binary = tmp_path / 'flaky-cloudflared'
    binary.write_text('#!/bin/sh\nif [ ! -f %s ]; then touch %s; echo boom; exit 1; fi\n'
                      'echo "https://ok-tunnel.trycloudflare.com"\nexec sleep 10\n' % (marker, marker))
    binary.chmod(0o700)
    tunnel = open_quick(str(binary), 8765, retries=3, timeout=2, log=lambda *_: None)
    try:
        assert tunnel.url == 'https://ok-tunnel.trycloudflare.com'
    finally:
        tunnel.close()
