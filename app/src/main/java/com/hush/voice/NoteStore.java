package com.hush.voice;

import android.content.*;
import android.database.Cursor;
import android.database.sqlite.*;
import java.util.*;

/** App-private transcripts; a single durable draft protects against process loss. */
public final class NoteStore extends SQLiteOpenHelper {
  private final Context context;
  static final Object STORAGE_LOCK = new Object();
  static final Set<String> liveDrafts = java.util.concurrent.ConcurrentHashMap.newKeySet();
  private static final String PROCESS = UUID.randomUUID().toString();

  public static final class Note {
    public final long id, created;
    public final String text, language, originalText;
    public final int seconds;

    Note(long i, long c, String t, String l, int s, String original) {
      id = i;
      created = c;
      text = t;
      language = l;
      seconds = s;
      originalText = original;
    }
  }

  public NoteStore(Context c) {
    super(c.getApplicationContext(), "hush.db", null, 5);
    context = c.getApplicationContext();
  }

  @Override
  public void onCreate(SQLiteDatabase db) {
    db.execSQL(
        "CREATE TABLE notes (id INTEGER PRIMARY KEY AUTOINCREMENT, created INTEGER NOT NULL, text"
            + " TEXT NOT NULL, language TEXT NOT NULL, seconds INTEGER NOT NULL, original_text"
            + " TEXT)");
    db.execSQL(
        "CREATE TABLE draft (id INTEGER PRIMARY KEY CHECK(id=1), text TEXT NOT NULL, language TEXT"
            + " NOT NULL, seconds INTEGER NOT NULL)");
    createPending(db);
    createEvaluation(db);
    createTranscriptDrafts(db);
  }

  private static void createPending(SQLiteDatabase db) {
    db.execSQL(
        "CREATE TABLE IF NOT EXISTS pending (id TEXT PRIMARY KEY, created INTEGER NOT NULL, file"
            + " TEXT NOT NULL, endpoint TEXT NOT NULL, model TEXT NOT NULL, language TEXT NOT NULL,"
            + " seconds INTEGER NOT NULL, state TEXT NOT NULL, retain INTEGER NOT NULL DEFAULT 0,"
            + " provider TEXT NOT NULL DEFAULT '')");
  }

  private static void createEvaluation(SQLiteDatabase db) {
    db.execSQL(
        "CREATE TABLE evaluation (note_id INTEGER PRIMARY KEY, file TEXT NOT NULL,"
            + " original_text TEXT NOT NULL, provider TEXT NOT NULL, model TEXT NOT NULL)");
  }

  private static void createTranscriptDrafts(SQLiteDatabase db) {
    db.execSQL(
        "CREATE TABLE transcript_drafts (id TEXT PRIMARY KEY, created INTEGER NOT NULL, text TEXT"
            + " NOT NULL, language TEXT NOT NULL, seconds INTEGER NOT NULL, pending_id TEXT UNIQUE,"
            + " owner TEXT NOT NULL, final_text TEXT)");
  }

  @Override
  public void onUpgrade(SQLiteDatabase db, int from, int to) {
    if (from < 2) createPending(db);
    if (from < 3) {
      if (from >= 2) {
        db.execSQL("ALTER TABLE pending ADD COLUMN retain INTEGER NOT NULL DEFAULT 0");
        db.execSQL("ALTER TABLE pending ADD COLUMN provider TEXT NOT NULL DEFAULT ''");
      }
      createEvaluation(db);
    }
    if (from < 4) {
      db.execSQL("ALTER TABLE notes ADD COLUMN original_text TEXT");
      createTranscriptDrafts(db);
    } else if (from < 5) {
      db.execSQL("ALTER TABLE transcript_drafts ADD COLUMN final_text TEXT");
    }
  }

  static final class Pending {
    final String id, file, endpoint, model, language, state;
    final int seconds;
    final long created;
    final boolean retain;
    final String provider;

    Pending(String i, long c, String f, String e, String m, String l, int s, String st) {
      this(i, c, f, e, m, l, s, st, false, "");
    }

    Pending(
        String i,
        long c,
        String f,
        String e,
        String m,
        String l,
        int s,
        String st,
        boolean keep,
        String source) {
      id = i;
      created = c;
      file = f;
      endpoint = e;
      model = m;
      language = l;
      seconds = s;
      state = st;
      retain = keep;
      provider = source;
    }
  }

  void addPending(Pending p) {
    ContentValues v = new ContentValues();
    v.put("id", p.id);
    v.put("created", p.created);
    v.put("file", p.file);
    v.put("endpoint", p.endpoint);
    v.put("model", p.model);
    v.put("language", p.language);
    v.put("seconds", p.seconds);
    v.put("state", p.state);
    v.put("retain", p.retain ? 1 : 0);
    v.put("provider", p.provider);
    getWritableDatabase().insertOrThrow("pending", null, v);
  }

  List<Pending> pending() {
    List<Pending> out = new ArrayList<>();
    try (Cursor c =
        getReadableDatabase()
            .rawQuery(
                "SELECT id,created,file,endpoint,model,language,seconds,state,retain,provider FROM"
                    + " pending ORDER BY created DESC",
                null)) {
      while (c.moveToNext())
        out.add(
            new Pending(
                c.getString(0),
                c.getLong(1),
                c.getString(2),
                c.getString(3),
                c.getString(4),
                c.getString(5),
                c.getInt(6),
                c.getString(7),
                c.getInt(8) != 0,
                c.getString(9)));
    }
    return out;
  }

  void pendingState(String id, String state, int seconds) {
    ContentValues v = new ContentValues();
    v.put("state", state);
    v.put("seconds", seconds);
    getWritableDatabase().update("pending", v, "id=?", new String[] {id});
  }

  void configurePending(
      String id, String endpoint, String model, String language, String provider) {
    ContentValues v = new ContentValues();
    v.put("endpoint", endpoint);
    v.put("model", model);
    v.put("language", language);
    v.put("provider", provider);
    getWritableDatabase().update("pending", v, "id=? AND state<>'draft'", new String[] {id});
  }

  void removePending(String id) {
    synchronized (STORAGE_LOCK) {
      SQLiteDatabase db = getWritableDatabase();
      db.beginTransaction();
      try {
        db.delete("transcript_drafts", "pending_id=?", new String[] {id});
        db.delete("pending", "id=?", new String[] {id});
        db.setTransactionSuccessful();
      } finally {
        db.endTransaction();
      }
    }
  }

  /** Compatibility for callers that immediately save a retried recording. */
  long completePending(Pending p, String text) {
    TranscriptDraft draft = preparePending(p, text);
    return draft == null ? -1 : draft.resolve(text);
  }

  /** Stages a completed system transcript and atomically replaces its partial snapshot. */
  public TranscriptDraft prepareDraft(String text, String language, int seconds) {
    requireText(text);
    synchronized (STORAGE_LOCK) {
      SQLiteDatabase db = getWritableDatabase();
      db.beginTransaction();
      try {
        String id = UUID.randomUUID().toString();
        insertTranscriptDraft(db, id, System.currentTimeMillis(), text, language, seconds, null);
        db.delete("draft", null, null);
        db.setTransactionSuccessful();
        return new TranscriptDraft(context, id, text);
      } finally {
        db.endTransaction();
      }
    }
  }

  TranscriptDraft pendingDraft(String pendingId) {
    try (Cursor c =
        getReadableDatabase()
            .rawQuery(
                "SELECT id,text,final_text FROM transcript_drafts WHERE pending_id=?",
                new String[] {pendingId})) {
      return c.moveToFirst()
          ? new TranscriptDraft(
              context,
              c.getString(0),
              c.getString(1),
              c.isNull(2) ? c.getString(1) : c.getString(2))
          : null;
    }
  }

  TranscriptDraft preparePending(Pending p, String text) {
    requireText(text);
    synchronized (STORAGE_LOCK) {
      SQLiteDatabase db = getWritableDatabase();
      db.beginTransaction();
      try {
        TranscriptDraft existing = pendingDraft(p.id);
        if (existing != null) return existing;
        Pending stored = findPending(p.id);
        if (stored == null) return null;
        String id = UUID.randomUUID().toString();
        insertTranscriptDraft(
            db, id, stored.created, text, stored.language, stored.seconds, stored.id);
        pendingState(stored.id, "draft", stored.seconds);
        db.setTransactionSuccessful();
        return new TranscriptDraft(context, id, text);
      } finally {
        db.endTransaction();
      }
    }
  }

  private Pending findPending(String id) {
    for (Pending p : pending()) if (p.id.equals(id)) return p;
    return null;
  }

  private static void requireText(String text) {
    if (text == null || text.trim().isEmpty()) throw new IllegalArgumentException("Text is empty");
  }

  private static void insertTranscriptDraft(
      SQLiteDatabase db,
      String id,
      long created,
      String text,
      String language,
      int seconds,
      String pendingId) {
    ContentValues v = new ContentValues();
    v.put("id", id);
    v.put("created", created);
    v.put("text", text);
    v.put("language", language);
    v.put("seconds", seconds);
    v.put("pending_id", pendingId);
    v.put("owner", PROCESS);
    db.insertOrThrow("transcript_drafts", null, v);
  }

  void editDraft(String id, String text) {
    ContentValues values = new ContentValues();
    values.put("final_text", text);
    getWritableDatabase().update("transcript_drafts", values, "id=?", new String[] {id});
  }

  // Called under STORAGE_LOCK. File removal follows the successful SQLite transaction.
  long resolveDraft(String draftId, String finalText, boolean discard) {
    if (!discard && finalText == null) throw new IllegalArgumentException("Text is null");
    SQLiteDatabase db = getWritableDatabase();
    String deleteFile = null;
    long noteId = -1;
    db.beginTransaction();
    try {
      try (Cursor c =
          db.rawQuery(
              "SELECT created,text,language,seconds,pending_id FROM transcript_drafts WHERE id=?",
              new String[] {draftId})) {
        if (!c.moveToFirst()) return -1;
        String pendingId = c.getString(4);
        Pending p = pendingId == null ? null : findPending(pendingId);
        if (!discard) {
          ContentValues v = new ContentValues();
          v.put("created", c.getLong(0));
          v.put("text", finalText.trim());
          v.put("original_text", c.getString(1));
          v.put("language", c.getString(2));
          v.put("seconds", c.getInt(3));
          noteId = db.insertOrThrow("notes", null, v);
          if (p != null && p.retain) {
            ContentValues evaluation = new ContentValues();
            evaluation.put("note_id", noteId);
            evaluation.put("file", p.file);
            evaluation.put("original_text", c.getString(1));
            evaluation.put("provider", p.provider);
            evaluation.put("model", p.model);
            db.insertOrThrow("evaluation", null, evaluation);
          }
        }
        if (p != null) {
          if (discard || !p.retain) deleteFile = p.file;
          db.delete("pending", "id=?", new String[] {p.id});
        }
        db.delete("transcript_drafts", "id=?", new String[] {draftId});
      }
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
    if (deleteFile != null) new java.io.File(CloudJobs.directory(context), deleteFile).delete();
    return noteId;
  }

  public void draft(String text, String language, int seconds) {
    if (text.trim().isEmpty()) return;
    ContentValues v = new ContentValues();
    v.put("id", 1);
    v.put("text", text);
    v.put("language", language);
    v.put("seconds", seconds);
    getWritableDatabase().insertWithOnConflict("draft", null, v, SQLiteDatabase.CONFLICT_REPLACE);
  }

  public long save(String text, String language, int seconds) {
    if (text.trim().isEmpty()) return -1;
    return prepareDraft(text, language, seconds).resolve(text);
  }

  /** Recovers interrupted text to Notes only. Live drafts in this process remain unresolved. */
  public boolean recoverDraft() {
    synchronized (STORAGE_LOCK) {
      boolean recovered = false;
      try (Cursor c =
          getReadableDatabase()
              .rawQuery("SELECT text, language, seconds FROM draft WHERE id=1", null)) {
        if (c.moveToFirst()) {
          save(c.getString(0), c.getString(1), c.getInt(2));
          recovered = true;
        }
      }
      List<TranscriptDraft> interrupted = new ArrayList<>();
      try (Cursor c =
          getReadableDatabase()
              .rawQuery("SELECT id,text,owner,final_text FROM transcript_drafts", null)) {
        while (c.moveToNext()) {
          if (!PROCESS.equals(c.getString(2)) || !liveDrafts.contains(c.getString(0)))
            interrupted.add(
                new TranscriptDraft(
                    context,
                    c.getString(0),
                    c.getString(1),
                    c.isNull(3) ? c.getString(1) : c.getString(3)));
        }
      }
      for (TranscriptDraft draft : interrupted) {
        try {
          if (draft.resolve(draft.finalText()) > 0) recovered = true;
        } catch (RuntimeException e) {
          // Keep the draft row for the next launch; one failing draft must not block the rest.
        }
      }
      return recovered;
    }
  }

  public void discardDraft() {
    getWritableDatabase().delete("draft", null, null);
  }

  public List<Note> list(String query) {
    List<Note> out = new ArrayList<>();
    String escaped = query.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    try (Cursor c =
        getReadableDatabase()
            .rawQuery(
                "SELECT id,created,text,language,seconds,original_text FROM notes WHERE text LIKE ?"
                    + " ESCAPE '\\' ORDER BY created DESC, id DESC",
                new String[] {"%" + escaped + "%"})) {
      while (c.moveToNext())
        out.add(
            new Note(
                c.getLong(0),
                c.getLong(1),
                c.getString(2),
                c.getString(3),
                c.getInt(4),
                c.getString(5)));
    }
    return out;
  }

  public void update(long id, String text) {
    ContentValues v = new ContentValues();
    v.put("text", text);
    getWritableDatabase().update("notes", v, "id=?", new String[] {"" + id});
  }

  public void delete(long id) {
    SQLiteDatabase db = getWritableDatabase();
    String file = null;
    db.beginTransaction();
    try {
      try (Cursor c =
          db.rawQuery("SELECT file FROM evaluation WHERE note_id=?", new String[] {"" + id})) {
        if (c.moveToFirst()) file = c.getString(0);
      }
      db.delete("evaluation", "note_id=?", new String[] {"" + id});
      db.delete("notes", "id=?", new String[] {"" + id});
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
    if (file != null) new java.io.File(CloudJobs.directory(context), file).delete();
  }

  Set<String> evaluationFiles() {
    Set<String> files = new HashSet<>();
    try (Cursor c = getReadableDatabase().rawQuery("SELECT file FROM evaluation", null)) {
      while (c.moveToNext()) files.add(c.getString(0));
    }
    return files;
  }

  int evaluationCount() {
    try (Cursor c = getReadableDatabase().rawQuery("SELECT count(*) FROM evaluation", null)) {
      c.moveToFirst();
      return c.getInt(0);
    }
  }
}
