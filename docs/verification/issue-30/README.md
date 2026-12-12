# Consistent icon verification

Verified on a disposable Pixel 7 Android 15 (API 35) emulator with animations
disabled. Speech, transcript text and microphone levels are synthetic. No personal
phone, live provider or real credentials were used.

`Ui.Icon` scales uniformly to its view and stays centered in rectangular bounds.
The header logo starts at the page content edge; brand spacing uses margins.
Search, empty-state and navigation icons retain their requested sizes. The
floating dictation mic retains its 24dp drawing inside its 48dp target.

The pill and editor use centered 24dp drawings in 48dp circular buttons. Existing
accessibility labels and actions are preserved. Stop retains its primary color;
discard, edit and paste use the same secondary style. Pill side padding is 8dp,
the label-to-buttons gap is 16dp, and adjacent buttons have 8dp gaps, using `Ui`
spacing constants. The notification uses an app-owned monochrome vector mic.

Validation:

- `./gradlew assembleDebug assembleDebugAndroidTest lintDebug` passed.
- Full `com.hush.voice.HushTestRunner` suite: **120 passed, 0 failed**.
- Both tests tracked as intermittent in #35 passed in the full run.
- The new bitmap-rendering regression failed against the original fixed-size
  drawing, then passed with scaling. It covers 22dp, 30dp and 32dp views and
  centering without stretching in a rectangular view, allowing pixel rounding.
- Existing Recording, Ready and Editing journeys were rerun in each theme to
  capture the screenshots below. The editor journey exercises the Edit action,
  correction, and a successful paste while preserving original and edited text.
- The paste fixture and instrumentation runner are unchanged.
- The disposable emulator was shut down after verification.

Screenshots are native-resolution captures. Notes is empty to show the search
and empty-state icons. The Editing screenshot includes the synthetic foreign
editor and keyboard used by the runtime test.

| State | Light | Dark |
| --- | --- | --- |
| Notes header | [Light](notes-light.png) | [Dark](notes-dark.png) |
| Settings | [Light](settings-light.png) | [Dark](settings-dark.png) |
| Recording | [Light](recording-light.png) | [Dark](recording-dark.png) |
| Ready | [Light](ready-light.png) | [Dark](ready-dark.png) |
| Editing | [Light](editing-light.png) | [Dark](editing-dark.png) |
