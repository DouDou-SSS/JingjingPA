"""Record only salted local fingerprints for the owner's firmware workflow."""
import argparse
import hashlib
import os
import secrets
from kit import HOME, require


def fingerprint(salt, *values):
    require(all(v and v.isascii() and v.isprintable() and v.strip()==v for v in values), "Missing device identity")
    return hashlib.sha256("\0".join((salt,*values)).encode()).hexdigest()


def matches(profile, *values):
    path = HOME/"bindings"/(profile+".txt")
    if not path.is_file() or path.is_symlink():
        return False
    salt, expected = path.read_text().split()
    return secrets.compare_digest(expected, fingerprint(salt,*values))


def main():
    from pa import Device
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("profile", choices=["x8f","lx04"])
    parser.add_argument("--serial",help="USB serial for authorized ADB")
    parser.add_argument("--confirm", action="store_true", help="Save a local binding for this single device")
    args = parser.parse_args()
    if args.profile=="x8f" and not args.serial:
        from enter_x8f import devices
        live = devices("X8F")
        require(len(live)==1 and live[0].get("idVendor")==0x0e8d and live[0].get("locationID"),"Need one powered-on X8F")
        ids = (live[0].get("USB Serial Number",""),)
    else:
        device = Device(args.profile,args.serial)
        ids = (args.serial,)
        if args.profile=="lx04":
            require(device.shell("getprop ro.product.model; getprop ro.board.platform; id -u").splitlines()==["LX04","mt8167","0"],"Need LX04 with existing USB root ADB")
            ids += (device.shell("getprop ro.serialno"),)
    salt = secrets.token_hex(16)
    digest = fingerprint(salt,*ids)
    print("Detected",args.profile,"USB suffix",ids[0][-4:])
    if args.confirm:
        folder = HOME/"bindings"
        folder.mkdir(mode=0o700,parents=True,exist_ok=True)
        with (folder/(args.profile+".txt")).open("x") as f:
            f.write(salt+" "+digest+"\n")
        print("Local binding saved. No device write.")


if __name__=="__main__":
    os.umask(0o077)
    main()
