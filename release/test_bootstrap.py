"""Real disposable PKCS12 files, fake GitHub. No live credentials or network."""
import base64
import contextlib
import io
import os
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch

import bootstrap as b


class OwnerSetup(unittest.TestCase):
    def setUp(self):
        self.stack = contextlib.ExitStack()
        self.addCleanup(self.stack.close)
        self.root = Path(self.stack.enter_context(tempfile.TemporaryDirectory()))
        self.backup = Path(self.stack.enter_context(tempfile.TemporaryDirectory(dir="/dev/shm")))
        self.password = os.urandom(25).hex().encode()
        self.remote = {}
        self.writes = []
        self.fail = True
        self.output = self.stack.enter_context(contextlib.redirect_stdout(io.StringIO()))
        self.stack.enter_context(patch("builtins.input", return_value="UPLOAD"))
        self.stack.enter_context(patch.object(b, "api", side_effect=self.api))
        real_run = b.run

        def fake(*args, data=b""):
            if args[0] == "keytool":
                return real_run(*args, data=data)
            name = args[3]
            self.assertEqual(args, ("gh", "secret", "set", name, "--repo", b.REPO, "--env", b.ENV))
            if self.fail and name == b.PASSWORD:
                raise subprocess.CalledProcessError(1, args)
            self.remote[name] = data
            self.writes.append(name)
        self.stack.enter_context(patch.object(b, "run", side_effect=fake))

    def api(self, endpoint):
        if endpoint == "user":
            return dict(login="naclonts")
        if endpoint == "repos/" + b.REPO:
            return dict(permissions=dict(admin=True))
        if endpoint == b.API:
            return dict(can_admins_bypass=False, deployment_branch_policy=dict(custom_branch_policies=True),
                        protection_rules=[dict(type="required_reviewers",
                                               reviewers=[dict(reviewer=dict(login="naclonts"))])])
        if endpoint.endswith("deployment-branch-policies"):
            return dict(total_count=2, branch_policies=[dict(type="tag", name="v*"),
                                                       dict(type="branch", name="main")])
        if endpoint.endswith("public-key"):
            return dict(key="mock")
        self.assertTrue(endpoint.endswith("/secrets?per_page=100"))
        secrets = [dict(name=n, updated_at="mock") for n in self.remote] if b.API in endpoint else []
        return dict(total_count=len(secrets), secrets=secrets)

    def test_resumption_and_recovery(self):
        with self.assertRaises(subprocess.CalledProcessError):
            b.provision(self.root, self.backup, self.password)
        key = self.root / "tiny-reader.p12"
        original = key.read_bytes()
        self.assertEqual(original, (self.backup / key.name).read_bytes())
        self.assertTrue(original == base64.b64decode(self.remote[b.STORE]))
        self.fail = False
        for _ in range(2):
            b.provision(self.root, self.backup, self.password)
        self.assertEqual(key.read_bytes(), original)
        self.assertTrue(self.remote[b.PASSWORD] == self.password)
        self.assertEqual(self.writes, [b.STORE, b.PASSWORD])
        self.assertNotIn(self.password.decode(), self.output.getvalue())
        self.assertTrue(base64.b64encode(original).decode() not in self.output.getvalue())
        with self.assertRaises(subprocess.CalledProcessError):
            b.provision(self.root, self.backup, b"wrong-password")
        self.remote.clear()
        with tempfile.TemporaryDirectory() as restored:
            with self.assertRaises(SystemExit):
                b.provision(Path(restored), self.backup, self.password, key)
            with patch.object(b, "ORIGINAL", b.fingerprint(key, self.password)):
                b.provision(Path(restored), self.backup, self.password, key)
            self.assertEqual((Path(restored) / key.name).read_bytes(), original)
        (self.root / "certificate.sha256").write_text("changed")
        with self.assertRaises(SystemExit):
            b.provision(self.root, self.backup, self.password)

    def test_reject_existing_or_unsafe_targets(self):
        self.remote[b.STORE] = b"unexpected"
        with self.assertRaises(SystemExit):
            b.provision(self.root, self.backup, self.password)
        self.remote.clear()
        with self.assertRaises(SystemExit):
            b.provision(self.root, self.root, self.password)
        (self.backup / "tiny-reader.p12").write_bytes(b"existing")
        with self.assertRaises(SystemExit):
            b.provision(self.root, self.backup, self.password)
        self.assertFalse(list(self.root.iterdir()))
        self.assertFalse(self.writes)
