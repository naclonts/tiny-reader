#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
curl --fail --silent --show-error --location --retry 3 --max-time 60 \
  https://github.com/naclonts/tiny-reader/releases/latest/download/update.json |
  python3 release/check.py preflight "${RELEASE_TAG:?Missing release tag}"
