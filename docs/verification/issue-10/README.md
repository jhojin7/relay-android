# Recording pill verification

Synthetic screenshots from the disposable API 35 emulator, target SDK 35:

- `recording.png`: assistant handoff to the non-focusable recording pill.
- `keyboard.png`: the same pill above the visible keyboard; test asserts its bottom is above the keyboard top.
- `transcribing.png`: waveform and recording dot hidden while awaiting transcription.

The custom instrumentation runner passed all 62 runtime tests. After the final
button sizing change, all four recording integration tests passed again, including
the keyboard-position assertion. `assembleDebug assembleDebugAndroidTest lintDebug`
passed. Speech, audio and HTTPS responses are synthetic; SQLite, clipboard,
foreground-service lifecycle, assistant handoff and overlay windows are real.

Coverage includes repeated invocation keeping one capture, system and cloud
completion saving once, discard during capture/upload deleting audio without
saving, late results after discard, upload failure retaining retryable audio after
pill dismissal, and accessibility-disconnected routing to setup.

Samsung power-button mapping, real microphone quality, OEM background limits and
Samsung Keyboard behavior still require a human device check. No personal device
was used for runtime tests.
