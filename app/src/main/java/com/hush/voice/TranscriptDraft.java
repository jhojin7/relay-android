package com.hush.voice;

import android.content.Context;

/** Durable completed transcription. Resolve or discard once; repeated calls do nothing. */
public final class TranscriptDraft {
  public final String receivedText;
  private final Context context;
  private final String id;
  private String editedText;

  TranscriptDraft(Context context, String id, String text) {
    this(context, id, text, text);
  }

  TranscriptDraft(Context context, String id, String text, String finalText) {
    this.context = context.getApplicationContext();
    editedText = finalText;
    this.id = id;
    receivedText = text;
    NoteStore.liveDrafts.add(id);
  }

  String finalText() {
    return editedText == null || editedText.trim().isEmpty() ? receivedText : editedText;
  }

  /** Keep corrections durable separately from the immutable received transcription. */
  void edit(String text) {
    if (text == null || text.trim().isEmpty()) text = receivedText;
    synchronized (NoteStore.STORAGE_LOCK) {
      try (NoteStore store = new NoteStore(context)) {
        store.editDraft(id, text);
        editedText = text;
      }
    }
  }

  /**
   * Saves received and final text atomically. Returns -1 if already resolved or discarded. Failure
   * leaves the draft and its audio recoverable. This never pastes or copies text.
   */
  public long resolve(String finalText) {
    if (finalText == null || finalText.trim().isEmpty())
      throw new IllegalArgumentException("Text is empty");
    synchronized (NoteStore.STORAGE_LOCK) {
      try (NoteStore store = new NoteStore(context)) {
        // Separate durable write: a failed final transaction must recover the correction.
        store.editDraft(id, finalText);
        editedText = finalText;
        long noteId = store.resolveDraft(id, finalText, false);
        if (noteId > 0) CloudJobs.changed(context);
        return noteId;
      } finally {
        NoteStore.liveDrafts.remove(id);
      }
    }
  }

  /** Writes no note and removes any associated audio, including evaluation recordings. */
  public void discard() {
    synchronized (NoteStore.STORAGE_LOCK) {
      try (NoteStore store = new NoteStore(context)) {
        store.resolveDraft(id, null, true);
        CloudJobs.changed(context);
      } finally {
        NoteStore.liveDrafts.remove(id);
      }
    }
  }
}
