# ImGui Bundle Android Demo

Standalone Android demo and instrumented test suite running [`imgui_bundle`](https://github.com/pthom/imgui_bundle) inside **Chaquopy 17.0.0** over an **OpenGL ES 3.0** `GLSurfaceView`.

## Screenshot

Python 3.14.0 on Android x86_64 Emulator (GLES3):

<img src="docs/screenshots/screenshot-py3.14.png" alt="ImGui Bundle Android Demo on Python 3.14.0 (Android x86_64 Emulator, GLES3)" width="320" />

## Prerequisites

- JDK 17+
- Android SDK with `compileSdk = 35` (`minSdk = 24`, `targetSdk = 35`) and Android NDK (required to build `imgui_bundle` Android wheels from source)
- Matching host Python (`3.13` or `3.14`) matching the selected `-PpythonVersion` (Chaquopy 17.0 requires matching major.minor `buildPython`)
- [`cibuildwheel`](https://cibuildwheel.pypa.io/) (`v4.3.5+` with Android support) to build `imgui_bundle` Android `.whl` files from source

## Setup & Local Build

1. Clone `imgui_bundle` with recursive submodules and build `arm64_v8a` and `x86_64` Android wheels from source directly into `app/wheels/`:

   ```bash
   git clone --recursive -b android-wheel https://github.com/guoxx/imgui_bundle.git _imgui_bundle
   CIBW_BUILD="cp313-*" CIBW_TEST_SKIP="*" \
     cibuildwheel --platform android --output-dir app/wheels _imgui_bundle
   ```

   Ensure `ANDROID_HOME` and `ANDROID_NDK_HOME` are configured for your local Android SDK/NDK. Replace `cp313-*` with `cp314-*` for Python 3.14 (or omit `CIBW_BUILD` to build both `3.13` and `3.14`). This outputs the flat `.whl` files directly into `app/wheels/`:
   - `app/wheels/imgui_bundle-<ver>-cp313-cp313-android_24_arm64_v8a.whl`
   - `app/wheels/imgui_bundle-<ver>-cp313-cp313-android_24_x86_64.whl`
   - (and/or `cp314` wheels when targeting Python 3.14)

2. Build the debug APK and instrumented test APK:

   ```bash
   ./gradlew assembleDebug assembleDebugAndroidTest -PpythonVersion=3.13 -PbuildPython=$(which python3.13)
   ```

3. Run instrumented tests against a connected device or emulator:

   ```bash
   ./gradlew connectedDebugAndroidTest -PpythonVersion=3.13 -PbuildPython=$(which python3.13)
   ```

## GitHub Actions CI

[`.github/workflows/android_test.yml`](.github/workflows/android_test.yml) tests a single-job-per-Python-version matrix (`3.13` and `3.14`) on `ubuntu-latest`, triggered on `push` to `main`, `pull_request`, a weekly `schedule` (`0 3 * * 1`, Mondays at 03:00 UTC), and `workflow_dispatch`:

- Accepts optional `workflow_dispatch` inputs `imgui_bundle_repo` (default: `guoxx/imgui_bundle`) and `imgui_bundle_ref` (default: `android-wheel`).
- Checks out `imgui_bundle` with recursive submodules into `_imgui_bundle/` and builds both `arm64_v8a` and `x86_64` Android wheels from source directly into `app/wheels/` via `pypa/cibuildwheel` (`CIBW_PLATFORM=android`, `CIBW_TEST_SKIP="*"`).
- Verifies both ABI wheels exist in `app/wheels/` and deletes `_imgui_bundle/` to reclaim runner disk space before starting the emulator.
- Builds `assembleDebug` and runs `connectedDebugAndroidTest` on an API 34 `x86_64` `google_apis` (`pixel_4`) emulator with `-gpu swiftshader_indirect`, printing the instrumented test summary and metrics directly to the job log.
