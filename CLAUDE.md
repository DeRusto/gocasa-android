## Agent skills

### Issue tracker

Issues live in GitHub Issues for DeRusto/gocasa-android, managed with the `gh` CLI. See `docs/agents/issue-tracker.md`.

### Triage labels

Default vocabulary: `needs-triage`, `needs-info`, `ready-for-agent`, `ready-for-human`, `wontfix`. See `docs/agents/triage-labels.md`.

### Domain docs

Single-context: one `GLOSSARY.md` and `docs/adr/` at the repo root. See `docs/agents/domain.md`.

For Echo Show device tests that call `lockNow`, build the temporary APK with `-Pandroid.injected.testOnly=true`, activate its device admin with `dpm set-active-admin`, then remove that admin and restore the original Home app.
