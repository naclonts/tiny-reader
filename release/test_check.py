import json
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import check


class ReleaseTests(unittest.TestCase):
    def test_upgrade(self):
        previous = dict(version="0.20", code=20)
        check.upgrade("0.21", 21, previous)
        for version, code in [("0.20", 21), ("0.21", 20), ("0.21", 19)]:
            with self.assertRaises(SystemExit):
                check.upgrade(version, code, previous)
        with self.assertRaises(SystemExit):
            check.upgrade("0.23", 21, dict(version="0.22", code=22))

    def test_tag(self):
        version = check.ET.parse("AndroidManifest.xml").getroot().get(check.NS + "versionName")
        check.candidate("v" + version)
        with self.assertRaises(SystemExit):
            check.candidate("v" + version + "-rc")

    def test_metadata(self):
        expected = dict(version="0.21", code=21, size=10, sha256="a" * 64)
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "update.json"
            path.write_text(json.dumps(expected))
            check.verify_metadata(path, expected)
            for key in expected:
                path.write_text(json.dumps({**expected, key: "wrong"}))
                with self.assertRaises(SystemExit):
                    check.verify_metadata(path, expected)

    @patch("check.subprocess.check_output")
    def test_apk(self, run):
        signer = f"Number of signers: 1\nSigner #1 certificate SHA-256 digest: {check.PIN}"
        info = "package: name='app.tinyreader' versionCode='21' versionName='0.21' \nsdkVersion:'26'"
        with tempfile.TemporaryDirectory() as tmp:
            apk = Path(tmp) / "test.apk"
            apk.write_bytes(b"abc")
            run.side_effect = [signer, "", info]
            data = check.inspect_apk(apk, "0.21", 21)
            self.assertEqual(data["sha256"], check.hashlib.sha256(b"abc").hexdigest())
            self.assertEqual(data["size"], 3)
            for bad in [info.replace("app.", "evil."), info.replace("21", "20"),
                        info.replace("26", "27"), info + "\napplication-debuggable"]:
                run.side_effect = [signer, "", bad]
                with self.assertRaises(SystemExit):
                    check.inspect_apk(apk, "0.21", 21)
            for bad in [signer.replace(check.PIN, "debug"), signer.replace("signers: 1", "signers: 2")]:
                run.side_effect = [bad]
                with self.assertRaises(SystemExit):
                    check.inspect_apk(apk, "0.21", 21)
