# Releasing Vita Code

Releases are built and signed on the maintainer’s computer. GitHub Actions checks the build and never receives the release key.

## Prepare the version

Start from an up-to-date `main`. Set `VERSION` to the release number without a leading `v`. Increase both `versionName` and `versionCode` in [the app build](../app/build.gradle.kts). The code must exceed every previously distributed build.

```sh
git fetch origin
git switch -c "release/$VERSION" origin/main
```

Add the date and user-visible changes to [the changelog](../CHANGELOG.md). Check the notices after dependency changes. Run the tests and open a pull request.

```sh
tools/github/ci.sh tools
tools/github/ci.sh release
git add app/build.gradle.kts CHANGELOG.md
git commit -m "Prepare Vita Code $VERSION"
SUITE=$(mktemp -d)
python3 tools/github/full_suite.py run "$SUITE"
git push -u origin "release/$VERSION"
gh pr create --base main --web
```

Review the diff, resolve conversations and squash-merge on GitHub after **CI passed** succeeds. Record the full squash commit ID from the merged pull request. Never push a release commit directly to `main`.

Keep the test record with the release. A PR checks a subset of app tests. The release requires a complete run for the same Git tree, so a squash that keeps the contents can reuse the result. If the contents change, rerun the full suite in a new directory. Alternatively, download the 12 full-suite artifacts from a successful scheduled or manual CI run for that tree and extract them under `$SUITE`. Review the skipped tests in the JSON records.

## Build and sign

Set `RELEASE_COMMIT` to the reviewed commit ID. Use a clean checkout and confirm the version before building. Run the remaining commands in Bash with `set -euo pipefail` so any failed check stops the release.

```bash
set -euo pipefail
git fetch origin --tags
git switch --detach "$RELEASE_COMMIT"
git merge-base --is-ancestor HEAD origin/main
test -z "$(git status --porcelain)"
grep -F "versionName = \"$VERSION\"" app/build.gradle.kts
python3 tools/github/full_suite.py check "$SUITE"
./gradlew clean :app:assembleRelease
python3 tools/check-apk-size.py
python3 tools/test-apk-size.py
```

With no file arguments, `tools/check-apk-size.py` prepares all three Gradle APKs, signs them with two disposable test keys to account for key rotation and verifies the alignment and signatures. The temporary files and keys are deleted when the check finishes. Passing APK paths measures those files directly. Always run this second check on the final signed APKs.

The APK size check allows 2% growth per variant over the signed 0.23.1 release. Its baseline moved from 0.17.0 after comparing the contents of both 0.23.1 and the first 0.24.0 build. The new settings screens added 136,172 bytes of DEX and 129,248 bytes of Android resources, including ten translations. No native libraries or fonts were added. When reviewing future growth, compare the breakdown from the same build command for each revision and verify the sizes of the published APKs against their checksums before changing the baseline.

The Gradle release configuration uses the local debug signer for testing. **Never distribute these APKs directly.** Use the established release keystore outside the checkout. Set `KEYSTORE` to its absolute path and `KEY_ALIAS` to its alias. Set `SIGNER_SHA256` to the trusted certificate digest from a previously installed release, in lowercase hex without separators. Keep it with the offline release records. Let the signing tool prompt for passwords.

Early installs carry an older debug certificate. Each release hands over from it to the release key, or those phones reject the update. Set `OLD_KEYSTORE` and `OLD_KEY_ALIAS` to that older key and `LINEAGE` to the signing lineage file. All three are kept with the release keystore.

```bash
tools="$ANDROID_HOME/build-tools/36.0.0"
out=$(mktemp -d)
work=$(mktemp -d)
sign() {
  local source=$1 destination=$2
  python3 tools/prepare-apk.py "$tools/zipalign" "app/build/outputs/apk/release/$source" "$work/$source"
  "$tools/apksigner" sign --ks "$OLD_KEYSTORE" --ks-key-alias "$OLD_KEY_ALIAS" \
    --next-signer --ks "$KEYSTORE" --ks-key-alias "$KEY_ALIAS" \
    --lineage "$LINEAGE" --rotation-min-sdk-version 28 \
    --out "$out/$destination" "$work/$source"
  "$tools/zipalign" -P 16 -c 4 "$out/$destination"
  "$tools/apksigner" verify --verbose --print-certs "$out/$destination" |
    grep -Fx "Signer #1 certificate SHA-256 digest: $SIGNER_SHA256"
}
sign app-release.apk "Vita-Code-$VERSION.apk"
sign app-arm64-v8a-release.apk "Vita-Code-$VERSION-arm64.apk"
sign app-armeabi-v7a-release.apk "Vita-Code-$VERSION-armeabi-v7a.apk"
python3 tools/check-apk-size.py "$out"/*.apk
(cd "$out" && shasum -a 256 ./*.apk > SHA256SUMS && shasum -a 256 -c SHA256SUMS)
```

Compare each signed file with the same file of the previous release. The signing schemes and the output of `apksigner lineage --in "$file" --print-certs` must be the same.

The preparation script uses `aapt2` from the same Build Tools directory as `zipalign`. It checks that the APK requires Android 8 (API 26) or later and keeps a sparse `resources.arsc` only if it is smaller. This saves space where a locale defines just a few strings, at the cost of a binary search for those entries. The full `aapt2 dump resources` output must match the Gradle APK, including resource IDs, names, configurations and values.

The script moves existing compressed notices into padding between native libraries and runs `zipalign -P 16 -z 4` before signing. It verifies all compression methods and compares every file except `resources.arsc` byte for byte against the Gradle APK. Native libraries, DEX files and the resource table stay uncompressed for Android to map directly. Check sizes again after signing because signature overhead can put a split over budget. Distribute only the signed files from `$out`.

The optional Meslo font is packed from `core/src/main/fonts` and loaded off the main thread when selected. The packaging test checks the original bytes and rejects a duplicate TTF.

The core build packs the vendored Mermaid script into a single LZMA asset. The app streams it to the local diagram page on demand. The packaging test decompresses it independently and compares every byte with the upstream script in `core/src/main/markdown`. Keep the script out of the ordinary assets directory so it ships only once.

The app finds its updates by these names, so do not change them. It takes the `arm64` file on 64-bit ARM phones and the `armeabi-v7a` file on 32-bit ARM phones. A 32-bit phone can still use the universal APK when an older release lacks the matching split. Other architectures use the file without a suffix. The tag has to be `v` and three numbers, such as `v0.13.1`. The app skips drafts, prereleases and releases without its file. It installs a file only if the checksum from GitHub matches, the version code is higher and the signing certificate is the same.

Test an upgrade from the previous release on a compatible device. Check pairing, a message, notifications and reopening the app. Keep the matching R8 mapping file privately. Prepare plain release notes in a file outside the repository and set `NOTES` to its absolute path.

## Tag and publish

Check the commit and all assets before pushing the signed tag. Version tags cannot be changed or deleted. If a release needs a correction, use a higher version and code.

```bash
test "$(git rev-parse HEAD)" = "$RELEASE_COMMIT"
test -z "$(git status --porcelain)"
python3 tools/github/full_suite.py tag "$SUITE" "$VERSION" "$RELEASE_COMMIT"
git tag -v "v$VERSION"
git push origin "refs/tags/v$VERSION"
gh release create "v$VERSION" --verify-tag --draft --title "Vita Code $VERSION" \
  --notes-file "$NOTES" "$out"/*.apk "$out/SHA256SUMS"
gh release view "v$VERSION"
```

Review the draft and make sure only the three APKs and checksums were attached. Publish it, then download the files into an empty directory and check them again.

```bash
gh release edit "v$VERSION" --draft=false --latest
verify=$(mktemp -d)
gh release download "v$VERSION" --dir "$verify"
(cd "$verify" && shasum -a 256 -c SHA256SUMS)
cmp "$out/SHA256SUMS" "$verify/SHA256SUMS"
```
