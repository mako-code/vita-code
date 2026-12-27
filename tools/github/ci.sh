#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."

gradle() {
  ./gradlew --max-workers=2 -I tools/github/ci.gradle "$@"
}

if [[ $# != 1 ]]; then echo "Usage: $0 job" >&2; exit 2; fi
job=$1
shift
if [[ $job =~ ^(full|settings|composer)-([1-9][0-9]*/[1-9][0-9]*)$ ]]; then
  job=${BASH_REMATCH[1]}
  set -- "-PtestShard=${BASH_REMATCH[2]}"
fi

case "$job" in
  tools)
    python3 tools/check-design.py
    python3 -B tools/test_frames.py
    python3 tools/check-references.py
    python3 tools/check-translations.py
    python3 tools/icons/write.py --check
    python3 tools/logo/write.py --check
    node --test tools/github/test/*.test.cjs
    npm test --prefix relay
    ;;
  release)
    gradle :app:assembleRelease :benchmark:assembleRelease
    python3 tools/check-apk-size.py
    python3 tools/test-apk-size.py
    python3 tools/licenses.py
    git diff --exit-code -- licenses/
    ;;
  app)
    gradle -PappSmoke :app:assembleDebug :app:testDebugUnitTest
    ;;
  data) gradle :protocol:test :core:testDebugUnitTest --tests 'dev.mako.vita.code.data.*' ;;
  ui) gradle :core:testDebugUnitTest --tests 'dev.mako.vita.code.ui.*' ;;
  home) gradle :feature:home:testDebugUnitTest :feature:connect:testDebugUnitTest ;;
  thread) gradle :feature:thread:testDebugUnitTest ;;
  settings|composer) gradle "$@" ":feature:$job:testDebugUnitTest" ;;
  review) gradle :feature:review:testDebugUnitTest :feature:live:testDebugUnitTest ;;
  full) gradle "$@" -PfullAppTests :app:testDebugUnitTest ;;
  *) echo "Unknown CI job: $job" >&2; exit 2 ;;
esac
