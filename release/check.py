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


def numeric(version):
    require(re.fullmatch(r"[0-9]{1,6}\.[0-9]{1,6}(\.[0-9]{1,6})?", version),
            "Invalid release version")
    parts = tuple(map(int, version.split(".")))
    return parts + (0,) * (3 - len(parts))


def upgrade(version, code, previous):
    require(type(previous["code"]) is int and 20 <= previous["code"] < code
            and numeric(previous["version"]) < numeric(version),
            "Increase both versionCode and numeric versionName")


def fetch(url):
    return json.loads(subprocess.check_output([
        "curl", "-fsSL", "--retry", "3", "--max-time", "60", url]))


def history(version, code, latest):
    # v0.21 already has a tag. Never recycle either coordinate.
    upgrade(version, code, dict(version="0.21", code=21))
    upgrade(version, code, latest)
    page = 1
    seen = set()
    while True:
        releases = fetch("https://api.github.com/repos/naclonts/tiny-reader/"
                         f"releases?per_page=100&page={page}")
        require(isinstance(releases, list), "Cannot read public releases")
        for release in releases:
            if release["draft"]:
                continue
            tag = release["tag_name"]
            require(tag.startswith("v"), "Unexpected public tag")
            numeric(tag[1:])
            data = fetch("https://github.com/naclonts/tiny-reader/releases/"
                         f"download/{tag}/update.json")
            require(tag == "v" + data["version"], "Published tag/metadata mismatch")
            upgrade(version, code, data)
            seen.add((tag, data["code"]))
        if len(releases) < 100:
            break
        page += 1
    require(("v0.20", 20) in seen and ("v" + latest["version"], latest["code"]) in seen,
            "Missing baseline or inconsistent Latest release")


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
        history(version, code, json.load(sys.stdin))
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
