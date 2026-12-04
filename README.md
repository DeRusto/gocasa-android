# GoCasa Android

The Display app for [GoCasa](https://github.com/DeRusto/goCasa): it turns a LineageOS tablet or a Chromebook into a Wall display. It comes as two builds:

- **APK build** (`android/`): an Android app, sideloaded on Android devices. Its [release README](android/README.md) covers the Member display on an Echo Show, including the mic-mute button.
- **Extension build** (`extension/`): an MV3 Chrome extension, installed with Load unpacked, for Chromebooks.

Not finished yet: see [Spec: Display app v1](https://github.com/DeRusto/gocasa-android/issues/22).

## Versions

The release tag `vX.Y.Z` is the only version source; the source tree holds no version number. A local build is version `0.0.0`.

## Build the APK build locally

You need a JDK 17 to 25 and the Android SDK with platform 36. Android Studio ships both; its JDK is at `/Applications/Android Studio.app/Contents/jbr/Contents/Home` on macOS.

```sh
cd android
echo "sdk.dir=$HOME/Library/Android/sdk" > local.properties   # or set ANDROID_HOME
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew assembleDebug   # unsigned debug APK: app/build/outputs/apk/debug/app-debug.apk
./gradlew test            # unit tests
./gradlew connectedDebugAndroidTest   # device tests (Server discovery), on a running emulator or device
```

Build with `-PdisplayVersion=0.1.0` or later: GoCasa's Bridge script needs at least version `0.1.0`. On first launch the Wall Activity opens the server picker, which lists GoCasa servers found on the network (GoCasa needs `MDNS=1`) and always offers **Enter address**. Select **GoCasa Display** as the Home app in Android settings to open the Wall Activity.

Always use the Gradle wrapper (`./gradlew`), never a globally installed Gradle.

### Updates

The APK build checks `https://api.github.com/repos/DeRusto/gocasa-android/releases/latest` on launch, every 24 h and from **Check now** in Display settings, and takes the `gocasa-display-<ver>.apk` asset of a newer stable release. To try the whole update on an emulator without a release, build with `-PreleasesApi=<url>` pointing at a stand-in that answers like that endpoint (from the emulator, the host is `10.0.2.2`).

The device test for a download needs "Install unknown apps" already allowed, and Android kills the app when that changes, so set it from outside and run that test directly:

```sh
./gradlew installDebug installDebugAndroidTest
adb shell appops set io.github.derusto.gocasa.display REQUEST_INSTALL_PACKAGES allow
adb shell am instrument -w -e class io.github.derusto.gocasa.display.UpdateDeviceTest io.github.derusto.gocasa.display.test/androidx.test.runner.AndroidJUnitRunner
```

The updater is ported from VACA (Apache 2.0); its licence and notice are in `android/third_party/vaca/`.

## Install the Extension build on a Chromebook

See the [release README](extension/README.md) for Load unpacked, updates, and signing in after a reboot.

## Build the Extension build locally

The `extension/` folder is the extension itself and needs no build step:

1. Open `chrome://extensions` and switch on **Developer mode**.
2. Click **Load unpacked** and pick the `extension/` folder.

To make the zip a release ships (files at the root, no wrapping folder):

```sh
cd extension && zip -r ../gocasa-display-extension.zip . -x '.*'
```

The tests load the folder in a real Chromium with Playwright (Node 24):

```sh
cd extension-tests
npm ci
npx playwright install chromium
npm test
```

## Camera wake test vectors

Camera wake's frame-difference detector has one implementation per build (`android/app/src/main/kotlin/.../camerawake/CameraWakeDetector.kt` and `extension/camera-wake.js`). Both test suites run the same vectors, `test-vectors/camera-wake.json`, so a score means the same thing in both builds. Edit `test-vectors/generate-camera-wake.mjs`, not the JSON, then regenerate:

```sh
node test-vectors/generate-camera-wake.mjs
```

The extension tests fail if the JSON and its generator disagree.

## Pull requests

Every pull request runs `.github/workflows/pull-request.yml`: it builds both builds unsigned, runs the APK unit tests and the extension's Load unpacked test, and keeps the APK and the extension zip as workflow artifacts.
