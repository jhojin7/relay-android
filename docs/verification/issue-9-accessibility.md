# Accessibility service foundation

`RelayAccessibilityService.connected()` returns the current system-bound instance, or
null. `state()` returns an immutable metadata snapshot: keyboard visibility and its
screen-coordinate top edge (or -1), plus the focused editable field's package,
window, optional view/unique IDs and selection. Keyboard visibility comes from
input-method windows, independently of editor focus. Password fields and Relay
fields are excluded. No editor text is read, retained in snapshots, or logged.
Optional IDs can be null; these metadata alone do not authorize a later paste.
Target restoration and safe insertion remain the responsibility of issue #12.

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
and selection changes, password rejection, own-package exclusion, overlay manager
creation, live Settings text on enable/disable, and the disconnected lifecycle gap.
The in-process fixture uses a package-private filter seam after verifying the real
own-package exclusion; it does not certify external custom/web editors. The
lifecycle-gap check invokes unbind explicitly, since a normal system reconnect can
be too quick to observe. UiAutomation preserves enabled accessibility services.
The fixture is absent from the merged release manifest.

## Needs human

Check the Android Accessibility setup flow, reconnect behavior, and keyboard/window
bounds with Samsung Keyboard on the owner's phone. Later overlay microphone work
must also verify default-assistant setup and OEM background restrictions. These
checks do not require running the destructive instrumentation suite on that phone.

## Verification results

- `assembleDebug assembleDebugAndroidTest lintDebug assembleRelease`: passed.
- Disposable API 35 emulator, custom runner: 38 passed, 0 failed, including existing
  history/schema-preservation and settings/evaluation tests. Microphone permission
  was granted for the existing recording-control tests.
- Merged release manifest: accessibility service present, debug fixture absent.
