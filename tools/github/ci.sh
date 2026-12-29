#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."

# Four workers need a standard public runner: 4 CPUs and 16 GB. A computer with 8 CPUs and
# 24 GB gets a fifth, so four test processes can run. Smaller or unknown machines keep two.
workers=2
if pages=$(getconf _PHYS_PAGES 2>/dev/null); then
  memory=$((pages * $(getconf PAGE_SIZE)))
else
  # macOS reports bytes instead of pages.
  memory=$(sysctl -n hw.memsize 2>/dev/null) || memory=0
fi
cpus=$(getconf _NPROCESSORS_ONLN)
if ((cpus >= 4 && memory >= 14000000000)); then workers=4; fi
if ((cpus >= 8 && memory >= 24000000000)); then workers=5; fi

# Back off on a cold runner only while Maven Central keeps returning 429. Never retry a failing test.
with_maven_retry() (
  if [[ ${GITHUB_ACTIONS:-} != true ]]; then exec "$@"; fi
  local log code delay
  log=$(mktemp)
  trap 'rm -f "$log"' EXIT
  for delay in 15 60; do
    if "$@" 2>&1 | tee "$log"; then exit 0; else code=$?; fi
    if ! grep -Eq "Could not (GET|HEAD) 'https://repo\\.maven\\.apache\\.org/maven2/" "$log" ||
       ! grep -Fq 'Received status code 429 from server' "$log" ||
       grep -Eq 'There were failing tests|tests completed, [1-9][0-9]* failed| > .* FAILED$' "$log"; then
      exit "$code"
    fi
    echo "Maven Central rate limit. Retrying in $delay seconds." >&2
    sleep "$delay"
  done
  "$@"
)

gradle() {
  with_maven_retry ./gradlew "--max-workers=$workers" -I tools/github/ci.gradle -PverifyTests "$@"
}

if [[ $# != 1 ]]; then echo "Usage: $0 job" >&2; exit 2; fi
job=$1
shift
if [[ $job =~ ^(full|ui|thread|composer|settings)-([1-9][0-9]*/[1-9][0-9]*)$ ]]; then
  job=${BASH_REMATCH[1]}
  set -- "-PtestShard=${BASH_REMATCH[2]}"
fi

case "$job" in
  tools)
    python3 tools/check-design.py
    python3 -B tools/test_frames.py
    python3 -B tools/test_licenses.py
    python3 -B tools/github/test_full_suite.py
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
    with_maven_retry python3 tools/licenses.py
    git diff --exit-code -- licenses/
    ;;
  app)
    gradle -PappSmoke :app:assembleDebug :app:testDebugUnitTest
    ;;
  data) gradle -PcoreSuite=data :protocol:test :core:testDebugUnitTest ;;
  ui) gradle "$@" -PcoreSuite=ui :core:testDebugUnitTest ;;
  home) gradle :feature:home:testDebugUnitTest :feature:connect:testDebugUnitTest ;;
  thread|composer|settings) gradle "$@" ":feature:$job:testDebugUnitTest" ;;
  review)
    # This JNI entry point has no Ghostty dependency. Exercise the real socket check
    # without building the terminal emulator for the host.
    if [[ -z ${VITA_TERMINAL_LIB:-} && -z ${VITA_LOOPBACK_LIB:-} && -d ${JAVA_HOME:-}/include ]]; then
      case $(uname -s) in
        Linux) platform=linux ;;
        Darwin) platform=darwin ;;
        *) platform= ;;
      esac
      if [[ -n $platform ]]; then
        scratch=$(mktemp -d)
        trap 'rm -rf "$scratch"' EXIT
        export VITA_LOOPBACK_LIB="$scratch/loopback.so"
        c++ -std=c++17 -shared -fPIC -I"$JAVA_HOME/include" -I"$JAVA_HOME/include/$platform" \
          feature/live/src/main/cpp/loopback.cpp -o "$VITA_LOOPBACK_LIB"
      fi
    fi
    gradle :feature:review:testDebugUnitTest :feature:live:testDebugUnitTest
    ;;
  full) gradle "$@" -PfullAppTests :app:testDebugUnitTest --rerun ;;
  *) echo "Unknown CI job: $job" >&2; exit 2 ;;
esac
