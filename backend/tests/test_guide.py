"""The Colab notebook and connected card must teach how to add a video (small upload vs input folder)."""
import json
import pathlib
import sys

ROOT = pathlib.Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / 'backend'))

from msu.inputs import INPUT_FOLDER_NAME, UPLOAD_MAX_BYTES  # noqa: E402

NEEDLES = ('Upload from phone', INPUT_FOLDER_NAME, 'Pick from Colab files', 'Stop')


def test_connected_card_has_guide():
    from msu import pairing_card as pc
    assert UPLOAD_MAX_BYTES == 200 * 1024 ** 2, 'guide text says 200 MB; update it with the limit'
    for needle in NEEDLES:
        assert needle in pc._GUIDE, needle
    assert '200 MB' in pc._GUIDE and 'open>' in pc._GUIDE


def test_notebook_form_header_has_guide():
    nb = json.loads((ROOT / 'notebooks/MotionSalt_Upscaler_App.ipynb').read_text())
    src = ''.join(nb['cells'][0]['source'])
    head = src.split('REF = ')[0]
    assert '**How to add your video**' in head
    for needle in NEEDLES:
        assert needle in head, needle
