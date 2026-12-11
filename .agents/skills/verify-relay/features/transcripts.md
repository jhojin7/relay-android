# Transcript history

## Sub-features

- Saved notes persist across an in-place update, including legacy Hush data.
- Notes supports literal search, editing, copy/share, TXT export and deletion.
- Interrupted Android dictation has a recoverable draft.

## How to get to it (user POV)

Notes → search, or long-press a note → edit, then Save, Copy, Share or Delete
in one sheet. A short tap copies. Settings → Storage → Export notes exports all
notes as TXT.

## Driving it with control.py

`test` verifies v1/v2 additive migrations, drafts and literal search/edit/delete.
The evaluation UI test edits a synthetic transcript through the real editor.
`launch`, `click Notes`, `ui` locates the resulting note; long-press it and
inspect the saved correction. For TXT export drive Settings → Storage → Export
notes, use the native Save dialog and reopen the output; assert timestamp,
language and current text.
Capture editor and note-list screenshots and confirm DB preservation alongside UI.

## Gotchas

- Package `com.hush.voice`, database `hush.db`, assistant components and release
  signing identity must stay compatible. Debug signing cannot replace a signed
  release directly. Do not uninstall the user's app to work around this.
- Only evaluation-enabled cloud notes preserve the original text separately.
- TXT export contains current transcripts; paired originals belong to ZIP export.
- Delete confirmation removes saved evaluation data too; exported copies remain.
