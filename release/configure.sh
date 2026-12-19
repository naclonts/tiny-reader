#!/usr/bin/env bash
# Run with your own GitHub CLI login on a trusted machine.
set -euo pipefail
dir=${1:?Specify your private backup directory}
repo=naclonts/tiny-reader
test -s "$dir/tiny-reader.p12" && test -s "$dir/password.txt" || exit 1
actual=$(keytool -exportcert -alias tinyreader -keystore "$dir/tiny-reader.p12" \
    -storepass:file "$dir/password.txt" | openssl dgst -sha256 -r | cut -d' ' -f1)
[[ "$actual" == 7c271769beee54274eac3193c15a1f535e5891d3328ed37bdcc96d7eb03b75a7 ]] || exit 1
base64 < "$dir/tiny-reader.p12" | tr -d '\r\n' | gh secret set TINY_READER_KEYSTORE --repo "$repo"
gh secret set TINY_READER_PASSWORD --repo "$repo" < "$dir/password.txt"
