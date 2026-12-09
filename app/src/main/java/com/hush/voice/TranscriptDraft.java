package com.hush.voice;

import android.content.Context;

/** Durable completed transcription. Resolve or discard once; repeated calls do nothing. */
public final class TranscriptDraft {
  public final String receivedText;
  private final Context context;
  private final String id;

  TranscriptDraft(Context context, String id, String text) {
    this.context = context.getApplicationContext();
    this.id = id;
    receivedText = text;
    NoteStore.liveDrafts.add(id);
  }

  /**
   * Saves received and final text atomically. Returns -1 if already resolved or discarded. Failure
   * leaves the draft and its audio recoverable. This never pastes or copies text.
   */
  public long resolve(String finalText) {
    synchronized (NoteStore.STORAGE_LOCK) {
      try (NoteStore store = new NoteStore(context)) {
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

  void copyIfEnabled() {
    if (Prefs.autoCopy(context)) Prefs.copy(context, receivedText);
  }

  // Compatibility policy for the current recorder and explicit recording retries.
  long resolveImmediately() {
    long noteId = resolve(receivedText);
    if (noteId > 0) copyIfEnabled();
    return noteId;
  }
}
