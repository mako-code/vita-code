#!/bin/sh
# Draw the app with Robolectric. A fresh output directory prevents stale pictures.
set -eu
cd "$(dirname "$0")/../.."
mkdir -p build docs/images
VITA_PICTURES=$(mktemp -d "$PWD/build/readme.XXXXXX")
export VITA_PICTURES
trap 'rm -rf "$VITA_PICTURES"' EXIT
./gradlew :app:testDebugUnitTest --tests dev.mako.vita.code.ReadmePictures --rerun \
    :feature:composer:testDebugUnitTest --tests dev.mako.vita.code.composer.VitaPolishPictures --rerun

# The real composer records at 30 fps. Use its settled state for reduced motion.
ffmpeg -v error -nostdin -framerate 30 -i "$VITA_PICTURES/polish/%04d.png" \
    -vf "fps=20,crop=iw:480:0:ih-480,scale=840:-2:flags=lanczos" -c:v libwebp_anim -q:v 90 -loop 0 "$VITA_PICTURES/polish.webp"
ffmpeg -v error -nostdin -i "$VITA_PICTURES/polish/0180.png" -vf "crop=iw:480:0:ih-480,scale=840:-2:flags=lanczos" -frames:v 1 -update 1 "$VITA_PICTURES/polish.png"
for name in header-light.png header-dark.png phones.png phones-small.png setup.png polish.webp polish.png; do
    cp "$VITA_PICTURES/$name" docs/images/
done
