# GoCasa Display on Android

The APK build of the Display app. Download `gocasa-display-<version>.apk` from [GitHub Releases](https://github.com/DeRusto/gocasa-android/releases/latest), install it, and follow First-run setup. Building it yourself is in the [main README](../README.md).

## Member display on an Echo Show

A Member display runs on an Echo Show 5 or Echo Show 8 (1st gen) with LineageOS 18.1. What was checked on real hardware, and what wasn't yet, is in [Member display on Echo Show hardware](../docs/hardware/echo-show-member-display.md).

### The mic-mute button turns the screen off

On these devices, LineageOS maps the mic-mute button to the power key, so pressing it turns the screen off. The app can't block this. The Member display turns the screen back on at the next Bedtime (unless the night light is off, when the screen stays off through the night), Wake time or alarm. A tap wakes it as usual: on the Echo Show 5 that is a double-tap, since a single tap on a dark screen does nothing.

### Echo Show with Kiosk Satellite

Kiosk Satellite can stay installed with its other features. In Kiosk Satellite, open **Settings > Home Launcher** and turn off **Act as the home screen**, then turn on GoCasa Display's **Act as the home screen** switch and choose GoCasa as Home when Android asks.
