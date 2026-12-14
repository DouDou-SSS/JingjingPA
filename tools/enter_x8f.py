"""Wait for a normal shutdown on this X8F USB port. Request Fastboot only."""
import datetime
import glob
import os
import plistlib
import select
import subprocess
import termios
import time
import tty
import hashlib
from bind import matches
from kit import require

port = None

def log(*args):
    print(datetime.datetime.now().isoformat(timespec='milliseconds'), *args, flush=True)

def devices(name):
    result = subprocess.check_output(['ioreg', '-a', '-r', '-p', 'IOService','-n', name, '-l','-w0'])
    if not result.strip():
        return []
    return [node for node in plistlib.loads(result) if port is None or node.get('locationID') == port]

def children(node):
    yield node
    for child in node.get('IORegistryEntryChildren', []):
        yield from children(child)

def check_ready(device_path):
    fd = os.open(device_path, os.O_RDWR | os.O_NOCTTY | os.O_NONBLOCK)
    try:
        tty.setraw(fd, termios.TCSANOW)
        settings = termios.tcgetattr(fd)
        settings[4] = settings[5] = termios.B115200
        settings[2] |= termios.CLOCAL | termios.CREAD
        termios.tcsetattr(fd, termios.TCSANOW, settings)
        limit = time.monotonic() + 3
        buf = b''
        requested = False
        while time.monotonic() < limit:
            if not select.select([fd], [], [], .06)[0]:
                continue
            part = os.read(fd, 64)
            if not part:
                break
            buf += part
            if not requested and buf.startswith(b'READY'):
                log('READY received, requesting Fastboot for this boot only')
                os.write(fd, b'FASTBOOT')
                requested = True
                buf = b''
                continue
            while requested and buf.startswith(b'READY'):
                buf = buf[5:]
            if requested and buf.endswith(b'TOOBTSAF'):
                log('Fastboot response received')
                return
            if len(buf) >= 48:
                break
        raise SystemExit('No Fastboot acknowledgement')
    finally:
        os.close(fd)

def main():
    global port
    live = devices("X8F")
    require(len(live)==1 and matches("x8f", live[0].get("USB Serial Number","")),
            "Connect just the recorded Pro 8 while powered on")
    port = live[0]["locationID"]
    require(port and live[0].get('idVendor')==0x0e8d, 'Unexpected USB port')
    log('Waiting for X8F preloader on same USB port')
    end = time.monotonic() + 260
    while time.monotonic() < end:
        if glob.glob('/dev/cu.usbmodem*'):
            for dev in devices('MT65xx Preloader'):
                if (dev.get('idVendor'),dev.get('idProduct')) != (0x0e8d,0x2000):
                    continue
                paths = {c.get('IOCalloutDevice') for c in children(dev) if c.get('IOCalloutDevice')}
                if len(paths) == 1:
                    path = paths.pop()
                    if not path.startswith('/dev/cu.usbmodem'):
                        continue
                    log('Matched preloader',path)
                    try:
                        check_ready(path)
                    except OSError as e:
                        raise SystemExit('Serial ended, check Fastboot manually') from e
                    return
        time.sleep(.045)
    raise SystemExit('No matching preloader port observed')

if __name__ == '__main__':
    main()
