#!/usr/bin/env bash
# Usage: release/local.sh vX.Y /path/to/private/signing-directory
set +x
set -euo pipefail
cd "$(dirname "$0")/.."
export RELEASE_TAG=${1:?Specify vX.Y}
dir=${2:?Specify the private signing directory}
test -s "$dir/tiny-reader.p12" && test -s "$dir/password.txt" || exit 1
release/preflight.sh
release/configure.sh "$dir" --check
./build.sh --test --unsigned
TINY_READER_KEYSTORE=$(base64 < "$dir/tiny-reader.p12")
TINY_READER_PASSWORD=$(tr -d '\r' < "$dir/password.txt")
export TINY_READER_KEYSTORE TINY_READER_PASSWORD
release/sign.sh
