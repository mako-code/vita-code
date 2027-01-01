# Contributing to Vita Code

Bug fixes, regression tests, translations, documentation and accessibility improvements are welcome. For a new feature or a large change, open an issue first so the maintainer can discuss the scope with you. Follow the [code of conduct](CODE_OF_CONDUCT.md).

Looking to install the app? See the [Android setup guide](docs/SETUP.md). For documentation changes, keep the [README](README.md) short and put detailed steps in the relevant guide.

## Setup

Use JDK 17, Android SDK command-line tools, Python 3.11 or later and Node.js 22 or later. Set `ANDROID_HOME` to the SDK directory, or set `sdk.dir` in an untracked `local.properties`. Install the following SDK packages and accept the SDK licenses.

```sh
sdkmanager "platforms;android-37.2" "build-tools;36.0.0" "ndk;30.0.16248370" "cmake;3.22.1"
./gradlew :app:assembleDebug
```

The APK is at `app/build/outputs/apk/debug/app-debug.apk`. Android Studio can open the project root. The debug build installs alongside the release and uses separate data. Building and running the local tests does not require push configuration, a signing key or a T3 Code account.

## Tests

Run the checks for the code you changed. For example, a change to the composer usually needs these tests.

```sh
./gradlew :protocol:test :feature:composer:testDebugUnitTest
tools/github/ci.sh app
```

- `tools/github/ci.sh tools` runs the source, translation, drawing, pull request and relay tests. Use `npm test --prefix relay` for the relay alone. The Android push tests also start a loopback Node relay with a local Firebase stand-in. They need no cloud credentials.
- `tools/github/ci.sh release` builds the release variants and the benchmark APK, checks the app sizes and contents after packaging with disposable test keys, and verifies the notices. Run `python3 tools/licenses.py` after changing dependencies and review the diff.
- Every pull request runs the repository and relay tests. Documentation-only changes can skip the Android jobs. If the remaining changes are all under individual modules’ `src/test/` directories, CI runs the usual jobs for those modules, including every shard of each selected suite. App code changes, shared test fixtures, unknown paths and pushes to `main` run all the regular jobs. If the checked-out merge doesn't match the pull request, CI runs them all too.
- CI splits each of `ui`, `thread`, `composer` and `settings` into two jobs. Run `tools/github/ci.sh thread-1/2` to reproduce the first half, or `tools/github/ci.sh thread` to run both halves locally.
- `tools/github/ci.sh full` runs the full app unit suite with a longer timeout. CI runs it nightly and on manual dispatch in 12 parallel jobs. Reproduce one job with `tools/github/ci.sh full-3/12`. Tests that need a live server or a picture directory skip when these are absent.
- Each Android test job reports passes, failures and skipped test names in its GitHub Actions summary. Run `python3 -B tools/github/test_summary.py` to see the JUnit results present in your checkout. Local reports can include older runs of other modules.
- Review tests use bundled diff examples and local stand-ins for browser and device streams. Set `VITA_REVIEW_GOLDEN` to run a full local reference set. The review job builds the loopback check on Linux and macOS with a JDK and a C++ compiler. Terminal tests still need `VITA_TERMINAL_LIB`.
- `tools/github/ci.sh` picks its workers from the CPUs and memory. A computer with at least 8 CPUs and 24 GB runs four test processes, a 4-CPU, 16 GB one runs three, and smaller ones run two.
- The app suite starts a new process after every four test classes to limit retained native graphics. To compare another batch size, run `ORG_GRADLE_PROJECT_appBatch=8 tools/github/ci.sh full` and record the time and peak memory. This changes only the grouping. The same tests run.
- CI test jobs compare JUnit results with the compiled test methods, including inherited tests, and fail if one is missing. [Release builds](docs/RELEASING.md) require a recorded full run on the same Git tree.
- To time folded and expanded histories on the same machine, run `VITA_MEASURE_FOLDING=1 ./gradlew :protocol:test --tests '*TurnFoldsTest' --rerun --info`. The test checks the rows and amount of work independently of machine speed.
- Classes that only render pictures skip Android startup unless `VITA_PICTURES` points to an output folder. To draw the permission menu, create a fresh folder with `out="$(mktemp -d)"` and run `VITA_PICTURES="$out" ./gradlew :feature:composer:testDebugUnitTest --tests '*AccessDarkPictures' --rerun`. Look in `$out` for the frames. Tests that check on-screen pixels still run by default.
- To check a chat transition, run `out="$(mktemp -d)"` and `VITA_PICTURES="$out" ./gradlew :app:testDebugUnitTest --tests '*TurnEndsBelowTest' --rerun`. Open `$out/ends-fast-8.png` and inspect the frames just after the steps collapse. Compare the [old fade](docs/images/turn-end-fade.webp) with the [clean transition](docs/images/turn-end-clean.webp). The final frame alone would miss the extra text under the reply.
- `tools/readme/generate.sh` redraws the [README pictures](docs/images/) with Robolectric and invented data. Install FFmpeg with the `libwebp_anim` encoder for the Prompt Polish clip. Run the script from a clean checkout and check both themes and the still image for reduced motion.

To capture the moving Home wave, a checkout test result and the long-press gesture at 30 fps, run the following from the project root. Each output folder contains numbered PNG frames. The chat and project use the local test server.

```sh
export VITA_PICTURES="$(mktemp -d)"
./gradlew :app:testDebugUnitTest --tests '*VitaHomePictures' --rerun \
  :feature:composer:testDebugUnitTest --tests '*VitaPolishPictures' --rerun
printf '%s\n' "$VITA_PICTURES"
unset VITA_PICTURES
```

See the [architecture](docs/ARCHITECTURE.md) for module boundaries and the [design guide](docs/DESIGN.md) for shared components. Keep strings in resources. Use the test server in `testing/` for reproducible examples. Never include a pairing link, private address, real conversation, signing material or a screenshot from a personal device.

## Updating the fonts

Use the original TTF from the project linked in [the notices](tools/licenses.json). In a temporary Python environment with `fonttools==4.69.1`, run `python3 tools/prepare-font.py /path/to/original.ttf geist`. Choose `geist`, `geist_mono` or `meslo_nerd` to match the source. This omits the PostScript glyph names and checks that every other table is byte-identical apart from the file checksum. Update the source digest in the script and the notices when changing versions. Normal builds use the prepared Geist files directly and pack the prepared Meslo file losslessly for on-demand loading.

## Measuring frame timing

Use a test phone with the English phone layout, the default destinations and the release installed. Pair a disposable server, add enough conversations to scroll and keep a long, finished conversation titled `A long investigation` near the top. A replay server can use the `bench-heavy` model for that one. Let the server finish before measuring. If a device inspection session is using UI Automator, close that session first.

```sh
./gradlew :benchmark:assembleRelease
adb install --no-incremental -r benchmark/build/outputs/apk/release/benchmark-release.apk
adb shell am instrument -w -e class dev.mako.vita.code.benchmark.FrameTiming \
  dev.mako.vita.code.benchmark/androidx.test.runner.AndroidJUnitRunner
```

The benchmark runs four warm iterations each for scrolling Home, scrolling a conversation, opening and closing a thread, and switching destinations. To choose another fixture, pass the exact title as the `threadTitle` instrumentation argument. Save the JSON and Perfetto traces that the runner lists. Confirm the active display rate during each run and compare the same content, compilation mode and device state. Emulator runs are useful for checking the scenarios. Only report 120 Hz results measured on a display running at 120 Hz.

For a longer conversation run, replace the class argument with `-e class 'dev.mako.vita.code.benchmark.FrameTiming#scrollConversation'` and add `-e runs 1 -e scrolls 48 -e swipeSteps 60 -e pauseMs 90`. Each gesture reverses the previous one. The default is six faster swipes of 12 steps with 700 ms between swipes. Keep the two workloads separate. Use the measure block in the trace for elapsed time, since the input rate varies by device.

To measure drags at a specified input rate, add `-e touchHz 120` (30–240 Hz). This paces motion events independently of UI Automator’s default swipe speed. With 60 steps at 120 Hz, each drag lasts about half a second. Check the actual `dispatchInputEvent` timestamps in Perfetto and report them alongside presentation intervals. An input rate alone cannot establish the display rate.

Report the frame count and positive overruns, including the longest consecutive run. Check presentation intervals in the trace alongside CPU percentiles. Android can pipeline multiple frames, so its rendering deadline can be longer than a display interval.

Install both APKs under comparison with `adb install --no-incremental -r` and the
appropriate APK path. A nearby .idsig file can otherwise cause adb to choose a
different delivery mode for one build. Keep the AndroidX benchmark JSON from each run. Compare two builds with
`python3 tools/check_frames.py baseline.json candidate.json`. Use the same physical phone,
OS build, display mode, compilation mode, thread, scroll parameters and iteration count.
Expand Settled on Home if recent threads fit on one screen. Keep the device viewer
disconnected during the run because Android allows only one automation service.

To keep benchmark data separate from an installed release, build `:app:assembleTrial`,
pair the trial with the test server, and add `-e vitaVariant trial` to the runner.
Use the trial package in the process filter in `tools/display_frames.sql`.
Add `-e vitaMemory true` to measure peak memory. Collect energy separately on a
phone with power rails using `-e vitaEnergy true` and a long scroll run. AndroidX
needs multiple samples per rail, which short traces can lack. Energy includes
the whole device. Compare the same gesture duration, brightness and charging state.

To measure first use, install the new trial APK over an existing paired trial with
`adb install --no-incremental -r app/build/outputs/apk/trial/app-trial.apk`. Leave it closed
until the benchmark starts. Use the same on-screen thread and display mode for each run.

```sh
adb shell am instrument -w -e class 'dev.mako.vita.code.benchmark.FrameTiming#firstUse' \
  -e vitaVariant trial -e vitaCompilation installed -e vitaStart update -e runs 1 \
  -e threadTitle "'A long investigation'" -e vitaMemory true \
  dev.mako.vita.code.benchmark/androidx.test.runner.AndroidJUnitRunner
```

Repeat the installation for each first-use sample. `update` requires one run with `installed`.
It stops the trial process without resetting compilation or clearing shader and kernel
caches. AndroidX's `cold` preset clears both caches. Compare `cold` with `warm` under a
fixed `vitaCompilation` mode of `none`, `profile` or `full` to separate startup from
compilation. The trace marks the
tap through the appearance of the thread header and scrollable content as `vitaOpenThread`,
then records `vitaFirstScroll` separately. Report `vitaDrag` intervals separately from
pauses and the initial wait. The combined first-use measurement includes returning to
Home for the next sample. Use the individual trace sections to isolate each action.

Use `-e vitaStart reopen` to open a conversation, return to Home and measure a second
open in the same activity. The first visit is outside the trace. To measure an open
after Home has settled, add `-e vitaHomeDelayMs 1500`. Use the same
delay on both builds. A saved position can put different rows on screen each run. To
start at the latest reply, pass `-e vitaResetLatest true` and discard the first sample
that sets the position. The jump back happens after the measured drags. For long
threads also check the first 700 ms from the tap in Perfetto. The header can appear
before the last visible row is ready.

The check requires all four workloads and at least two iterations of 100 frames each.
Use `--only scrollConversation` for a diagnostic comparison. Investigate a CPU p95 increase
above 10% plus 0.5 ms, a missed deadline rate increase above two percentage points,
or a run of consecutive misses more than three frames longer. Passing this comparison
does not establish a sustained refresh rate. Check the Perfetto presentation intervals separately with
`trace_processor_shell -q tools/display_frames.sql capture.perfetto-trace`.
Use a trace containing Android FrameTimeline data. The query matches the activity
surface to actual display frames and excludes independent decorative surfaces.
It limits the result to the benchmark’s `measureBlock` slices when present. Setup
and gaps between iterations are excluded. Unmarked traces use the full capture.
Zero intervals or unmatched frames indicate insufficient trace coverage. Gaps
include deliberate pauses between gestures. Inspect the trace before treating a
long gap as a stall.

## Pull requests

1. Branch from `main`. Use a short name such as `fix/offline-search` or `docs/setup`.
2. Keep the change focused. Include a regression test for a bug and pictures with invented data for a visible change.
3. Open a pull request against `main`. Explain what changed, select the kinds of change and list what you tested. Link the issue if there is one.
4. Address review comments and update your branch if needed. The maintainer squash-merges after CI passes and conversations are resolved.

For vulnerabilities, use [private reporting](SECURITY.md). For help with the app, [ask a question](https://github.com/mako-code/vita-code/issues/new?template=question.yml).
