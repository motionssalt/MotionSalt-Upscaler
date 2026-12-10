"""Direct video input (Fix Round 5, F4).

Two ways to get a video into a session besides public links:
  1. Upload through the tunnel: the phone streams the file as one raw request body (size-capped).
  2. Pick from the input folder on the Colab machine: files the user put there with Colab's own file panel
     (any size, no tunnel involved). The listing is limited to that single folder.

Everything here is path-safe: names are plain file names, never paths; symlinks are never followed.
"""
import os
from pathlib import Path
import re

from .errors import ApiError
from .media import IMAGES, VIDEOS

# Folder (inside the Colab content dir) the user uploads big files into with Colab's file panel.
INPUT_FOLDER_NAME = 'MotionSalt_Input'
# Largest body the app may send through the tunnel. See docs/FINDINGS.md (measured on a real quick tunnel).
UPLOAD_MAX_BYTES = 200 * 1024 ** 2
# Never fill the Colab disk: an upload or pick needs this much free space beyond the file itself.
DISK_RESERVE_BYTES = 512 * 1024 ** 2
# A file modified this recently may still be arriving through Colab's file panel.
SETTLE_SECONDS = 3.0
MAX_LISTED = 200
ALLOWED = VIDEOS | IMAGES
_BAD_NAME = re.compile(r'[\x00-\x1f\x7f/\\]')


def clean_name(name):
    """Validate a client-supplied file name. Raises ApiError(422); never returns anything path-like."""
    if not isinstance(name, str) or not name.strip():
        raise ApiError(422, 'invalid_name', 'Choose a file name.')
    if len(name) > 255 or _BAD_NAME.search(name) or name in ('.', '..') or name.startswith('.') or Path(name).name != name:
        raise ApiError(422, 'invalid_name', 'That file name is not allowed.')
    if Path(name.lower()).suffix not in ALLOWED:
        raise ApiError(422, 'unsupported_type', 'Use a video file (mp4, mov, mkv, webm, avi, m4v, ts and similar).')
    return name


def display_name(name):
    """Safe label for an uploaded file: the base name only, control characters removed, length capped."""
    base = re.sub(_BAD_NAME, '_', str(name or '').replace('\\', '/').rsplit('/', 1)[-1]).strip().lstrip('.')
    return base[:120] or 'video'


def input_dir(content_dir):
    return Path(content_dir) / INPUT_FOLDER_NAME


def ensure_input_dir(content_dir):
    d = input_dir(content_dir)
    try:
        d.mkdir(parents=True, exist_ok=True)
    except OSError:
        pass
    return d


def resolve_input_file(content_dir, name):
    """The real path of `name` inside the input folder, or ApiError. Rejects traversal, symlinks, non-files."""
    clean_name(name)
    folder = ensure_input_dir(content_dir)
    candidate = folder / name
    try:
        if candidate.is_symlink():
            raise ApiError(422, 'invalid_name', 'That file name is not allowed.')
        real = candidate.resolve(strict=True)
        if real.parent != folder.resolve() or not real.is_file():
            raise ApiError(404, 'not_found', 'That file is not in the MotionSalt input folder.')
    except (FileNotFoundError, NotADirectoryError):
        raise ApiError(404, 'not_found', 'That file is not in the MotionSalt input folder.') from None
    except OSError:
        raise ApiError(404, 'not_found', 'That file is not in the MotionSalt input folder.') from None
    return real


def list_input_files(content_dir, now):
    """Videos (and images) directly inside the input folder, newest first. Skips dotfiles, symlinks, sub-folders."""
    folder = ensure_input_dir(content_dir)
    rows = []
    try:
        with os.scandir(folder) as it:
            for e in it:
                try:
                    if e.name.startswith('.') or e.is_symlink() or not e.is_file(follow_symlinks=False):
                        continue
                    if Path(e.name.lower()).suffix not in ALLOWED or _BAD_NAME.search(e.name):
                        continue
                    st = e.stat(follow_symlinks=False)
                except OSError:
                    continue
                rows.append(dict(name=e.name, size_bytes=st.st_size, modified_at=st.st_mtime,
                                 age_s=max(0.0, now - st.st_mtime), settled=(now - st.st_mtime) >= SETTLE_SECONDS))
    except OSError:
        return []
    rows.sort(key=lambda r: r['modified_at'], reverse=True)
    return rows[:MAX_LISTED]
