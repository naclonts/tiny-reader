#!/usr/bin/env bash
# Run after release/sign.sh, from a clean checkout of the tag.
set -euo pipefail
cd "$(dirname "$0")/.."
: "${RELEASE_TAG:?Missing release tag}"
repo=naclonts/tiny-reader
[[ "$(git rev-parse HEAD)" == "$(git rev-parse "$RELEASE_TAG^{commit}")" ]]
export PATH="${ANDROID_HOME:?}/build-tools/35.0.0:$PATH"
python3 release/check.py verify "$RELEASE_TAG" build/release
digest=$(sha256sum build/release/TinyReader.apk | cut -d" " -f1)
[[ "$digest" == "${APPROVED_APK_SHA256:?Device approval missing}" ]] || {
    echo "Device approval does not match signed APK" >&2
    exit 1
}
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
# The release is public now. Never republish on a failed CDN check.
root=https://github.com/naclonts/tiny-reader/releases
check_public() {
    curl -fsSL --max-time 60 "$root/latest/download/update.json" |
        cmp - build/release/update.json || return 1
    for route in latest/download "download/$RELEASE_TAG"; do
        curl -fsSL --max-time 180 "$root/$route/TinyReader.apk" |
            cmp - build/release/TinyReader.apk || return 1
    done
}
for delay in 0 15 45; do
    sleep "$delay"
    if check_public; then exit 0; fi
done
echo "Already published. Inspect public downloads before any further action." >&2
exit 1
