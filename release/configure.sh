#!/usr/bin/env bash
set +x
set -euo pipefail
dir=${1:?Specify your private backup directory}
repo=naclonts/tiny-reader
test -s "$dir/tiny-reader.p12" && test -s "$dir/password.txt" || exit 1
password=$(tr -d '\r' < "$dir/password.txt")
[[ "$password" != *$'\n'* ]] || exit 1
keystore=$(base64 < "$dir/tiny-reader.p12" | tr -d '\r\n')
TINY_READER_PASSWORD="$password" TINY_READER_KEYSTORE="$keystore" \
  "$(dirname "$0")/sign.sh" --check
case ${2:---check} in
  --check) exit 0 ;;
  --apply) ;;
  *) echo 'Use --check or --apply' >&2; exit 2 ;;
esac
printf '%s' "$keystore" | gh secret set TINY_READER_KEYSTORE --repo "$repo" --env android-signing
printf '%s' "$password" | gh secret set TINY_READER_PASSWORD --repo "$repo" --env android-signing
