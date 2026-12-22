#!/usr/bin/env bash
# Sign only an already built APK. Never generate or fall back to a different key.
set +x
set -euo pipefail
cd "$(dirname "$0")/.."
: "${TINY_READER_KEYSTORE:?Missing TINY_READER_KEYSTORE. See release/README.md}"
: "${TINY_READER_PASSWORD:?Missing TINY_READER_PASSWORD. See release/README.md}"
expected=$(cd release && python3 -c 'from check import PIN; print(PIN)')
umask 077
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
printf '%s' "$TINY_READER_KEYSTORE" | base64 --decode > "$work/release.p12"
unset TINY_READER_KEYSTORE
actual=$(keytool -exportcert -keystore "$work/release.p12" -alias tinyreader \
  -storepass:env TINY_READER_PASSWORD | sha256sum | cut -d' ' -f1)
[[ "$actual" == "$expected" ]] || { echo "Wrong release signing certificate" >&2; exit 1; }
# Exercise the private key too. A certificate-only backup cannot sign.
keytool -certreq -keystore "$work/release.p12" -alias tinyreader \
  -storepass:env TINY_READER_PASSWORD -keypass:env TINY_READER_PASSWORD >/dev/null
if [[ ${1:-} == --check ]]; then
    echo "Verified credentials against pinned certificate"
    exit 0
fi
export PATH="${ANDROID_HOME:?}/build-tools/35.0.0:$PATH"
apksigner sign --ks "$work/release.p12" --ks-key-alias tinyreader --ks-pass env:TINY_READER_PASSWORD \
  --out "$work/TinyReader.apk" build/unsigned.apk
unset TINY_READER_PASSWORD
python3 release/check.py generate "${RELEASE_TAG:?}" "$work"
mkdir -p build/release
cp "$work"/{TinyReader.apk,update.json} build/release/
cat build/release/update.json
