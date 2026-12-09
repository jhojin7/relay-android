# Relay pill and paste: design

Date: 2026-12-09. Base: `origin/main` at `3864f18`, branch `relay-pill`.
Status: design for approval. Built from scratch; the earlier `codex/assistant-dictation`
work was deliberately deleted and is not a reference.

## Intent

Relay is the owner's daily dictation tool on a Galaxy S23 (Android 16 / One UI 8.5),
used in Korean and English, often mixed in one sentence. Today it opens a large green
bottom sheet and only saves/copies text. The owner wants:

- a small pill at the bottom center that appears only when invoked,
- the transcript pasted straight into the text box they were typing in,
- a short window to fix the transcript before it is pasted, because transcripts are
  sometimes slightly wrong,
- Relay usable while the Samsung Keyboard is open,
- a calmer look than the current lime-on-green ("codex slop green"),
- the Relay app itself reduced to what they actually use it for: grabbing past
  transcriptions.

## Goals

1. One pop-up pill flow: start → record → transcribe → ready (countdown) → paste,
   with ✓ / ✎ / ✕ and an edit state.
2. Two ways to start it: power-button long press (keyboard closed) and a floating
   button (keyboard open).
3. Paste into the original text field at its cursor; fall back to the clipboard.
4. Better mixed Korean/English transcription with Groq Whisper.
5. Redesigned Relay app: a notes list built for finding and copying past text, plus
   Settings.
6. New visual style that follows the phone's wallpaper colors (Material You).

## Non-goals (this round)

- A custom dictionary (planned later; see Language for how it will plug in).
- Choosing which apps show the floating button (it shows in all apps; on/off only).
- Good Lock / RegiStar or any other power-button remapping.
- Making Relay a keyboard (IME). The Samsung Keyboard stays.
- Automatic paste on Android 12/12L (API 31–32). Those devices get clipboard only.
- Dictating from inside the Relay app (the "Hold to dictate" button is removed).

## Anti-goals (failure even if it "works")

- Text pasted into the wrong field or app, pasted twice, or a message sent.
- An existing draft in the target field replaced or erased.
- Lost audio or lost text after a failed upload or a crash.
- Green. Marketing copy. A waveform outside actual capture.
- A floating button that shows over password fields or lingers after the keyboard closes.

## Constraints (from AGENTS.md and the platform)

- Native Java, no third-party runtime libraries, google-java-format. Material You colors
  come from the platform (`android.R.color.system_*`, API 31+), not a library.
- Keep `com.hush.voice`, `hush.db`, and the release signing identity. Schema changes are
  additive with a test that existing transcripts survive.
- Cloud audio stays recoverable until the transcript is committed locally, then is
  deleted. Explicit ✕ deletes it. No logging of audio, keys, headers or field contents.
- Keep Keystore key encryption, HTTPS-only, redirect refusal.
- Samsung Keyboard intercepts the power-button long press while it is open (observed on
  the owner's S23); Relay never receives it. Hence the floating button.
- Pasting into other apps requires a user-enabled accessibility service using the
  API 33+ accessibility input connection (`FLAG_INPUT_METHOD_EDITOR`, `commitText`).
- Runtime tests reset data: disposable emulator only, never the S23.

## Approaches

The main choice was where the pill lives.

- **A. Two homes, one pill.** Power button shows the pill in the assistant
  (VoiceInteractionSession) window; the floating button shows it in an accessibility
  overlay. Keeps the power button useful without accessibility, but every focus,
  keyboard and paste case must be built and tested in two different windows.
- **B. One home (chosen).** The power button only wakes Relay; the pill always lives
  in the accessibility overlay. One window, one behavior. Pasting needs accessibility
  anyway. Cost: nothing works without accessibility, and recording from an overlay over
  another app has platform rules that must be proven first.
- **Relay as a keyboard (rejected).** Cleanest paste path, but replaces the Samsung
  Keyboard, which the owner wants to keep.

The owner chose **B**. If the spike below fails on any of its three checks, fall back
to A and tell the owner.

## Design

### Entry points

- **Power button (keyboard closed):** Relay stays the default digital assistant. The
  assistant session hands off to the accessibility service and closes itself at once
  without drawing UI. If accessibility is not connected, or microphone permission is
  missing, open the Relay app on the setup section explaining what to enable.
- **Floating button (keyboard open):** shown only while the soft keyboard is visible,
  in every app, never for password fields, hidden while the pill is showing. Small and
  slightly transparent, on the right edge just above the keyboard. Draggable vertically;
  the position is remembered. Settings has an on/off switch.
- Keyboard visibility and editor focus are tracked separately; a focused field does not
  imply a visible keyboard.

### Paste target

At the moment of invocation, Relay records the focused editable field (if any) as the
paste target: enough identity to recognise the same field again (window/app, node
identity, selection). Relay's own edit box is never a target. At paste time, Relay
pastes only if the same field is back and its input connection is available, inserting
at the cursor or replacing the selection, once. If not, it copies to the clipboard and
the pill says so briefly. `commitText` gives no success result, so never retry blindly.

### Pill states

Bottom center, above the navigation bar; when a keyboard is visible, just above it.
Taps outside the pill go through to the app underneath.

1. **Recording:** red dot, live waveform, timer, ✕. Stops on silence (existing pause
   detection) or the 3-minute cap. ✕ = discard, nothing saved, audio deleted.
2. **Transcribing:** "Transcribing…", ✕ cancels and deletes audio. If upload fails, the
   pill says it failed and the audio is kept as a failed recording (see App).
3. **Ready:** transcript (one line, ellipsized), a progress bar, and ✕ ✎ ✓.
   - The bar fills over the countdown (default 1.5 s; Settings: 1, 1.5, 2, 3 s, Off).
     When full: paste (or clipboard fallback) and save.
   - ✓ = paste now. ✕ = discard entirely (no note, audio deleted). ✎ or tapping the
     text = stop the countdown and go to Editing.
   - Off = the bar is not shown; wait for ✓.
   - Swiping away saves as a note without pasting. Screen-off and notification Stop
     also save without pasting, close the pill, and stop the service.
   - Implementation deviation for #12: Ready remains non-focusable so the target
     keeps its input connection and keyboard. Back goes to the target app; it is
     not intercepted in Ready. The focusable editor in #13 will handle Back.
4. **Editing:** the pill grows into a multi-line text box (up to ~5 lines, then
   scrolls) with focus and the keyboard open. ✕ discards; ✓ pastes the edited text into
   the original field and saves. Swiping away / Back saves the text as a note without
   pasting; nothing is lost.

When nothing can be pasted (no target, target gone, Android 12), the end of the
countdown or ✓ copies to the clipboard and saves.

### Saving

A note is written once, when the pill resolves with paste, copy, or swipe-away. ✕
writes nothing. Each note keeps the transcription as received and the final (possibly
edited) text, so later dictionary work can learn from corrections. This needs an
additive schema change (e.g. a nullable original-text column on `notes`, DB version 4)
with an upgrade test. Existing recording-retention and evaluation export keep working.

Until the pill resolves, the transcript must survive process death (reuse the existing
draft/pending mechanism). Recovered text is never auto-pasted later; it lands in Notes.

### Language

- New default for cloud providers: no `language` parameter, plus a short mixed
  Korean/English `prompt` (for example `오늘 meeting에서 deadline이랑 API 얘기했어요.`)
  so Whisper keeps English words in Latin script where natural. Groq documents `prompt`
  as guiding style and spelling, limited to 224 tokens.
- A fixed language can still be chosen in Settings.
- The later dictionary will append the owner's words to this prompt; keep the prompt
  built in one place so that is easy.
- Validate on 5–10 of the owner's real recordings before calling it done.
- Android on-device/system speech provider keeps working through the same pill; the
  prompt does not apply to it.

### Relay app

- **Notes (main screen):** newest first, grouped by day, search at the top. Tap = copy
  with a short "Copied" confirmation. Long-press = Edit, Share, Delete.
- **Failed recordings:** a row at the top ("1 recording didn't upload · Retry") when any
  exist; retry/delete as today. Retried recordings are never auto-pasted.
- **Settings:** provider, key and model; language; countdown length; floating button on/off;
  setup help for default assistant, power button and accessibility (showing whether the
  service is enabled vs actually connected); export TXT; recording retention / evaluation
  export.
- Removed: "Hold to dictate", the in-app recorder, the separate Shortcut tab (folded into
  Settings), and the automatic-clipboard setting (clipboard is now the paste fallback).

### Look

Direction C: colors from the phone's Material You palette, following system light/dark.
Rounded pill shapes, no green, functional wording only. Mockups were reviewed in the
brainstorm (dark example with a purple wallpaper).

## First step: spike

Before building the rest, a throwaway test on a disposable emulator (API 35) must show:

1. The accessibility overlay can start microphone capture while another app is in the
   foreground (foreground-service and while-in-use rules on Android 14+).
2. The overlay's edit box can take focus and bring up the keyboard.
3. After ✓, the original field gets its input connection back and `commitText` inserts
   at its cursor exactly once.

Report results to the owner. Any failure → reconsider approach A.

## Left to the builder

Class structure; exact silence threshold (keep existing behavior unless it misbehaves);
animation details; how the paste target's identity is matched; schema column names;
wording of setup text; test layout. Verify with
`./gradlew assembleDebug assembleDebugAndroidTest lintDebug` and the `verify-relay` skill
on a disposable emulator; the S23 is checked manually by the owner.
