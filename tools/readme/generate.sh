#!/bin/sh
# Draw the app with Robolectric. A fresh output directory prevents stale pictures.
set -eu
cd "$(dirname "$0")/../.."
mkdir -p build docs/images
VITA_PICTURES=$(mktemp -d "$PWD/build/readme.XXXXXX")
export VITA_PICTURES
trap 'rm -rf "$VITA_PICTURES"' EXIT
./gradlew :app:testDebugUnitTest --tests dev.mako.vita.code.ReadmePictures --rerun
for name in header-light header-dark phones phones-small setup; do
    cp "$VITA_PICTURES/$name.png" docs/images/
done
