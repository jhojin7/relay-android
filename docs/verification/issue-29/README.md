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

`./gradlew assembleDebug assembleDebugAndroidTest lintDebug` passed.
The final full runtime attempt passed **117 tests and failed 1**. All four new
recording-control tests passed. The remaining failure was
`testReadyTouchPauseSwipeAndStopSaveWithoutCopy`, timing out while waiting for
the foreign fixture's keyboard before recording began. This PR remains a draft
because the full suite has not produced a clean run. The remaining test also
failed in an isolated rerun.

Earlier full runs exposed intermittent existing editor/floating-button test failures.
The paste fixture now requests its keyboard and selection after window focus,
and the drag test measures the settled position before testing restoration.
The final suite uses software rendering and disabled animations on the disposable
emulator after a host-rendered attempt aborted with graphics-buffer errors.

Screenshots are reduced to 450 × 1000 pixels and show the Recording state in
system light and dark themes. The waveform contains injected synthetic input
levels; it is shown during capture.

| Light | Dark |
| --- | --- |
| ![Recording pill in light theme](recording-light.png) | ![Recording pill in dark theme](recording-dark.png) |
