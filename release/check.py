"""Validate the same release contract as src/Updates.java."""
import hashlib
import json
import re
import subprocess
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

PIN = "7c271769beee54274eac3193c15a1f535e5891d3328ed37bdcc96d7eb03b75a7"
PACKAGE = "app.tinyreader"
NS = "{http://schemas.android.com/apk/res/android}"


def require(condition, message):
    if not condition:
        raise SystemExit(message)


def candidate(tag):
    root = ET.parse("AndroidManifest.xml").getroot()
    version = root.get(NS + "versionName")
    code = int(root.get(NS + "versionCode"))
    require(root.get("package") == PACKAGE, "Application ID changed")
    require(re.fullmatch(r"[0-9]{1,6}\.[0-9]{1,6}(\.[0-9]{1,6})?", version)
            and tag == "v" + version, "Tag must match updater-compatible versionName")
    require(20 < code <= 2100000000, "Invalid versionCode for v0.20 upgrade")
    return version, code


def upgrade(version, code, previous):
    require(type(previous["code"]) is int and 20 <= previous["code"] < code
            and previous["version"] != version, "Bump versionCode and versionName")


def inspect_apk(apk, version, code):
    def read(*args):
        return subprocess.check_output([*args, str(apk)], text=True)

    signature = read("apksigner", "verify", "--verbose", "--print-certs")
    require("Number of signers: 1" in signature.splitlines()
            and f"Signer #1 certificate SHA-256 digest: {PIN}" in signature.splitlines(),
            "Expected one v0.20 release signer")
    read("zipalign", "-c", "-P", "16", "4")
    info = read("aapt", "dump", "badging")
    require(info.startswith(f"package: name='{PACKAGE}' versionCode='{code}' versionName='{version}' ")
            and "sdkVersion:'26'" in info.splitlines() and "application-debuggable" not in info,
            "Unexpected APK package, version, min SDK or debug flag")
    size = apk.stat().st_size
    require(0 < size <= 512 * 1024**2, "APK outside updater size limits")
    digest = hashlib.sha256()
    with apk.open("rb") as stream:
        for block in iter(lambda: stream.read(1048576), b""):
            digest.update(block)
    return dict(version=version, code=code, size=size, sha256=digest.hexdigest())


def verify_metadata(path, expected):
    raw = path.read_bytes()
    require(len(raw) <= 8192 and json.loads(raw, parse_float=str) == expected,
            "Release metadata mismatch")


if __name__ == "__main__":
    mode, tag, *args = sys.argv[1:]
    version, code = candidate(tag)
    if mode == "preflight":
        upgrade(version, code, json.load(sys.stdin))
    else:
        directory = Path(args[0])
        data = inspect_apk(directory / "TinyReader.apk", version, code)
        metadata = directory / "update.json"
        if mode == "generate":
            metadata.write_text(json.dumps(data) + "\n")
        verify_metadata(metadata, data)

        if mode == "draft":
            draft = json.load(sys.stdin)
            assets = draft["assets"]
            require(draft["draft"] and draft["tag_name"] == tag and len(assets) == 2,
                    "Unexpected draft")
            expected = {"TinyReader.apk": data["sha256"],
                        "update.json": hashlib.sha256(metadata.read_bytes()).hexdigest()}
            require({a["name"]: a["digest"] for a in assets if a["state"] == "uploaded"}
                    == {name: "sha256:" + digest for name, digest in expected.items()},
                    "Draft upload incomplete or corrupt")
