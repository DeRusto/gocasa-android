## Agent skills

### Issue tracker

Issues live in GitHub Issues for DeRusto/gocasa-android, managed with the `gh` CLI. See `docs/agents/issue-tracker.md`.

### Triage labels

Default vocabulary: `needs-triage`, `needs-info`, `ready-for-agent`, `ready-for-human`, `wontfix`. See `docs/agents/triage-labels.md`.

### Domain docs

Single-context: one `GLOSSARY.md` and `docs/adr/` at the repo root. See `docs/agents/domain.md`.

For Echo Show device tests that call `lockNow`, build the temporary APK with `-Pandroid.injected.testOnly=true`, activate its device admin with `dpm set-active-admin`, then remove that admin and restore the original Home app.

For Echo Show device tests: `export ANDROID_HOME=~/Library/Android/sdk`; run `am instrument` alone (concurrent builds or installs can break the 5-minute alarm test); afterwards `am force-stop` the app to drop leftover test alarms.

In a fresh worktree, Gradle needs `android/local.properties` with `sdk.dir=$HOME/Library/Android/sdk` (the file is gitignored).

Device tests clear the Wall preferences: on a configured Echo Show, back them up first and restore them after `am force-stop`.

Echo Show 5 touch: the digitizer reaches well into the bezel, so the corner of the lit screen is inset from the touch area's corner. Edge and corner hit zones must extend onto the lit screen far enough for a press on its visible corner.

Echo Show 5 layout: Android system bars leave about 321 dp of height in Display settings, and the End Night screen dialog adds its own insets; check both windows after layout changes.

Installing over the Echo Show's 0.1.0 build needs `adb install -r -d` (add `-t` for a testOnly build). The Member-controls device test assumes morning hours.
