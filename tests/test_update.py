"""Only loopback and a disposable paired gateway. No real devices or models."""
import hashlib
import http.client
import json
from pathlib import Path
import secrets
import ssl
import sys
import tempfile
import threading
import unittest

sys.path.insert(0,str(Path(__file__).resolve().parents[1]/"android"))
import gateway
import pa_update as up


class UpdateTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.root = Path(directory.name)/"profile"
        gateway.prepare(self.root,"127.0.0.1",0,"127.0.0.1")
        with gateway.database(self.root) as db:
            gateway.prepare_playback(db)
        server = gateway.ThreadingHTTPServer(("127.0.0.1",0),gateway.ProbeHandler)
        server.root = self.root
        server.harness_socket = None
        server.peer = "127.0.0.1"
        server.auth = "Bearer "+secrets.token_hex(32)
        cert = self.root/"mac-ca.pem"
        ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        ctx.load_cert_chain(cert,self.root/"key.pem")
        server.socket = ctx.wrap_socket(server.socket,server_side=True)
        self.ctx = ssl.create_default_context(cafile=str(cert))
        self.server = server
        self.addCleanup(server.server_close)
        threading.Thread(target=server.serve_forever,daemon=True).start()
        self.addCleanup(server.shutdown)
        self.data = secrets.token_bytes(291000)
        self.digest = hashlib.sha256(self.data).hexdigest()
        self.apk = Path(directory.name)/"fixture.apk"
        self.apk.write_bytes(self.data)
        self.url = up.BASE+self.digest+".apk"
        self.manifest = Path(__file__).resolve().parents[1]/"android/AndroidManifest.xml"

    def get(self, path, **extra):
        conn = http.client.HTTPSConnection(*self.server.server_address,context=self.ctx,timeout=4)
        try:
            conn.request("GET",path,headers={"Authorization":self.server.auth,**extra})
            r = conn.getresponse()
            return r.status,r.read(),r.headers
        finally:
            conn.close()

    def publish(self):
        return up.publish(self.root,self.manifest,self.apk,self.digest)

    def test_authenticated_offer(self):
        self.assertEqual(self.get(up.META)[0],204)
        item = self.publish()
        self.assertIsNone(up.offer(self.root.parent/"other"))
        self.assertEqual(self.get(up.META,Authorization='invalid')[0],403)
        self.server.peer = '127.0.0.2'
        self.assertEqual(self.get(self.url)[0],403)
        self.server.peer = '127.0.0.1'
        self.assertEqual(json.loads(self.get(up.META)[1]),item)
        self.assertEqual(self.get(up.BASE+"../key.pem")[0],404)
        self.assertEqual(self.get(self.url+"?x")[0],404)
        self.assertEqual(self.get(self.url)[:2],(200,self.data))
        self.assertFalse(up.confirmed(self.root,item))
        with self.assertRaises(ValueError):
            up.publish(self.root,self.manifest,self.apk,"a"*64)
        (self.root/'update/release.apk').write_bytes(b'x'*len(self.data))
        self.assertEqual(self.get(self.url)[0],409)
        up.withdraw(self.root)
        self.assertEqual(self.get(up.META)[0],204)
        self.assertEqual(self.get(self.url)[0],404)

    def test_receipt(self):
        item = self.publish()
        def poll(code,sha=''):
            return self.get('/next',**{'X-PA-Build':str(code),'X-PA-Installed':sha})[2]
        self.assertIsNone(self.get('/next')[2].get("X-PA-Update"))
        code = item['code']
        self.assertEqual(poll(code-1)['X-PA-Update'],str(code))
        self.assertIsNone(poll(code+1).get('X-PA-Update'))
        self.assertEqual(poll(code,'invalid')['X-PA-Verify'],str(code))
        self.assertFalse(up.confirmed(self.root,item))
        poll(code,self.digest)
        self.assertTrue(up.confirmed(self.root,item))
        item['expires']=0
        (self.root/'update/offer.json').write_text(json.dumps(item))
        self.assertEqual(self.get(up.META)[0],204)
        self.assertEqual(self.get(self.url)[0],404)
