# Material You theme verification

Issue #7. API 35 disposable Pixel 6 emulator, with a purple system palette seed.
The app uses the platform's wallpaper-derived palette; purple is only the
verification fixture, not a color baked into Relay.

## Checks

- `./gradlew assembleDebug assembleDebugAndroidTest lintDebug`: passed.
- google-java-format check and `git diff --check`: passed.
- `HushTests#testDynamicPaletteFollowsContextAndKeepsReadableText`: passed.
  Covers light → dark → light contexts, resource/runtime token agreement, and
  at least 4.5:1 contrast for primary-button text and surface text.
- Focused `HushTests` runtime class: **14 passed, 0 failed**, including actual
  hold/tap controls, assistant UI, transcript preservation/recovery and palette checks.
- The optional full suite was attempted but no final result was obtained. A thread
  snapshot showed it in the existing cloud-recovery test's SQLite commit; reconnecting
  adb during diagnosis disconnected the result stream. The full suite is not claimed
  as passing. Re-run it on an idle disposable emulator before treating that broader
  coverage as verified.

The runtime suite uses controlled microphone and HTTPS fixtures, real Android
views and SQLite, and synthetic transcript text. It does not establish real
microphone quality or provider transcription accuracy.

## Screenshots

Captured after switching system mode with `cmd uimode night no/yes`.

| Screen | Light | Dark |
| --- | --- | --- |
| Notes | [Light](light-notes.png) | [Dark](dark-notes.png) |
| Settings | [Light](light-settings.png) | [Dark](dark-settings.png) |

Layouts and recording flows are unchanged. All fixed green/lime color values
were removed, including the logo, adaptive launcher icon, splash and native
control accent. A user-selected green system palette can still produce green
dynamic colors by design.

## Reproduce

Use only a disposable emulator. Build and install both debug APKs, grant
`android.permission.RECORD_AUDIO`, then run
`am instrument -w com.hush.voice.test/com.hush.voice.HushTestRunner`.
Always pass the disposable emulator's explicit serial to adb; the suite resets
app history and preferences.
