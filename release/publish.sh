#!/usr/bin/env bash
# Run after release/sign.sh, from a clean checkout of the tag.
set -euo pipefail
cd "$(dirname "$0")/.."
: "${RELEASE_TAG:?Missing release tag}"
repo=naclonts/tiny-reader
[[ "$(git rev-parse HEAD)" == "$(git rev-parse "$RELEASE_TAG^{commit}")" ]]
export PATH="${ANDROID_HOME:?}/build-tools/35.0.0:$PATH"
python3 release/check.py verify "$RELEASE_TAG" build/release
release/trusted.sh
release/preflight.sh
# Fail closed on an API failure, existing draft or published release.
existing=$(gh api --paginate "repos/$repo/releases?per_page=100" --jq '.[].tag_name')
if grep -Fxq "$RELEASE_TAG" <<< "$existing"; then
    echo "Release or draft exists. Inspect it before retrying. See release/README.md" >&2
    exit 1
fi
cd build/release
gh release create "$RELEASE_TAG" --draft --repo "$repo" --verify-tag --title "Tiny Reader $RELEASE_TAG for Android" \
  --notes "Download TinyReader.apk for Android 8 or later. Future releases update the v0.20 release installation in place. Earlier debug builds have a different signing key. Uninstalling clears local recordings and transcripts." \
  TinyReader.apk update.json
cd ../..
id=$(gh api --paginate "repos/$repo/releases?per_page=100" | jq -r --arg tag "$RELEASE_TAG" '.[] | select(.draft and .tag_name == $tag) | .id')
[[ "$id" =~ ^[0-9]+$ ]]
gh api "repos/$repo/releases/$id" | python3 release/check.py draft "$RELEASE_TAG" build/release
release/trusted.sh
release/preflight.sh
gh api --method PATCH "repos/$repo/releases/$id" -F draft=false --silent
