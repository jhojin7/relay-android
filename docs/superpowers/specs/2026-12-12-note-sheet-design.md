# Note sheet: one step for long-press, plus naming cleanup

Short design (small change).

## Intent

On the Notes list, a long press opens an Edit / Share / Delete menu. Choosing Edit opens a second dialog that repeats Share and Delete. The first step adds nothing, so a long press should open one screen. Both are stock Android dialogs that don't match the rest of the app, and the screens call the same saved item both a "note" and a "transcript".

## Goals

- A long press on a note opens one app-styled sheet with the note text and its actions.
- A short tap keeps copying the note, as it does now.
- User-visible wording uses one name for a saved item.

## Non-goals

- Restyling other dialogs: the delete confirmation, Settings, and microphone permission.
- Wording inside the recording pill ("Transcript appears here", "Paste transcript").
- Renaming Java classes, packages, the database, intents, or Keystore aliases.

## Approaches

1. **Drop the menu only.** A long press opens the existing edit dialog directly. This is the smallest change, but it keeps the stock dialog look and its two rows of buttons.
2. **One app-styled sheet (picked).** A long press opens a bottom sheet styled like the pill editor (`RecordingEditor`), with editable text and one row of actions. It removes the extra step and the stock look at the same time.
3. **Expand the card in place.** Dropped: long notes and the keyboard make list scrolling unreliable.

The user picked 2.

## Decided by the user

- A short tap copies the note (unchanged).
- A long press opens a single sheet; the Edit / Share / Delete menu is removed.
- Edits are saved only with an explicit **Save** button. There is no autosave.

## Design

- **Container.** A platform `android.app.Dialog` anchored to the bottom, full width. Its background is `Ui.shape(surface, 24dp)` with top corners rounded, styled with the `Ui` helpers. No new libraries.
- **Content, top to bottom:**
  - A metadata line: time · duration, muted, the same format as the list card.
  - The note text in an `EditText`, 5–12 lines, scrolling past that.
  - An action row: `Copy` · `Share` · `Delete` on the left, `Save` on the right as the primary button.
- **Save:**
  - Enabled only when the text differs from the stored note and is not blank after trimming.
  - Saving calls `store.update`, closes the sheet, and re-renders the list.
- **Copy / Share** act on the current text in the editor, as now.
- **Delete** opens the existing delete confirmation unchanged. If confirmed, the sheet closes.
- **Closing with unsaved changes** (back, tap outside): a confirmation asks "Discard changes?" with the buttons `Discard` and `Keep editing`. With no changes, the sheet closes immediately.
- **Keyboard.** It does not open automatically. A long press is often only for Share or Delete, and the keyboard opens when the user taps the text.
- **Export** is removed from the sheet. Share covers sending one note, and Settings → Export notes still exports everything.
- **Accessibility.** The list card's custom actions become Copy (click), Edit (opens the sheet), Share, and Delete. The editor's description is "Edit note".

## Naming

- **Note:** a saved item, matching the Notes tab.
- **Transcription:** the speech-to-text process and the provider. Wording such as "Transcription provider", "Transcription failed" and "Transcription URL" stays.

Changes:

| Where | Now | New |
|---|---|---|
| Search field and its description | Search transcripts / Search local transcripts | Search notes / Search local notes |
| Empty list | No transcripts yet | No notes yet |
| Share chooser title | Share transcript | Share note |
| Editor description | Edit transcript | Edit note |
| Delete confirmation body | "...deletes the local transcript..." | "...deletes the local note..." |
| Settings storage button | Export transcripts | Export notes |
| Settings storage and provider text | "Transcripts are stored / stay..." | "Notes are stored / stay..." |
| Bulk export header | Relay · local transcripts | Relay · local notes |
| `CloudClient` timeout | "retry from Transcripts" | "retry from Notes" |
| `DictationEngine` microphone error | "...access in Hush..." | "...access in Relay..." |
| `DictationEngine` recovery error | "...when Hush reopens." | "...when Relay reopens." |

## Constraints

- Follow AGENTS.md: native Java, no third-party libraries, google-java-format, and functional wording.
- No schema change.
- Run `./gradlew assembleDebug assembleDebugAndroidTest lintDebug`. Instrumentation tests run only on a disposable emulator.

## Tests

Update the tests and verification notes that use the old strings:

- `CloudTests` ("No transcripts yet").
- `EvaluationUiTests` ("Edit transcript", "Save changes" becomes "Save").
- `.agents/skills/verify-relay/features/transcripts.md` and `evaluation.md`.

Add instrumentation coverage for each of these:

- A long press opens the sheet directly.
- Save is disabled until the text changes.
- Save persists the edit.
- Back with unsaved changes asks before discarding.

## Left to the builder

- Exact padding, sizes, and the button style within the existing `Ui` helpers.
- How the bottom-anchored dialog handles the keyboard (`SOFT_INPUT_ADJUST_RESIZE` or similar), as long as the action row stays visible above the keyboard.
