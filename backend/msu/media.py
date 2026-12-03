"""Public URL downloads pinned to vetted addresses; FFmpeg reads local files only."""
from contextlib import contextmanager
from fractions import Fraction
import ipaddress
import json
from pathlib import Path
import re
import socket
import subprocess
from urllib.parse import parse_qs, quote, urlencode, urljoin, urlsplit

import urllib3

from .errors import ApiError

IMAGES = {'.png','.jpg','.jpeg','.bmp','.webp','.tif','.tiff','.avif'}
VIDEOS = {'.mkv','.mp4','.mov','.webm','.avi','.m4v','.mpeg','.mpg','.ts','.ogv'}
DEMUXERS = "mov,matroska,webm,avi,mpeg,mpegts,ogg,image2,png_pipe,jpeg_pipe,webp_pipe,bmp_pipe,tiff_pipe,avif"
HOSTED = {'www.youtube.com','youtube.com','m.youtube.com','youtu.be','vimeo.com','www.vimeo.com','player.vimeo.com'}


def validate_url(url):
    try:
        u = urlsplit(url)
        if (u.scheme not in ('http','https') or not u.hostname or u.username is not None or u.password is not None
            or u.port not in (80,443,None) or any(c.isspace() or ord(c) < 32 for c in url) or '\\' in url
            or len(url)>4096):
            raise ValueError
    except ValueError:
        raise ApiError(422, 'invalid_url', 'Use a public HTTP or HTTPS link without a password.') from None
    return u


def drive_link(url):
    u = validate_url(url)
    if u.hostname not in {'drive.google.com','drive.usercontent.google.com'}:
        return url, False
    m = re.search(r'/file/d/([A-Za-z0-9_-]+)', u.path)
    params = parse_qs(u.query)
    ident = m.group(1) if m else params.get('id',[''])[0]
    if not re.fullmatch(r'[A-Za-z0-9_-]{1,200}', ident):
        raise ApiError(422,'invalid_drive_link','Copy a Google Drive file link, not a folder link.')
    q = dict(id=ident, export='download', confirm='t')
    key = params.get('resourcekey', [''])[0]
    if key:
        q['resourcekey'] = key
    return 'https://drive.usercontent.google.com/download?' + urlencode(q), True


def public_addresses(host, port):
    records = socket.getaddrinfo(host, port, type=socket.SOCK_STREAM)
    addresses = list(dict.fromkeys(r[4][0] for r in records))
    for text in addresses:
        addr = ipaddress.ip_address(text)
        if (not addr.is_global or addr.is_multicast or addr.is_reserved or
            getattr(addr, 'ipv4_mapped', None) or '%' in text):
            raise ApiError(422,'not_public','Only public media servers can be accessed.')
    if not addresses:
        raise ApiError(422,'invalid_url','Media server address could not be resolved.')
    return addresses


@contextmanager
def direct_response(url, resolver=public_addresses):
    for _ in range(6):
        u = validate_url(url)
        host = u.hostname.encode('idna').decode('ascii')
        port = u.port or (443 if u.scheme == 'https' else 80)
        addresses = resolver(host, port)
        # Pool connects to a checked IP; HTTPS still verifies the original hostname.
        pool_cls = urllib3.HTTPSConnectionPool if u.scheme == 'https' else urllib3.HTTPConnectionPool
        options = dict(assert_hostname=host, server_hostname=host, cert_reqs='CERT_REQUIRED') if u.scheme == 'https' else {}
        target = quote(u.path or '/', safe='/%:@!$&\'()*+,;=-._~')
        if u.query:
            target += '?' + quote(u.query, safe='/%?:@!$&\'()*+,;=-._~')
        response = None
        for ip in addresses:
            pool = pool_cls(ip, port, timeout=urllib3.Timeout(connect=5,read=25), **options)
            try:
                response = pool.urlopen('GET', target, headers={'Host':u.netloc,'Accept-Encoding':'identity'},
                                        preload_content=False, redirect=False, retries=False)
                break
            except (OSError, urllib3.exceptions.HTTPError):
                pool.close()
        if response is None:
            raise ApiError(422,'download_failed','Could not connect to the public media server.')
        try:
            if response.status in (301,302,303,307,308) and response.headers.get('Location'):
                url = urljoin(url,response.headers['Location'])
                continue
            yield response, url
            return
        finally:
            response.close()
            pool.close()
    raise ApiError(422,'redirect_limit','The media link redirected too many times.')


def inspect_media(path):
    try:
        p = subprocess.run(['ffprobe','-v','error','-protocol_whitelist','file,pipe','-format_whitelist', DEMUXERS,'-show_streams',
                            '-show_format','-of','json',str(path)], capture_output=True, timeout=30, check=True)
        data = json.loads(p.stdout)
        streams = data['streams']
        s = next(x for x in streams if x.get('codec_type') == 'video' and not x.get('disposition',{}).get('attached_pic'))
        fmt = data.get('format',{})
        formats = fmt.get('format_name','').split(',')
        is_image = Path(path).suffix in IMAGES or any(x.endswith('_pipe') or x == 'image2' for x in formats)
        w,h = s['width'],s['height']
        if w<1 or h<1 or w*h > 70_000_000:
            raise ValueError
        rotation = next((d.get('rotation',0) for d in s.get('side_data_list',[]) if 'rotation' in d),0)
        if int(rotation)%180:
            w,h = h,w
        def num(value, cast):
            try:
                return cast(value)
            except (ValueError, TypeError, ZeroDivisionError):
                return None
        fps = num(s.get('avg_frame_rate'), lambda v: float(Fraction(v)))
        suggested = {'mjpeg':'.jpg','png':'.png','webp':'.webp','bmp':'.bmp','tiff':'.tiff','av1':'.avif'}.get(s.get('codec_name'),'.png') if is_image else '.mp4'
        return dict(kind='image' if is_image else 'video',width=w,height=h,fps=None if is_image else fps,
                    duration_s=None if is_image else num(fmt.get('duration',s.get('duration')), float),
                    codec=s.get('codec_name'),size_bytes=Path(path).stat().st_size,
                    has_audio=any(x.get('codec_type')=='audio' for x in streams),
                    nb_frames=num(s.get('nb_frames'),int)), suggested
    except (subprocess.SubprocessError, ValueError, KeyError, StopIteration, OSError):
        raise ApiError(422,'not_media','The link did not contain a supported video or image.') from None


def extract_jpeg(path, t=0, width=960):
    try:
        r = subprocess.run(['ffmpeg','-v','error','-nostdin','-protocol_whitelist','file,pipe','-format_whitelist',DEMUXERS,'-ss',str(t),
                            '-i',str(path),'-map','0:v:0','-frames:v','1','-vf',f"scale='min(iw,{width})':-2",
                            '-threads','1','-q:v','3','-c:v','mjpeg','-f','image2pipe','pipe:1'],
                           capture_output=True, timeout=30, check=True)
        if not r.stdout.startswith(b'\xff\xd8'):
            raise ValueError
        return r.stdout
    except (subprocess.SubprocessError, OSError, ValueError):
        raise ApiError(422,'no_frame','No frame is available at that timestamp.') from None
