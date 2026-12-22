#!/usr/bin/env bash
# Public fetch without checkout credentials. Compare peeled commits for annotated tags.
set -euo pipefail
remote=https://github.com/naclonts/tiny-reader.git
git fetch --quiet --no-tags "$remote" refs/heads/main
if [[ -z ${RELEASE_TAG:-} ]]; then
    [[ $(git rev-parse HEAD) == "$(git rev-parse FETCH_HEAD)" ]]
else
    [[ $RELEASE_TAG =~ ^v[0-9]+\.[0-9]+(\.[0-9]+)?$ ]]
    git merge-base --is-ancestor HEAD FETCH_HEAD
    git fetch --quiet --no-tags "$remote" "refs/tags/$RELEASE_TAG"
    [[ $(git rev-parse HEAD) == "$(git rev-parse 'FETCH_HEAD^{commit}')" ]]
fi
