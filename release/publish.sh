#!/usr/bin/env bash
# Run after release/sign.sh, from a clean checkout of the tag.
set -euo pipefail
cd "$(dirname "$0")/.."
: "${RELEASE_TAG:?Missing release tag}"
repo=naclonts/tiny-reader
[[ "$(git rev-parse HEAD)" == "$(git rev-parse "$RELEASE_TAG^{commit}")" ]]
cd build/release
python3 - "$RELEASE_TAG" <<'PY'
import json, hashlib, sys
from pathlib import Path
v=json.loads(Path('update.json').read_text())
if 'v'+v['version'] != sys.argv[1] or hashlib.sha256(Path('TinyReader.apk').read_bytes()).hexdigest()!=v['sha256']:
    sys.exit('Release metadata mismatch')
PY
gh release create "$RELEASE_TAG" --repo "$repo" --verify-tag --title "Tiny Reader $RELEASE_TAG for Android" \
  --notes "Download TinyReader.apk for Android 8 or later. Future releases update the v0.20 release installation in place. Earlier debug builds have a different signing key. Uninstalling clears local recordings and transcripts." \
  TinyReader.apk update.json
