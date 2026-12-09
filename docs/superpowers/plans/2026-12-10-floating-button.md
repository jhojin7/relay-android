# Floating Dictation Button Implementation Plan

**Goal:** Provide the keyboard-open entry point described in issue #11.
**Architecture:** Accessibility service owns a small non-focusable overlay and its lifecycle. RecordingService remains the shared invocation path; recording lifecycle updates suppress the button. Preferences store enablement and a vertical offset above the IME.
**Tech Stack:** Native Java, Android WindowManager, SharedPreferences.
**Spec:** ../specs/2026-12-09-relay-pill-design.md (Entry points, Pill states, Settings).

## Constraints
Preserve package, storage and signing identity. No third-party runtime libraries. No field contents retained or logged. Tests only on a disposable API 35 emulator.

## Review focus
- Keyboard close without a useful accessibility event: bounded refresh while visible.
- Password/Relay windows: suppress and re-check target on tap.
- Pill handoff and disconnect: immediately remove obsolete button windows.
- Rotation/keyboard size: clamp remembered offset to usable screen bounds.
- Touch outside button and vertical drag: small window, non-focusable, drag threshold.

## Task 1: Keyboard button and invocation
- [x] Add test APK editor and instrumentation assertions for visibility, passwords, own windows, tap and pill suppression; observe missing-button failure.
- [x] Add FloatingDictationButton.java and service lifecycle/polling integration; notify on recording lifecycle changes.
- [x] Verify tests pass.

## Task 2: Preferences and drag
- [x] Add assertions for setting off, drag persistence and keyboard close.
- [x] Add Material You settings switch and persisted clamped vertical offset.
- [x] Run full build and runtime suite, format Java, commit logical changes.

## Task 3: Delivery
- [x] Rebase onto origin/main, repeat checks if changed, inspect diff and open PR with human Samsung verification noted.

## Verification

Build and lint passed. Full custom instrumentation suite: 77 passed, 0 failed on a disposable API 35 emulator. Physical keyboard integration remains a human check. Geometry tests wait for IME/layout completion before physical taps and drags.
