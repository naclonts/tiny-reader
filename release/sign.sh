#!/usr/bin/env bash
# Sign only an already built APK. Never generate or fall back to a different key.
set -euo pipefail
cd "$(dirname "$0")/.."
: "${TINY_READER_KEYSTORE:?Missing base64 release keystore}"
: "${TINY_READER_PASSWORD:?Missing release password}"
export PATH="${ANDROID_HOME:?}/build-tools/35.0.0:$PATH"
expected=7c271769beee54274eac3193c15a1f535e5891d3328ed37bdcc96d7eb03b75a7
umask 077
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
printf '%s' "$TINY_READER_KEYSTORE" | base64 --decode > "$work/release.p12"
unset TINY_READER_KEYSTORE
actual=$(keytool -exportcert -keystore "$work/release.p12" -alias tinyreader \
  -storepass:env TINY_READER_PASSWORD | sha256sum | cut -d' ' -f1)
[[ "$actual" == "$expected" ]] || { echo "Wrong release signing certificate" >&2; exit 1; }
apksigner sign --ks "$work/release.p12" --ks-key-alias tinyreader --ks-pass env:TINY_READER_PASSWORD \
  --out "$work/TinyReader.apk" build/unsigned.apk
unset TINY_READER_PASSWORD
apksigner verify --verbose --print-certs "$work/TinyReader.apk" | tee "$work/signature"
grep -Fx "Signer #1 certificate SHA-256 digest: $expected" "$work/signature"
grep -Fx "Number of signers: 1" "$work/signature"
zipalign -c -P 16 4 "$work/TinyReader.apk"
aapt dump badging "$work/TinyReader.apk" > "$work/badging"
python3 - "$work" <<'PY'
import hashlib, json, os, re, sys, xml.etree.ElementTree as ET
from pathlib import Path
work = Path(sys.argv[1])
attrs = ET.parse('AndroidManifest.xml').getroot().attrib
ns = '{http://schemas.android.com/apk/res/android}'
version, code = attrs[ns+'versionName'], int(attrs[ns+'versionCode'])
if not re.fullmatch(r'[0-9]+\.[0-9]+(?:\.[0-9]+)?',version) or os.environ.get('RELEASE_TAG') != 'v'+version:
    sys.exit('Set RELEASE_TAG to the exact vX.Y version in AndroidManifest.xml')
if not (work/'badging').read_text().startswith(f"package: name='app.tinyreader' versionCode='{code}' versionName='{version}' "):
    sys.exit('APK package or version does not match the manifest')
apk=work/'TinyReader.apk'
digest=hashlib.sha256()
with apk.open('rb') as stream:
    for block in iter(lambda: stream.read(1048576), b''):
        digest.update(block)
(work/'update.json').write_text(json.dumps(dict(version=version,code=code,size=apk.stat().st_size,sha256=digest.hexdigest()))+'\n')
PY
mkdir -p build/release
cp "$work"/{TinyReader.apk,update.json} build/release/
cat build/release/update.json
