# Issue #31 spacing verification

All captures use synthetic notes and audio on a disposable Pixel 7 API 35 emulator.
No live provider or personal phone was used. PNGs are reduced to 450 × 1000 pixels.
`before/` uses the main-branch layout at `97c1991`; `after/` uses this PR's layout.
Both use the same screenshot fixture and system light/dark themes.

The spacing set is 8dp within groups, 16dp between sections, 24dp screen padding,
and 20dp card padding. Setup is a card with aligned step content. Day headers have
more space above than below, adjacent controls have gaps, and lists have no trailing
item spacer. RecordingPill and Setup footer wording are unchanged.

## Validation

- Debug app, instrumentation APK and lint: `./gradlew assembleDebug assembleDebugAndroidTest lintDebug` passed.
- Runtime suite: **115 passed, 0 failed** with `com.hush.voice.HushTestRunner`.
- Screenshot fixture: `EvaluationUiTests#testSpacingScreenshots`, in both themes.
- Source formatting: google-java-format; `git diff --check`.
- The dedicated disposable emulator was shut down after capture.

The first suite attempt stopped in `testActualHoldControlStartsAndStopsOnRelease`
because this fresh emulator lacked microphone permission. Granting the permission
made the isolated test pass; the full suite was then rerun. Screenshot captures use
microphone permission denied and Relay unselected as assistant in both versions
to keep Setup wording comparable.
The capture helper waits for the compositor after dialog and scroll changes, and
sets touch mode before each screen to exclude keyboard-navigation focus highlights.

## Screenshots

Settings captures scroll to each named section for both provider selections.
The recorder capture shows the idle shared panel without starting microphone input.

| Screen | Before light | After light | Before dark | After dark |
| --- | --- | --- | --- | --- |
| Notes — empty | [Before](before/light-notes-empty.png) | [After](after/light-notes-empty.png) | [Before](before/dark-notes-empty.png) | [After](after/dark-notes-empty.png) |
| Notes — three notes over two days | [Before](before/light-notes.png) | [After](after/light-notes.png) | [Before](before/dark-notes.png) | [After](after/dark-notes.png) |
| Failed recording — expanded | [Before](before/light-pending.png) | [After](after/light-pending.png) | [Before](before/dark-pending.png) | [After](after/dark-pending.png) |
| NoteSheet | [Before](before/light-note-sheet.png) | [After](after/light-note-sheet.png) | [Before](before/dark-note-sheet.png) | [After](after/dark-note-sheet.png) |
| RecordingPanel — ready | [Before](before/light-recording-panel.png) | [After](after/light-recording-panel.png) | [Before](before/dark-recording-panel.png) | [After](after/dark-recording-panel.png) |
| Settings — Groq — top | [Before](before/light-settings-groq-top.png) | [After](after/light-settings-groq-top.png) | [Before](before/dark-settings-groq-top.png) | [After](after/dark-settings-groq-top.png) |
| Settings — Groq — setup | [Before](before/light-settings-groq-setup.png) | [After](after/light-settings-groq-setup.png) | [Before](before/dark-settings-groq-setup.png) | [After](after/dark-settings-groq-setup.png) |
| Settings — Groq — floating | [Before](before/light-settings-groq-floating.png) | [After](after/light-settings-groq-floating.png) | [Before](before/dark-settings-groq-floating.png) | [After](after/dark-settings-groq-floating.png) |
| Settings — Groq — accessibility | [Before](before/light-settings-groq-accessibility.png) | [After](after/light-settings-groq-accessibility.png) | [Before](before/dark-settings-groq-accessibility.png) | [After](after/dark-settings-groq-accessibility.png) |
| Settings — Groq — evaluation | [Before](before/light-settings-groq-evaluation.png) | [After](after/light-settings-groq-evaluation.png) | [Before](before/dark-settings-groq-evaluation.png) | [After](after/dark-settings-groq-evaluation.png) |
| Settings — Groq — storage | [Before](before/light-settings-groq-storage.png) | [After](after/light-settings-groq-storage.png) | [Before](before/dark-settings-groq-storage.png) | [After](after/dark-settings-groq-storage.png) |
| Settings — on-device — top | [Before](before/light-settings-device-top.png) | [After](after/light-settings-device-top.png) | [Before](before/dark-settings-device-top.png) | [After](after/dark-settings-device-top.png) |
| Settings — on-device — setup | [Before](before/light-settings-device-setup.png) | [After](after/light-settings-device-setup.png) | [Before](before/dark-settings-device-setup.png) | [After](after/dark-settings-device-setup.png) |
| Settings — on-device — floating | [Before](before/light-settings-device-floating.png) | [After](after/light-settings-device-floating.png) | [Before](before/dark-settings-device-floating.png) | [After](after/dark-settings-device-floating.png) |
| Settings — on-device — accessibility | [Before](before/light-settings-device-accessibility.png) | [After](after/light-settings-device-accessibility.png) | [Before](before/dark-settings-device-accessibility.png) | [After](after/dark-settings-device-accessibility.png) |
| Settings — on-device — evaluation | [Before](before/light-settings-device-evaluation.png) | [After](after/light-settings-device-evaluation.png) | [Before](before/dark-settings-device-evaluation.png) | [After](after/dark-settings-device-evaluation.png) |
| Settings — on-device — storage | [Before](before/light-settings-device-storage.png) | [After](after/light-settings-device-storage.png) | [Before](before/dark-settings-device-storage.png) | [After](after/dark-settings-device-storage.png) |

## Reproduce

Use only the dedicated `relay-issue-31` disposable AVD (API 35 Google APIs ARM64,
Pixel 7), started headless on port 5602 with `-no-window -no-snapshot`. Install the
debug app and instrumentation APK, then target every command with
`ANDROID_SERIAL=emulator-5602`.

Grant `android.permission.RECORD_AUDIO` to `com.hush.voice` before running the full
`com.hush.voice.test/com.hush.voice.HushTestRunner` instrumentation suite. For matching
screenshots, revoke that permission afterward, clear the assistant and voice
interaction service selections, and run only
`com.hush.voice.EvaluationUiTests#testSpacingScreenshots` with `cmd uimode night no`
and then `cmd uimode night yes`. Screenshots are written to app-private
`files/verification/spacing-*.png`. Stop only this dedicated emulator after capture.
