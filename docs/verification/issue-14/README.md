# Notes and Settings verification

Verified on a disposable Android 15 (API 35) emulator with synthetic notes, audio
and provider responses. No personal phone or live provider was used.

- `./gradlew assembleDebug assembleDebugAndroidTest lintDebug` passed. Each of the
  three implementation commits also passed this command independently.
- `com.hush.voice.HushTestRunner`: **61 passed, 0 failed**.
- Existing upgrade tests preserve history, pending recordings, original/final text
  and evaluation data. Existing failure/retry, retention and ZIP assertions remain.
- Notes tests cover calendar-day labels, search, final-text copying without opening
  the editor, original-text preservation, and removal of recorder/Shortcut controls.
- Failed-recording controls stay collapsed until the summary is tapped. The UI test
  expands them and verifies that deleting removes both the pending row and audio.
- The evaluation journey enters Edit through the long-press menu, corrects a
  transcript and checks that the received transcription remains intact.
- Manually scrolled to the export controls, saved an evaluation ZIP with Android's
  native Save button and inspected the actual saved file: one audio WAV, manifest
  and JSONL record; original “meet at tree” and final “meet at three”; Groq/model
  metadata; 16 kHz mono signed 16-bit PCM. No credentials or endpoint in the archive.
- Saved TXT through Android's native picker and checked the edited transcript.
- Setup retains the accessibility disclosure and enabled/connected status from #19;
  the existing system-driven accessibility test passes.

Screenshots are reduced to 450 × 1000 pixels. Notes and Settings captures use the
same synthetic fixture in system light and dark themes. Setup captures show the
consolidated shortcut help and accessibility status after scrolling.

| Screen | Light | Dark |
| --- | --- | --- |
| Notes | ![Notes light](notes-light.png) | ![Notes dark](notes-dark.png) |
| Settings | ![Settings light](settings-light.png) | ![Settings dark](settings-dark.png) |
| Setup in Settings | ![Setup light](setup-light.png) | ![Setup dark](setup-dark.png) |

The overlay pill and assistant handoff are separate work in #10. The existing
`RecordingPanel` remains because the assistant session still uses it on this base.
Countdown and floating-button behavior belong to their respective pill work items.
Real-device entry-point acceptance should follow that integration.

## Review follow-up

- Required debug build, instrumentation APK build and lint pass after review fixes.
- Disposable API 35 runtime suite: **63 passed, 0 failed**; dark screenshot journey:
  **1 passed, 0 failed**. Refreshed Notes and Settings screenshots above.
- Regression coverage verifies a legacy enabled clipboard preference leaves existing
  clipboard text untouched, recording/uploading rows are excluded, recovery expansion
  survives rendering and saved state, deletion requires confirmation, and note rows
  expose named Copy/Edit/Share/Delete accessibility actions.
- ACTION_ASSIST retains its manifest filter and currently opens Settings, including
  microphone-denial guidance. Overlay routing follows the separate PR #20 integration.
