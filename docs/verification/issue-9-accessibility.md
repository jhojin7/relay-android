# Accessibility service foundation

`RelayAccessibilityService.connected()` returns the current system-bound instance, or
null. `state()` returns an immutable snapshot containing only keyboard visibility,
its screen-coordinate top edge (or -1), eligible-editor focus and Relay-field focus.
Keyboard visibility comes from input-method windows, independently of editor focus.
Password fields (including text, visible, web and numeric input-type variations) and
Relay fields are ineligible. No editor text is retained in snapshots or logged.

Call `captureTarget()` on the main thread only when the user invokes dictation. It
queries input focus across windows and refreshes the node before returning package,
window, optional view/unique IDs and selection. The service never stores this target.
View-ID reporting remains enabled so a later paste can recognize the invoked target;
the shared disclosure explains this. Optional IDs can be null; metadata alone do not
authorize a later paste. Restoration and safe insertion belong to issue #12.

Continuous updates subscribe to focus/window events, coalesce bursts for 75 ms and
notify listeners only when snapshot values change. Connection/disconnection also
notify listeners. Content and selection events do not trigger continuous queries.
Node/window handles are recycled on API 31–32.

Listeners run on the main thread; unregister them with the owning UI lifecycle.
`overlayWindowManager()` uses the default display and an accessibility overlay
window context. It is valid only for that service instance's connected lifetime.
Future overlay owners must remove their views and discard old managers on disconnect.
There is no overlay UI, recording, or paste implementation in this change.

Settings observes connection callbacks and enabled-service settings while resumed,
and refreshes on resume. It distinguishes not enabled, enabled but not connected,
and connected. The existing default-assistant status and chooser remain available;
the disclosure explains that overlay recording also needs Relay as default assistant.

## Runtime coverage

`AccessibilityTests` runs with `HushTestRunner` on a disposable API 35 emulator.
It exercises a debug-only, non-exported editor activity, keyboard show/hide, focus
and invocation-time selection capture, password rejection, own-package exclusion,
overlay manager creation, unchanged event bursts and live Settings text on enable/disable.
The in-process fixture uses a package-private filter seam after verifying the real
own-package exclusion, and restores the override in teardown. It does not certify
external custom/web editors. Disabling through Android secure settings must cause a
real system unbind; tests never call service lifecycle methods directly. A separate
node test covers all password input types with the password flag absent. UiAutomation
preserves enabled accessibility services.
The fixture is absent from the merged release manifest.

## Needs human

Check the Android Accessibility setup flow, reconnect behavior, and keyboard/window
bounds with Samsung Keyboard on the owner's phone. Later overlay microphone work
must also verify default-assistant setup and OEM background restrictions. These
checks do not require running the destructive instrumentation suite on that phone.

## Verification results

- `assembleDebug assembleDebugAndroidTest lintDebug assembleRelease`: passed.
- Disposable API 35 emulator, custom runner: 39 passed, 0 failed, including existing
  history/schema-preservation and settings/evaluation tests. Microphone permission
  was granted for the existing recording-control tests.
- Merged release manifest: accessibility service present, debug fixture absent.
