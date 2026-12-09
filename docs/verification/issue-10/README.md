# Recording pill verification

Synthetic screenshots from the disposable API 35 emulator, target SDK 35:

- `recording.png`: assistant handoff to the non-focusable recording pill; test asserts its bottom clears navigation/gesture insets.
- `keyboard.png`: the same pill above the visible keyboard; test asserts its bottom is above the keyboard top.
- `transcribing.png`: waveform and recording dot hidden while awaiting transcription.

The custom instrumentation runner passed all 67 runtime tests after review follow-up.
`assembleDebug assembleDebugAndroidTest lintDebug` passed. Speech, audio and HTTPS
responses are synthetic; SQLite, clipboard, foreground-service lifecycle,
assistant handoff and overlay windows are real.

Coverage includes repeated invocation keeping one capture; invocation during
Copied starting a fresh capture; system/cloud completion saving once; explicit
discard during capture/upload and between worker completion and main-thread
handoff deleting audio; upload failure retaining retryable audio; service teardown
during upload saving the result into Notes; microphone ownership handoff closing
the pill; notification Stop and screen-off stopping capture while saving the result;
explicit capture error wording; live accessibility cursor/selection capture; and
accessibility-disconnected routing to setup. Refreshed screenshots show navigation
clearance without a keyboard and placement above the keyboard.

Samsung power-button mapping, real microphone quality, OEM background limits and
Samsung Keyboard behavior still require a human device check. No personal device
was used for runtime tests.
