# Note Sheet Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A long press on a note opens one app-styled bottom sheet (edit, Copy, Share, Delete, Save), replacing the menu-then-dialog flow, and the user-visible wording uses "note" consistently.

**Architecture:** A new `NoteSheet` class (a platform `Dialog`) owns the sheet's layout, Save enablement and the discard confirmation. `MainActivity` builds it from the long press, supplies the callbacks, and tracks it with its other owned dialogs. The naming change edits string literals in place.

**Tech Stack:** Native Java, Android SDK only. Tests use the custom `HushTestRunner`; there is no JUnit or Espresso.

**Spec:** `docs/superpowers/specs/2026-12-12-note-sheet-design.md` · Issue #27

## Global Constraints

- Native Java with no third-party runtime libraries. Format with google-java-format.
- Keep `com.hush.voice`, `hush.db`, the `Hush*` class names, intent action strings, and Keystore aliases unchanged.
- No SQLite schema change.
- Functional wording only.
- A short tap on a note card still copies it.
- No autosave: edits are saved only with **Save**.
- Build gate: `./gradlew assembleDebug assembleDebugAndroidTest lintDebug`.
- Run instrumentation only on a disposable emulator, never a personal phone: `adb -s <emulator> shell am instrument -w -e class com.hush.voice.<Class>[#method] com.hush.voice.test/com.hush.voice.HushTestRunner`.
- Never commit device names, serials, or user-specific paths.

## Review Focus

1. **Activity recreated while the sheet is open** (rotation, dark-mode switch): no leaked-window crash, and the sheet is dismissed with the other owned dialogs. Covered by `testRecreateWhileSheetOpenDoesNotLeak` (Task 1).
2. **A note list refresh arrives while editing** (a `NOTES_CHANGED` broadcast from a finishing cloud job): the sheet stays open and the user's typed text is kept. Covered by `testListRefreshKeepsSheetEdits` (Task 1).
3. **The delete confirmation is cancelled** with "Keep": the sheet stays open with its edits intact. Covered by `testCancelledDeleteKeepsSheet` (Task 1).
4. **A long note with the keyboard open:** the text scrolls and the action row stays above the keyboard. Covered by a screenshot check in Task 1, Step 6.
5. **A whitespace-only change** counts as no change: Save stays disabled and back closes without asking. Covered by `testSaveDisabledUntilTextChanges` and `testBackWithoutChangesClosesImmediately` (Task 1).

---

### Task 1: NoteSheet replaces the long-press menu and the edit dialog

**Files:**
- Create: `app/src/main/java/com/hush/voice/NoteSheet.java`
- Modify: `app/src/main/java/com/hush/voice/MainActivity.java`
  - `:23`, `ownedDialogs`, which becomes `List<Dialog>`
  - `:341-353`, the long-press handler
  - `:375-379`, the accessibility Edit action
  - `:408`, `showOwnedDialog`
  - `:414-429`, `deleteNote`
  - `:944-1010`, `note()`, which is replaced
  - `:1146`
- Create: `app/src/androidTest/java/com/hush/voice/NoteSheetTests.java`
- Modify: `app/src/androidTest/java/com/hush/voice/HushTestRunner.java:22-28`, to register `NoteSheetTests.class`
- Modify: `app/src/androidTest/java/com/hush/voice/EvaluationUiTests.java:442-455`, for the new flow
- Modify: `.agents/skills/verify-relay/features/transcripts.md:11`, `.agents/skills/verify-relay/features/evaluation.md:15`

**Interfaces:**
- Produces:
  ```java
  final class NoteSheet extends android.app.Dialog {
    interface Actions {
      void save(String text);   // persist trimmed text; caller re-renders
      void share(String text);
      void delete();            // caller shows the existing confirmation
    }
    NoteSheet(Context context, NoteStore.Note note, String metadata, Actions actions);
    boolean hasChanges();       // trimmed editor text != note.text
  }
  ```
- `MainActivity.deleteNote(NoteStore.Note n, Runnable deleted)`: `deleted` runs after `store.delete` and `render()`. The old single-argument call sites pass `null`.
- `MainActivity.showOwnedDialog(Dialog dialog)` now accepts any `Dialog`.

- [ ] **Step 1: Write the failing tests in `NoteSheetTests`**

  Mirror the shape of `EvaluationUiTests`:
  - The constructor takes an `Instrumentation`, plus a `CloudTests cloud` helper.
  - `setUp()` calls `cloud.setUp()` and seeds `store.save("Meet at three.", "en-US", 4)`.
  - `tearDown()` calls `cloud.tearDown()`.
  - Copy `node(String)` from `EvaluationUiTests:47`.
  - Add `openSheet()`: start `MainActivity`, then on the main thread `((View) find(decor, "Meet at three.").getParent()).performLongClick()`, then wait for `node("Edit note") != null`.

  Set editor text with `ACTION_SET_TEXT` on `node("Edit note")`. Press back with `getUiAutomation().performGlobalAction(GLOBAL_ACTION_BACK)`.

  | Test | Assertions |
  |---|---|
  | `testLongPressOpensSheetDirectly` | After the long press: `node("Edit note") != null`, `node("Save") != null`, `node("Copy")`, `node("Share")` and `node("Delete")` are non-null, `node("Export") == null`, `node("Edit") == null` (no menu) |
  | `testShortTapStillCopies` | `performClick()` on the card. The clipboard primary clip text equals `"Meet at three."`, and `node("Edit note") == null` |
  | `testSaveDisabledUntilTextChanges` | Initially `!node("Save").isEnabled()`. Set `"Meet at three.  "` and it is still disabled. Set `""` and it is still disabled. Set `"Meet at four."` and it is enabled |
  | `testSavePersistsEdit` | Set `"Meet at four."` and click Save. Await `store.list("").get(0).text.equals("Meet at four.")`, then `node("Edit note") == null` |
  | `testBackWithChangesAsksBeforeDiscarding` | Set `"Meet at four."` and press back. Await `node("Discard changes?") != null`. Click `"Keep editing"`: `node("Edit note").getText()` is `"Meet at four."`. Press back again, then click `"Discard"`: `node("Edit note") == null`, and the stored text is still `"Meet at three."` |
  | `testBackWithoutChangesClosesImmediately` | Open the sheet and press back. `node("Edit note") == null` and `node("Discard changes?") == null` |
  | `testDeleteFromSheetUsesConfirmation` | Click `"Delete"`. Await `node("Delete this note?") != null`, click `"Delete"`. Await `store.list("").isEmpty()`, then `node("Edit note") == null` |
  | `testCancelledDeleteKeepsSheet` | Set `"Meet at four."`, click `"Delete"`, then click `"Keep"`. `node("Edit note").getText()` is `"Meet at four."` and the store is unchanged |
  | `testListRefreshKeepsSheetEdits` | Set `"Meet at four."`, then send `new Intent("com.hush.voice.NOTES_CHANGED").setPackage(pkg)` with permission `"com.hush.voice.INTERNAL"`. After idle, `node("Edit note").getText()` is still `"Meet at four."` |
  | `testRecreateWhileSheetOpenDoesNotLeak` | Open the sheet, then call `activity.recreate()` on the main thread. After idle there is no crash, and `node("Edit note") == null` |

- [ ] **Step 2: Register `NoteSheetTests.class` in `HushTestRunner` and confirm the tests fail**

  Run: `./gradlew installDebug installDebugAndroidTest && adb -s <emulator> shell am instrument -w -e class com.hush.voice.NoteSheetTests com.hush.voice.test/com.hush.voice.HushTestRunner`

  Expected: FAIL. `NoteSheet` doesn't exist yet, or `node("Edit note")` is never found.

- [ ] **Step 3: Implement `NoteSheet`**

  - **Window:**
    - Gravity `BOTTOM`, layout `MATCH_PARENT × WRAP_CONTENT`, with a transparent window background.
    - The content background is a `GradientDrawable` in `Ui.surface`, with 24dp top corners and 0 bottom corners.
    - Soft input `SOFT_INPUT_ADJUST_RESIZE | SOFT_INPUT_STATE_HIDDEN`.
    - `setCanceledOnTouchOutside(true)`.
  - **Content:**
    - `Ui.text(metadata, 11, Ui.muted)`.
    - An `EditText` with content description `"Edit note"`, text size 17, `minLines 5`, `maxLines 12`, vertical scrolling, and `Ui.primary` tint.
    - A row with `Copy`, `Share` and `Delete` from `Ui.button(…, false, …)`, a weighted spacer, and `Save` from `Ui.button(…, true, …)`.
  - **Save:**
    - A `TextWatcher` sets `save.setEnabled(hasChanges() && !trimmed.isEmpty())` and alpha `1f` or `0.38f`, as in `RecordingEditor.updateAccept`.
    - Save calls `actions.save(trimmed)` and then `dismiss()`.
  - **Copy** calls `Prefs.copy(context, text)`, with the same `< 33` toast as `MainActivity:337`. **Share** calls `actions.share(text)`. **Delete** calls `actions.delete()`.
  - **Discard confirmation:**
    - Override `cancel()`, which both back and an outside tap go through.
    - If `hasChanges()`, show an `AlertDialog` titled `"Discard changes?"`, with negative `"Keep editing"` and positive `"Discard"`, where the positive button calls `super.cancel()`.
    - Otherwise call `super.cancel()`.

- [ ] **Step 4: Wire it into `MainActivity`**

  - **Long press:** build `new NoteSheet(this, n, <same "h:mm a  /  Ns" string as the card>, actions)` and pass it to `showOwnedDialog`. Its `Actions` are:
    - `save`: `store.update(n.id, t); render();`
    - `share`: `share(t)`
    - `delete`: `deleteNote(n, sheet::dismiss)`
  - The accessibility `R.id.note_edit` action opens the same sheet. Make one private `openNote(NoteStore.Note n)` used by both.
  - Delete `note()`. Change `ownedDialogs` and `showOwnedDialog` to use `Dialog`, and add the `deleteNote` `Runnable` parameter.

- [ ] **Step 5: Update the existing flow test and notes**

  - **`EvaluationUiTests:442-455`:** after the long press, wait for `node("Edit note")`. Drop the `node("Edit")` click, set text on `"Edit note"`, and click `"Save"`. Line 251's `assertNull(find(root, "Edit transcript"))` becomes `"Edit note"`.
  - **verify-relay notes:**
    - `transcripts.md:11`: "Notes → long-press a note → edit, then Save, Copy, Share or Delete in one sheet."
    - `evaluation.md:15`: "Notes → long-press → edit → Save".

- [ ] **Step 6: Run the tests and the screenshot check**

  Run: `./gradlew assembleDebug assembleDebugAndroidTest lintDebug`, then instrument `NoteSheetTests` and `EvaluationUiTests` on the emulator.

  Expected: all PASS.

  Then seed a note of about 30 lines, open the sheet, tap the editor so the keyboard opens, and take a screenshot. The Save row must be fully visible above the keyboard, and the text must scroll.

- [ ] **Step 7: Commit**

  ```bash
  git add app/src/main/java/com/hush/voice/NoteSheet.java app/src/main/java/com/hush/voice/MainActivity.java \
    app/src/androidTest/java/com/hush/voice/NoteSheetTests.java app/src/androidTest/java/com/hush/voice/HushTestRunner.java \
    app/src/androidTest/java/com/hush/voice/EvaluationUiTests.java .agents/skills/verify-relay/features/
  git commit -m "Open notes in one sheet on long-press"
  ```

### Task 2: Use "note" for saved items and remove user-visible "Hush"

**Files:**
- Modify: `app/src/main/java/com/hush/voice/MainActivity.java`, lines 251, 252, 289, 419, 511, 629, 645, 649, 653, 1017, 1026
- Modify: `app/src/main/java/com/hush/voice/CloudClient.java:118`
- Modify: `app/src/main/java/com/hush/voice/DictationEngine.java:146,270`
- Modify: `app/src/androidTest/java/com/hush/voice/CloudTests.java:1223`, and any other test asserting an old string (found in Step 1)
- Modify: `.agents/skills/verify-relay/features/transcripts.md:13`

**Interfaces:** None. This task changes string literals only.

- [ ] **Step 1: Update the test expectations first**

  Change `CloudTests:1223` to `"No notes yet"`. Grep `app/src/androidTest` for each "Now" string in the table below, and update every hit to its "New" string.

- [ ] **Step 2: Run the affected tests to confirm they fail**

  Run: `am instrument` with `-e class com.hush.voice.CloudTests`.

  Expected: FAIL on the "No notes yet" lookup.

- [ ] **Step 3: Replace the strings exactly as listed**

  Only the transcript wording changes. Leave the rest of each sentence as it is.

  | File:line | Now | New |
  |---|---|---|
  | MainActivity:251 | `Search transcripts` | `Search notes` |
  | MainActivity:252 | `Search local transcripts` | `Search local notes` |
  | MainActivity:289 | `No transcripts yet` | `No notes yet` |
  | MainActivity:419 | `deletes the local transcript` | `deletes the local note` |
  | MainActivity:511 | `Transcripts stay in` | `Notes stay in` |
  | MainActivity:629 | `Delete a transcript to delete` | `Delete a note to delete` |
  | MainActivity:645 | `Transcripts are stored` | `Notes are stored` |
  | MainActivity:649 | `to keep your transcripts.` | `to keep your notes.` |
  | MainActivity:653 | `Export transcripts` | `Export notes` |
  | MainActivity:1017 | `Share transcript` | `Share note` |
  | MainActivity:1026 | `Relay · local transcripts` | `Relay · local notes` |
  | CloudClient:118 | `retry from Transcripts.` | `retry from Notes.` |
  | DictationEngine:146 | `access in Hush` | `access in Relay` |
  | DictationEngine:270 | `when Hush reopens.` | `when Relay reopens.` |

  Leave "transcription" wording unchanged, and leave `RecordingPanel` and `RecordingEditor` unchanged. Update `transcripts.md:13` to "Settings → Storage → Export notes".

- [ ] **Step 4: Check for leftovers and run the build gate**

  Run: `grep -rnE '"[^"]*([Tt]ranscripts?\b|Hush)[^"]*"' app/src/main/java | grep -v -e Recording -e transcription -e Transcription -e 'com.hush' -e 'hush\.'`

  Expected: only database or JSON identifiers remain (`transcript_drafts`, the `"transcript"` keys in `EvaluationArchive`). No user-visible text should remain.

  Then run `./gradlew assembleDebug assembleDebugAndroidTest lintDebug` and the full `HushTestRunner` suite on the emulator.

  Expected: all PASS.

- [ ] **Step 5: Commit**

  ```bash
  git add app/src/main/java app/src/androidTest/java .agents/skills/verify-relay/features/transcripts.md
  git commit -m "Call saved items notes and drop leftover Hush wording"
  ```
