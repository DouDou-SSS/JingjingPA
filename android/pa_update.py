"""One explicitly published, short-lived APK offer per paired PA gateway."""
from __future__ import annotations

import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import tempfile
import time
from xml.etree import ElementTree

APP = 'local.pa.lx04'
MAX_SIZE = 128 * 1024 * 1024
TTL = 24 * 60 * 60
META = '/pa/update'
BASE = META + '/'


def atomic(path, write):
    with tempfile.NamedTemporaryFile(dir=path.parent, delete=False) as f:
        tmp = Path(f.name)
        try:
            write(f)
            f.flush()
            os.fsync(f.fileno())
            os.replace(tmp, path)
        finally:
            tmp.unlink(missing_ok=True)


def checked(data):
    if not (isinstance(data, dict) and data.keys() == {'package','code','version','size','sha256','expires'}
            and data['package'] == APP and type(data['code']) is int and 0 < data['code'] < 2**31
            and isinstance(data['version'], str) and re.fullmatch(r'[0-9]+\.[0-9]+\.[0-9]+(?:-probe)?', data['version'])
            and isinstance(data['sha256'], str) and re.fullmatch('[0-9a-f]{64}', data['sha256'])
            and type(data['size']) is int and 0 < data['size'] <= MAX_SIZE
            and type(data['expires']) is int and time.time() < data['expires'] <= time.time()+TTL):
        raise ValueError('invalid or expired update')
    return data


def publish(profile, manifest, apk, expected):
    # Only the version pinned by kit.py may be staged. Never accept a caller-supplied URL.
    xml = ElementTree.parse(manifest).getroot()
    ns = '{http://schemas.android.com/apk/res/android}'
    data = checked(dict(package=xml.get('package'), code=int(xml.get(ns+'versionCode')),
                        version=xml.get(ns+'versionName'), size=apk.stat().st_size, sha256=expected,
                        expires=int(time.time()) + TTL))
    root = profile/'update'
    root.mkdir(mode=0o700, exist_ok=True)
    if root.is_symlink() or apk.is_symlink():
        raise ValueError('invalid update path')

    def copy(out):
        digest = hashlib.sha256()
        with apk.open('rb') as f:
            for buf in iter(lambda:f.read(256*1024), b''):
                if out.tell()+len(buf) > data['size']:
                    raise ValueError('APK changed')
                digest.update(buf)
                out.write(buf)
        if out.tell() != data['size'] or digest.hexdigest() != expected:
            raise ValueError('APK checksum mismatch')

    atomic(root/'release.apk', copy)
    (root/'received').unlink(missing_ok=True)
    atomic(root/'offer.json', lambda f:f.write(json.dumps(data).encode()))
    return data


def withdraw(profile):
    root = profile/'update'
    if root.is_symlink():
        raise ValueError('invalid update path')
    for name in ('offer.json','release.apk','received'):
        (root/name).unlink(missing_ok=True)


def offer(profile):
    root = profile/'update'
    meta = root/'offer.json'
    apk = root/'release.apk'
    try:
        if root.is_symlink() or meta.is_symlink() or apk.is_symlink() or meta.stat().st_size > 1024:
            return None
        item = checked(json.loads(meta.read_bytes()))
        if apk.is_file() and apk.stat().st_size == item['size']:
            return item
    except (OSError, ValueError, TypeError):
        pass
    return None


def confirmed(profile, item):
    marker = profile/'update'/'received'
    try:
        return not marker.is_symlink() and marker.read_bytes() == item['sha256'].encode()
    except OSError:
        return False


def notify(handler):
    # Called only on authenticated /next. A download is not an installation receipt.
    value = handler.headers.get('X-PA-Build', '')
    if not re.fullmatch('[0-9]{1,9}', value):
        return
    root = handler.server.root
    item = offer(root)
    if not item:
        return
    if int(value) < item['code']:
        handler.send_header('X-PA-Update', str(item['code']))
    elif int(value) == item['code'] and not confirmed(root, item):
        if handler.headers.get('X-PA-Installed') == item['sha256']:
            try:
                atomic(root/'update'/'received', lambda f:f.write(item['sha256'].encode()))
            except OSError:
                pass
        else:
            handler.send_header('X-PA-Verify', str(item['code']))


def respond(handler):
    # Caller's origin checks are the same as for voice and sessions.
    root = handler.server.root
    item = offer(root)
    if handler.path == META:
        if not item:
            return handler.answer(204)
        return handler.answer(200, json.dumps(item).encode(), content_type='application/json')
    if not item or handler.path != BASE + item['sha256'] + '.apk':
        return handler.answer(404)
    try:
        stream = (root/'update'/'release.apk').open('rb')
    except OSError:
        return handler.answer(410)
    with stream:
        if hashlib.file_digest(stream, 'sha256').hexdigest() != item['sha256'] or offer(root) != item:
            return handler.answer(409)
        stream.seek(0)
        handler.send_response(200)
        handler.send_header('Content-Length', str(item['size']))
        handler.send_header('Content-Type','application/vnd.android.package-archive')
        handler.send_header('Cache-Control','no-store')
        handler.end_headers()
        try:
            handler.connection.settimeout(25)
            shutil.copyfileobj(stream, handler.wfile, 128*1024)
        except OSError:
            handler.close_connection = True
