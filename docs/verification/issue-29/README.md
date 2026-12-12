# Recording pill Stop verification

Verified with synthetic speech and microphone levels on a disposable Android 15
(API 35) emulator. No personal phone or live transcription provider was used.

The Recording pill has a filled Stop icon in a separate button before ✕. Stop and
body taps use the same capture-stop path as the side-button and notification:
Transcribing, then Ready with the transcript. ✕ still discards.

Runtime coverage includes:

- A physical tap on the 48 dp Stop button, distinct from the discard target.
- Physical taps on the body's dot, waveform and timer regions.
- The body's accessibility click action. Both stop targets are labeled
  “Stop recording” and expose a click action only while recording.
- Transcribing before the synthetic final result, Ready without an automatic
  countdown, then saving exactly the expected transcript.
- A physical tap on ✕ during recording, followed by a late result: no note,
  pending recording, recoverable draft or audio remains.

The new Stop and body tests failed on the original app because those controls
were absent; the discard regression test passed before the implementation.

`./gradlew assembleDebug assembleDebugAndroidTest lintDebug` passed after merging
main. The full runtime suite passed **119 of 119** on a disposable API 35 emulator
with animations disabled. No personal phone or live provider was used.

An earlier attempt changed the paste fixture to request its keyboard after window
focus. It did not fix the screen-off tests and made the Ready swipe test fail, so
the fixture is unchanged from main. `testEditorBackSwipeScreenOffAndStopSaveWithoutPaste`
is intermittently flaky on main as well; it passed in the final run.

Screenshots are reduced to 450 × 1000 pixels and show the Recording state in
system light and dark themes. The waveform contains injected synthetic input
levels; it is shown during capture.

| Light | Dark |
| --- | --- |
| ![Recording pill in light theme](recording-light.png) | ![Recording pill in dark theme](recording-dark.png) |
