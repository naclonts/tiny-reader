"""Exercise publication control flow with fake GitHub, network and APK tooling."""
import hashlib
import os
import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path


class Pipeline(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name)
        (self.root / "release").mkdir()
        for name in ["sign.sh", "publish.sh", "trusted.sh"]:
            shutil.copy("release/" + name, self.root / "release")
        out = self.root / "build/release"
        out.mkdir(parents=True)
        (out / "TinyReader.apk").write_bytes(b"test")
        (out / "update.json").write_text("{}")
        self.env = dict(PATH=f"{self.root}:/usr/bin:/bin", ANDROID_HOME=str(self.root),
                        RELEASE_TAG="v0.22", APPROVED_APK_SHA256=hashlib.sha256(b"test").hexdigest(),
                        LOG=str(self.root / "calls"))
        self.stub("python3", "exit 0")
        self.stub("release/preflight.sh", "exit 0")
        self.stub("git", """
if [[ $1 == rev-parse ]]; then
    if [[ $2 == FETCH_HEAD* ]]; then echo "${REMOTE:-head}"; else echo head; fi
fi""")
        self.stub("curl", """
if [[ $* == *update.json ]]; then cat build/release/update.json; else cat build/release/TinyReader.apk; fi""")
        self.stub("gh", """
echo "$*" >> "$LOG"
case "$*" in
  *--jq*) echo "${EXISTING:-v0.20}" ;;
  *--paginate*) echo '[{"draft":true,"tag_name":"v0.22","id":42}]' ;;
  *"release create"*) exit "${CREATE_STATUS:-0}" ;;
esac""")

    def stub(self, name, body):
        path = self.root / name
        path.write_text("#!/bin/bash\nset -eu\n" + body + "\n")
        path.chmod(0o755)

    def invoke(self, name="publish.sh", **env):
        return subprocess.run(["release/" + name], cwd=self.root, env={**self.env, **env},
                              capture_output=True, text=True)

    def test_missing_credentials(self):
        for values in [{}, {"TINY_READER_KEYSTORE": "invalid"}]:
            result = self.invoke("sign.sh", **values)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("Missing TINY_READER", result.stderr)

    def test_untrusted_or_unapproved(self):
        for values in [dict(REMOTE="moved"), dict(RELEASE_TAG="main"),
                       dict(APPROVED_APK_SHA256=""), dict(APPROVED_APK_SHA256="incorrect")]:
            self.assertNotEqual(self.invoke(**values).returncode, 0)
        self.assertFalse((self.root / "calls").exists())

    def test_interrupted_draft(self):
        self.assertNotEqual(self.invoke(CREATE_STATUS="1").returncode, 0)
        self.assertNotEqual(self.invoke(EXISTING="v0.22").returncode, 0)
        log = (self.root / "calls").read_text()
        self.assertEqual(log.count("release create"), 1)
        self.assertNotIn("PATCH", log)
        # Owner has inspected and removed the unpublished draft.
        result = self.invoke()
        self.assertEqual(result.returncode, 0, result.stderr)
        log = (self.root / "calls").read_text()
        self.assertEqual(log.count("PATCH"), 1)
        self.assertIn("releases/42 -F draft=false", log)
