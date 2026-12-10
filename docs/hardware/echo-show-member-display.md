# Member display on Echo Show hardware

These are the hardware checks from [Spec: Member display mode](https://github.com/DeRusto/gocasa-android/issues/35), run for [#58](https://github.com/DeRusto/gocasa-android/issues/58) on 2026-12-04. They follow up the open **[HW]** points in the research for [goCasa#108](https://github.com/DeRusto/goCasa/issues/108).

**Hardware used:** one Echo Show 5 (1st gen, `checkers`) on LineageOS `18.1-20261203-UNOFFICIAL-checkers`. **No Echo Show 8 (`crown`) was available, so nothing here was checked on a Show 8.**

Raw outputs from these runs (`getprop`, `dumpsys`, `getevent`, logcat) are in the task's Herdr proof. The APK was the debug build of `main` at 2b9a102 plus this branch's tests, built with `-Pandroid.injected.testOnly=true` and made a device admin for the `lockNow()` tests.

## Results

| Check | Result on the Echo Show 5 | How |
|---|---|---|
| WebView version | `com.android.webview` **156.0.8078.47** (versionCode 807804700), the only provider | `dumpsys webviewupdate`, `dumpsys package com.android.webview` |
| `ro.build.tags` | **`test-keys`** (fingerprint `google/lineage_checkers/checkers:11/RQ3A.211001.001/2026.12.1:userdebug/test-keys`) | `getprop` |
| Platform | Android 11, `armeabi-v7a`, `ro.config.low_ram=true`, SELinux permissive | `getprop`, `getenforce` |
| Doze on a battery-less unit | **Didn't engage in any sample.** The battery service reports `AC powered: true`, `present: true`, `status: 5` (full), so `DeviceIdleController` sees `mCharging=true`. All 120 samples were `mState=ACTIVE`, including the 2 minutes the screen was off at the start of the soak. AOSP 11 enters Doze only when not charging, so with this battery report it shouldn't engage at all | `dumpsys battery`, `dumpsys deviceidle`, sampled every 30 s through the soak |
| Backlight at Night | Window brightness `0f` gives `/sys/class/leds/lcd-backlight/brightness` = **1** (of 255) on the amber Night screen. The green Wake screen runs at 255 | sysfs sampled every second during the Night device tests and the guided run |
| Flicker at step 1 | **No flicker** seen on the amber Night screen; the clock was **readable**. Banding wasn't looked for (see below) | A person looking at the device |
| Mic-mute button | It is the `gating` input device and sends **`KEY_POWER`**. Pressing it turned the screen off during the Night screen and in the day | `getevent -lp`, `getevent -lt`, guided run |
| Waking after mic-mute | Wake time turned the screen back on **0.3 s** after the minute, with the green screen and the alarm. Bedtime turned it back on with the Night screen at brightness 0 (device test, `KEYCODE_POWER`) | Guided run, `MemberNightDeviceTest` |
| Touch while the screen is off | A **double-tap** wakes it on the Show 5 (the touch panel sends `KEY_WAKEUP`). A single tap sends nothing | Person at the device during the soak, `getevent -lt` |
| Alarm loudness | At the device's alarm volume **6 of 7**, the person found the alarm **loud enough and not too loud** | A person listening |
| Sleep sound and WebView audio focus | The sleep sound kept playing while the Member display's WebView played real audible media (a tone the test injected into the stand-in page) and Chromium held persistent audio focus (`AudioFocusDelegate ... gain: GAIN` on top of the focus stack). For a clip under 5 s Chromium asks only for `GAIN_TRANSIENT_MAY_DUCK`, so the test plays a 10 s loop | `MemberSleepSoundDeviceTest` |
| Sleep-sound soak | **60 minutes** of rain, the screen off for the first 2 minutes and then on the amber Night screen at backlight 1 after a double-tap: one sleep-sound player the whole time (checked every 15 s), app memory steady at 58.4 MB PSS at the start and 59.2 MB at the end | `MemberSleepSoundDeviceTest#soak` with `-e soakMinutes 60` |

## Device test runs

All on the Echo Show 5, each class run alone with `am instrument`:

- `MemberNightDeviceTest`: 6 of 6 passed, including the new check that Bedtime turns the screen back on after the power key
- `MemberAlarmDeviceTest`: 10 of 10 passed, including the new check that the Member page shows after a tap ends a Wake time that woke the screen from the power key
- `MemberSleepSoundDeviceTest`: 5 run, 5 passed; the soak and the audioserver-restart test are skipped unless asked for, and **the audioserver restart wasn't run**. The 5 include the new real-WebView audio-focus check. In one earlier run of the class, `playsFromBedtimeToWakeTimeAndLeavesTheAlarmItsOwnStream` failed once on its check that the media volume is unchanged at Wake time. It passed in the next three runs, and the cause wasn't found (its output wasn't kept)
- `MemberPersonCheck` (new, run with `-e personCheckMinutes 4`): a guided run for a person at the device, with the amber Night screen, mic-mute, the green Wake screen and the alarm at the device's own volume, then mic-mute again. In the run recorded here the person pressed mic-mute twice in the day (two `KEY_POWER` events), and the second press turned the screen back on. The guided run's logic was tightened after review (it now credits Wake time only for a screen that was off at Wake time); that version wasn't re-run with a person, and the run recorded here had the screen off from 13:52:31 to 13:55:00 in the backlight log

## Found on hardware

No app bugs. During the guided run the person saw a black screen after tapping the alarm off. The cause was the test's stand-in page, which set no background, so it drew dark text on the WebView's black. With a white page background, the same steps show the Member page (`tapAfterAWakeFromThePowerKeyShowsTheMemberPage`). GoCasa's own pages set a background on `body` (`bg-bg` in `internal/web/input.css`), so a real Member page wasn't shown here but shouldn't be affected.

Chromium logs `RasterDecoderImpl: Context lost during MakeCurrent` each time the screen goes off. The page still draws after the screen comes back on.

## Not checked

- **Anything on an Echo Show 8** (`crown`): none was connected. Its WebView, build tags, `low_ram`, backlight floor, buttons and speaker are unchecked.
- **The full 8-hour sleep-sound soak.** Only 60 minutes ran (the person chose the shorter run).
- **Banding** under the tints wasn't separately looked for beyond "no flicker, clock readable".
- **Step 1 under the green tint** doesn't happen: the Wake screen always runs at full brightness (255), so only the amber Night screen runs at step 1.
- **A real GoCasa Member page**: every check used the tests' stand-in page.
- **Alarm loudness in numbers.** Loudness was judged by ear at volume 6 of 7, not measured.
- **The sleep sound coming back after audioserver restarts** (`comesBackAfterAudioserverRestarts`): it needs root to kill audioserver and wasn't run.
- **Doze on an unplugged unit.** These devices have no battery, so there is no unplugged state to test.
