"""Firmware receipts, local profiles and simulated USB guards. Never contacts a device."""
from pathlib import Path
import tempfile
import sys
import unittest
from unittest.mock import patch

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0,str(ROOT/"tools"))
import kit, lx04, pa, x8f


def receipt(name):
    if name in ("readback","upgrade"):
        body = "32768 / 32768 Readback Succeeded." if name=="readback" else (
            "Firmware Upgrade Command::Create " +
            " ".join(f"WRITE TO PARTITION [ {part} ]" for part in lx04.PARTS) + " Download Succeeded.")
        return f"DA Connected {body} All command exec done! Disconnect!"
    part = name.removeprefix("apply-")
    n = x8f.COUNTS[part]
    return "".join(f"Sending sparse '{part}_a' {i}/{n} OKAY\nWriting '{part}_a' OKAY\n"
                   for i in range(1,n+1)) + "Finished. Total time: 1s"


class Recovery(unittest.TestCase):
    def test_spft(self):
        for action in ("readback","upgrade"):
            text=receipt(action)
            lx04.check_receipt(action, text)
            self.assertRaises(RuntimeError,lx04.check_receipt,action,text.replace("DA Connected",""))
            self.assertRaises(RuntimeError,lx04.check_receipt,action,text+"\nException: err_code")
        self.assertRaises(RuntimeError,lx04.check_receipt,"upgrade",receipt("upgrade").replace("system_b","boot_b"))

    def test_fastboot(self):
        for name,count in x8f.COUNTS.items():
            text=receipt("apply-"+name)
            self.assertEqual(x8f.receipt(name,text,0),count)
            self.assertRaises(RuntimeError,x8f.receipt,name,text,1)
            for bad in (text.replace("_a'","_b'"),text.replace("OKAY","FAILED",1),
                        text.replace("Writing ","Ignoring ",1),text.replace("Finished.","Missing.")):
                self.assertRaises(RuntimeError,x8f.receipt,name,bad,0)
        self.assertRaises(RuntimeError,x8f.receipt,"system",receipt("apply-system").replace("2/27 ","1/27 "),0)
        self.assertRaises(RuntimeError,x8f.receipt,"system",receipt("apply-boot").replace("boot_a","system_a"),0)

    def test_wrong_device(self):
        with patch("subprocess.check_output",side_effect=AssertionError):
            self.assertRaises(RuntimeError,x8f.Fastboot,"not-this-pro8")
        with patch("pa.material",return_value="adb"), patch("subprocess.check_output",return_value="different"):
            self.assertRaises(RuntimeError,pa.Device,"lx04","test-usb")
        with patch("pa.material",return_value="adb"), patch("subprocess.check_output",return_value="test-usb"), \
                patch.object(pa.Device,"shell",return_value="mi_lx04\n27\n1\n0"):
            self.assertRaises(RuntimeError,pa.Device,"x8f","test-usb")

    def test_slot(self):
        fb=object.__new__(x8f.Fastboot)
        data={"product":"mico_x8f","current-slot":"_b","version-bootloader":x8f.BOOT_B,
              "slot-count":"2","unlocked":"yes","slot-unbootable:_b":"no","slot-successful:_b":"yes",
              "battery-soc-ok":"yes","max-download-size":"0x8000000","partition-size:system_b":"c0000000",
              "battery-voltage":"4030mV"}
        data.update({"partition-size:"+k+"_a":f"{v:x}" for k,v in x8f.PARTS.items()})
        fb.get=data.__getitem__
        fb.guard()
        for k,v in (("current-slot","_a"),("slot-successful:_b","no"),("unlocked","no"),
                    ("battery-voltage","3600mV"),("partition-size:system_a","1")):
            with patch.dict(data,{k:v}):
                self.assertRaises(RuntimeError,fb.guard)

    def test_no_implicit_write(self):
        with patch("x8f.check_images"), patch("x8f.Fastboot") as fb, \
                patch.object(sys,"argv",["x8f.py",".","--serial","fixture"]), \
                patch("subprocess.run",side_effect=AssertionError):
            x8f.main()
            fb.return_value.guard.assert_called_once()
        with patch("lx04.Device",side_effect=AssertionError), patch.object(sys,"argv",["lx04.py","upgrade","."]):
            self.assertRaises(RuntimeError,lx04.main)

    def test_profiles(self):
        with tempfile.TemporaryDirectory() as work, patch.object(pa,"SUPPORT",Path(work)):
            for p,peer in [("x8f","192.0.2.3"),("lx04","192.0.2.4")]:
                pa.prepare(p,"192.0.2.1",peer)
                self.assertRaises(RuntimeError,pa.prepare,p,"192.0.2.1",peer)
                self.assertEqual(pa.profile_check(p)["peer"],peer)
            self.assertNotEqual(pa.profile_check("x8f")["token"],pa.profile_check("lx04")["token"])
            self.assertEqual((pa.state("x8f")/"clock-layout.json").read_bytes(),
                             (kit.REC/"x8f/clock-layout.json").read_bytes())
            self.assertFalse((pa.state("lx04")/"clock-editor.enabled").exists())

    def test_apks(self):
        for v in kit.APKS:
            kit.apk(v)
