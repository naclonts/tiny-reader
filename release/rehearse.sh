#!/usr/bin/env bash
# Run after ./build.sh --test --unsigned. No network, secrets or publish step.
set -euo pipefail
export PYTHONDONTWRITEBYTECODE=1
cd "$(dirname "$0")/.."
umask 077
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
mkdir "$work"/{build,release}
cp build/unsigned.apk "$work/build/"
cp AndroidManifest.xml "$work/"
cp release/{sign.sh,check.py,configure.sh} "$work/release/"
cd "$work"
printf '%s\n' disposable > password.txt
keytool -genkeypair -storetype PKCS12 -keystore tiny-reader.p12 -alias tinyreader \
  -keyalg RSA -keysize 2048 -validity 1 -storepass:file password.txt -dname 'CN=Disposable Test Only'
if release/configure.sh . --check; then
    echo 'Production check accepted test credentials' >&2
    exit 1
fi
# Only the isolated test copy gets a disposable pin. No production override.
pin=$(keytool -exportcert -alias tinyreader -keystore tiny-reader.p12 \
  -storepass:file password.txt | sha256sum | cut -d' ' -f1)
sed -i "s/^PIN = .*/PIN = \"$pin\"/" release/check.py
release/configure.sh . --check
tag=$(python3 -c 'from release.check import ET, NS; print("v" + ET.parse("AndroidManifest.xml").getroot().get(NS+"versionName"))')
RELEASE_TAG="$tag" TINY_READER_PASSWORD=disposable TINY_READER_KEYSTORE=$(base64 < tiny-reader.p12) release/sign.sh
export PATH="$ANDROID_HOME/build-tools/35.0.0:$PATH"
python3 - "$tag" <<'PY'
import hashlib, json, sys
from pathlib import Path
assets = [{"name": p.name, "digest": "sha256:" + hashlib.sha256(p.read_bytes()).hexdigest(),
           "state": "uploaded"} for p in Path("build/release").iterdir()]
Path("draft.json").write_text(json.dumps(dict(tag_name=sys.argv[1], draft=True, assets=assets)))
PY
python3 release/check.py draft "$tag" build/release < draft.json
if sed 's/sha256:/invalid:/g' draft.json | python3 release/check.py draft "$tag" build/release; then
    echo 'Verifier accepted corrupt draft' >&2
    exit 1
fi
echo "Disposable signing and draft checks passed"
