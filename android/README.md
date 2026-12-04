# GoCasa Display on Android

The APK build of the Display app. Download `gocasa-display-<version>.apk` from [GitHub Releases](https://github.com/DeRusto/gocasa-android/releases/latest), install it, and follow First-run setup. Building it yourself is in the [main README](../README.md).

## Member display on an Echo Show

A Member display runs on an Echo Show 5 or Echo Show 8 (1st gen) with LineageOS 18.1. What was checked on real hardware, and what wasn't yet, is in [Member display on Echo Show hardware](../docs/hardware/echo-show-member-display.md).

### The mic-mute button turns the screen off

On these devices, LineageOS maps the mic-mute button to the power key, so pressing it turns the screen off. The app can't block this. The Member display turns the screen back on at the next Bedtime, Wake time or alarm. A double-tap on the screen wakes it as usual; a single tap does not.
