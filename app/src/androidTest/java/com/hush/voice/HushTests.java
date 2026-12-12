package com.hush.voice;

import android.app.Instrumentation;
import android.content.*;
import android.os.*;
import android.speech.*;
import android.view.*;
import android.widget.TextView;
import java.util.*;

/** Runs on a real Android runtime with a controlled speech backend. */
@SuppressWarnings("deprecation")
public final class HushTests {
  private final Instrumentation instrumentation;

  HushTests(Instrumentation i) {
    instrumentation = i;
  }

  Instrumentation getInstrumentation() {
    return instrumentation;
  }

  static void assertTrue(boolean v) {
    if (!v) throw new AssertionError("Expected true");
  }

  static void assertFalse(boolean v) {
    assertTrue(!v);
  }

  static void assertEquals(Object a, Object b) {
    if (!java.util.Objects.equals(a, b)) throw new AssertionError("Expected " + a + ", got " + b);
  }

  static void assertNull(Object v) {
    if (v != null) throw new AssertionError("Expected null: " + v);
  }

  static void assertNotNull(Object v) {
    if (v == null) throw new AssertionError("Expected non-null");
  }

  private Context context;
  private Fake fake;
  private Capture capture;
  private DictationEngine engine;

  static final class Fake implements DictationEngine.Factory, DictationEngine.Backend {
    RecognitionListener listener;
    int starts, stops, destroys;
    boolean available = true;

    public boolean available(boolean local) {
      return available;
    }

    public DictationEngine.Backend create(boolean local, RecognitionListener l) {
      listener = l;
      return this;
    }

    public void start(Intent i) {
      starts++;
      listener.onReadyForSpeech(new Bundle());
    }

    public void stop() {
      stops++;
    }

    public void destroy() {
      destroys++;
    }

    void partial(String t) {
      listener.onPartialResults(bundle(t));
    }

    void result(String t) {
      listener.onResults(bundle(t));
    }

    static Bundle bundle(String t) {
      Bundle b = new Bundle();
      b.putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, new ArrayList<>(List.of(t)));
      return b;
    }
  }

  static class Capture implements DictationEngine.Listener {
    String text = "", error = "", status = "";
    int saved;
    boolean provisional;

    public void state(String s, boolean a) {
      status = s;
    }

    public void text(String t) {
      text = t;
    }

    public void level(float v) {}

    public void saved(String t, long id, boolean p) {
      text = t;
      saved++;
      provisional = p;
      assertTrue(id > 0);
    }

    public void error(String m) {
      error = m;
    }
  }

  void main(Runnable r) {
    getInstrumentation().runOnMainSync(r);
  }

  protected void setUp() throws Exception {
    context = getInstrumentation().getTargetContext();
    context.deleteDatabase("hush.db");
    Prefs.get(context).edit().clear().commit();
    context.getSharedPreferences("credentials", Context.MODE_PRIVATE).edit().clear().commit();
    fake = new Fake();
    capture = new Capture();
    main(() -> engine = new DictationEngine(context, capture, fake));
  }

  protected void tearDown() throws Exception {
    main(() -> engine.close());
    getInstrumentation().getUiAutomation().dropShellPermissionIdentity();
  }

  public void testIconsScaleToTheirViewBounds() {
    main(
        () -> {
          // Compare the painted search bounds, not just the view's requested dimensions.
          for (int size : new int[] {22, 30, 32}) {
            android.graphics.Rect normal = paintedIconBounds(24, 24);
            android.graphics.Rect scaled = paintedIconBounds(size, size);
            float expected = normal.width() * size / 24f;
            assertTrue(Math.abs(scaled.width() - expected) <= 2);
          }
          android.graphics.Rect square = paintedIconBounds(24, 24);
          android.graphics.Rect wide = paintedIconBounds(48, 24);
          // Half-pixel translations can add one antialiased pixel to the painted bounds.
          assertTrue(Math.abs(square.width() - wide.width()) <= 1);
          assertTrue(Math.abs(square.height() - wide.height()) <= 1);
          assertTrue(Math.abs(square.left + Ui.dp(context, 12) - wide.left) <= 1);
        });
  }

  private android.graphics.Rect paintedIconBounds(int width, int height) {
    int w = Ui.dp(context, width), h = Ui.dp(context, height);
    Ui.Icon icon = new Ui.Icon(context, "search", android.graphics.Color.BLACK);
    icon.layout(0, 0, w, h);
    android.graphics.Bitmap bitmap =
        android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888);
    icon.draw(new android.graphics.Canvas(bitmap));
    android.graphics.Rect bounds = new android.graphics.Rect();
    for (int y = 0; y < h; y++)
      for (int x = 0; x < w; x++)
        if (android.graphics.Color.alpha(bitmap.getPixel(x, y)) > 0)
          bounds.union(x, y, x + 1, y + 1);
    bitmap.recycle();
    return bounds;
  }

  public void testDynamicPaletteFollowsContextAndKeepsReadableText() {
    for (int mode :
        new int[] {
          android.content.res.Configuration.UI_MODE_NIGHT_NO,
          android.content.res.Configuration.UI_MODE_NIGHT_YES,
          android.content.res.Configuration.UI_MODE_NIGHT_NO
        }) {
      android.content.res.Configuration config =
          new android.content.res.Configuration(context.getResources().getConfiguration());
      config.uiMode =
          (config.uiMode & ~android.content.res.Configuration.UI_MODE_NIGHT_MASK) | mode;
      Context themed = context.createConfigurationContext(config);
      boolean dark = mode == android.content.res.Configuration.UI_MODE_NIGHT_YES;
      assertEquals(dark, Ui.isDark(themed));
      assertEquals(
          themed.getColor(
              dark ? android.R.color.system_accent1_200 : android.R.color.system_accent1_600),
          Ui.primary(themed));
      assertEquals(themed.getColor(com.hush.voice.R.color.relay_background), Ui.background(themed));
      assertEquals(themed.getColor(com.hush.voice.R.color.relay_primary), Ui.primary(themed));
      assertContrast(Ui.onPrimary(themed), Ui.primary(themed));
      for (int surface :
          new int[] {Ui.background(themed), Ui.surface(themed), Ui.surfaceVariant(themed)}) {
        assertContrast(Ui.onSurface(themed), surface);
        assertContrast(Ui.muted(themed), surface);
      }
    }
  }

  private static void assertContrast(int foreground, int background) {
    double a = luminance(foreground), b = luminance(background);
    assertTrue((Math.max(a, b) + .05) / (Math.min(a, b) + .05) >= 4.5);
  }

  private static double luminance(int color) {
    double result = 0;
    double[] weights = {.2126, .7152, .0722};
    for (int i = 0; i < 3; i++) {
      double channel = ((color >> (16 - i * 8)) & 255) / 255.0;
      result +=
          weights[i]
              * (channel <= .04045 ? channel / 12.92 : Math.pow((channel + .055) / 1.055, 2.4));
    }
    return result;
  }

  public void testWaitForFinalResultBeforeSaving() {
    main(
        () -> {
          engine.start(false);
          fake.partial("hello wor");
          engine.stop();
          assertEquals(1, fake.stops);
          assertEquals(0, capture.saved);
          fake.result("Hello world.");
          assertEquals("Hello world.", capture.text);
          assertEquals(1, capture.saved);
          assertFalse(capture.provisional);
          fake.result("late result");
          assertEquals(1, capture.saved);
        });
    try (NoteStore s = new NoteStore(context)) {
      assertEquals(1, s.list("").size());
      assertEquals("Hello world.", s.list("").get(0).text);
    }
  }

  public void testLegacyAutoCopyNeverCopiesResolvedDictation() {
    MainActivity activity =
        (MainActivity)
            instrumentation.startActivitySync(
                new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    instrumentation.waitForIdleSync();
    Prefs.get(context).edit().putBoolean("copy", true).commit();
    main(
        () -> {
          Prefs.copy(context, "Existing clipboard");
          engine.start(false);
          engine.stop();
          fake.result("New dictation");
          ClipboardManager clipboard = context.getSystemService(ClipboardManager.class);
          assertEquals(
              "Existing clipboard", clipboard.getPrimaryClip().getItemAt(0).getText().toString());
          assertEquals(1, capture.saved);
          Prefs.clearLegacyAutoCopy(context);
          assertFalse(Prefs.get(context).contains("copy"));
          activity.finish();
        });
  }

  public void testFailedRecordingEligibilityExcludesCaptureAndUpload() {
    for (String state : new String[] {"recording", "uploading", "draft", "ready", "failed"}) {
      NoteStore.Pending p =
          new NoteStore.Pending(
              "eligibility", 1L, "test.wav", Prefs.GROQ_URL, "model", "auto", 1, state);
      assertEquals(state.equals("ready") || state.equals("failed"), MainActivity.isIdleFailure(p));
    }
  }

  public void testMultipleSpeechSegments() {
    main(
        () -> {
          engine.start(false);
          fake.result("First sentence.");
        });
    SystemClock.sleep(300);
    main(
        () -> {
          assertEquals(2, fake.starts);
          fake.partial("Second sentence");
          engine.stop();
          fake.result("Second sentence.");
          assertEquals("First sentence. Second sentence.", capture.text);
          assertEquals(1, capture.saved);
        });
  }

  public void testPauseSavesAssistantSession() {
    main(
        () -> {
          engine.start(true);
          fake.result("One thought.");
          assertEquals(1, capture.saved);
          assertFalse(engine.active());
          assertEquals(1, fake.destroys);
        });
  }

  public void testDiscardRemovesRecoveryDraft() {
    main(
        () -> {
          engine.start(false);
          fake.partial("Don't keep this");
          engine.cancel();
          assertEquals(0, capture.saved);
        });
    try (NoteStore s = new NoteStore(context)) {
      assertFalse(s.recoverDraft());
      assertEquals(0, s.list("").size());
    }
  }

  public void testInterruptionKeepsPartial() {
    main(
        () -> {
          engine.start(false);
          fake.partial("A thought worth keeping");
          engine.close();
          assertTrue(capture.provisional);
          assertEquals(1, capture.saved);
        });
    try (NoteStore s = new NoteStore(context)) {
      assertEquals("A thought worth keeping", s.list("").get(0).text);
      assertFalse(s.recoverDraft());
    }
  }

  public void testFailureKeepsWords() {
    main(
        () -> {
          engine.start(false);
          fake.partial("Keep these words");
          fake.listener.onError(SpeechRecognizer.ERROR_AUDIO);
          assertEquals(1, capture.saved);
          assertTrue(capture.error.contains("saved locally"));
        });
  }

  public void testNoMatchKeepsPartialAcrossRestart() {
    main(
        () -> {
          engine.start(false);
          fake.partial("First captured words");
          fake.listener.onError(SpeechRecognizer.ERROR_NO_MATCH);
        });
    SystemClock.sleep(350);
    main(
        () -> {
          fake.partial("second phrase");
          engine.stop();
          fake.result("second phrase.");
          assertEquals("First captured words second phrase.", capture.text);
          assertTrue(capture.provisional);
        });
  }

  public void testMissingEngineIsActionable() {
    fake.available = false;
    main(
        () -> {
          engine.start(true);
          assertFalse(engine.active());
          assertEquals(0, fake.starts);
          assertTrue(capture.error.contains("On-device"));
        });
  }

  public void testNoSpeechDoesNotCreateEmptyNote() {
    main(
        () -> {
          engine.start(false);
          engine.stop();
          fake.result("");
          assertEquals(0, capture.saved);
        });
    try (NoteStore s = new NoteStore(context)) {
      assertTrue(s.list("").isEmpty());
    }
  }

  public void testDraftRecoveryAndLiteralSearch() {
    try (NoteStore s = new NoteStore(context)) {
      s.draft("100% ready_under_score", "en-US", 5);
      assertTrue(s.recoverDraft());
      assertFalse(s.recoverDraft());
      assertEquals(1, s.list("% ready_").size());
      assertEquals(0, s.list("100_ ready").size());
      long id = s.list("").get(0).id;
      s.update(id, "Edited note");
      assertEquals("Edited note", s.list("").get(0).text);
      s.delete(id);
      assertTrue(s.list("").isEmpty());
    }
  }

  public void testResolveDraftRejectsBlankFinalText() {
    try (NoteStore store = new NoteStore(context)) {
      TranscriptDraft draft = store.prepareDraft("original", "en-US", 1);
      String id;
      try (android.database.Cursor c =
          store.getReadableDatabase().rawQuery("SELECT id FROM transcript_drafts", null)) {
        assertTrue(c.moveToFirst());
        id = c.getString(0);
      }
      for (String blank : new String[] {"", "   "}) {
        boolean rejected = false;
        try {
          draft.resolve(blank);
        } catch (IllegalArgumentException expected) {
          rejected = true;
        }
        assertTrue(rejected);
        rejected = false;
        try {
          store.resolveDraft(id, blank, false);
        } catch (IllegalArgumentException expected) {
          rejected = true;
        }
        assertTrue(rejected);
        assertEquals(0, store.list("").size());
      }
      draft.edit("   ");
      assertEquals("original", draft.finalText());
      store.getWritableDatabase().execSQL("UPDATE transcript_drafts SET owner='previous-process'");
      assertTrue(store.recoverDraft());
      assertEquals("original", store.list("").get(0).text);
    }
  }

  public void testInterruptedCorrectionRecoversLatestTextAndOriginal() {
    try (NoteStore store = new NoteStore(context)) {
      TranscriptDraft draft = store.prepareDraft("received words", "en-US", 2);
      draft.edit("corrected words");
      store.getWritableDatabase().execSQL("UPDATE transcript_drafts SET owner='previous-process'");
      assertTrue(store.recoverDraft());
      assertEquals("corrected words", store.list("").get(0).text);
      assertEquals("received words", store.list("").get(0).originalText);
      assertFalse(store.recoverDraft());
    }
  }

  public void testFailedResolveRecoversInSameProcess() {
    try (NoteStore s = new NoteStore(context)) {
      s.draft("Earlier partial", "en-US", 1);
      TranscriptDraft draft = s.prepareDraft("Completed words", "en-US", 2);
      s.getWritableDatabase()
          .execSQL(
              "CREATE TRIGGER fail_note BEFORE INSERT ON notes BEGIN SELECT RAISE(ABORT, 'Synthetic"
                  + " failure'); END");
      try {
        draft.resolve("Edited words");
        throw new AssertionError("Expected commit failure");
      } catch (android.database.sqlite.SQLiteException expected) {
      }
      s.getWritableDatabase().execSQL("DROP TRIGGER fail_note");
    }
    try (NoteStore reopened = new NoteStore(context)) {
      assertTrue(reopened.recoverDraft());
      assertFalse(reopened.recoverDraft());
      assertEquals(1, reopened.list("").size());
      assertEquals("Edited words", reopened.list("").get(0).text);
      assertEquals("Completed words", reopened.list("").get(0).originalText);
    }
  }

  public void testListenerReportsCommitFailureAndAllowsRecovery() {
    try (NoteStore store = new NoteStore(context)) {
      TranscriptDraft draft = store.prepareDraft("Recoverable words", "en-US", 1);
      store
          .getWritableDatabase()
          .execSQL(
              "CREATE TRIGGER fail_note BEFORE INSERT ON notes BEGIN SELECT RAISE(ABORT, 'Synthetic"
                  + " failure'); END");
      capture.ready(draft, false);
      assertEquals(0, capture.saved);
      assertEquals(
          "Couldn't save the transcription. Your draft will appear when Relay reopens.",
          capture.error);
      store.getWritableDatabase().execSQL("DROP TRIGGER fail_note");
      assertTrue(store.recoverDraft());
    }
  }

  public void testAlreadyResolvedDraftReportsError() {
    try (NoteStore s = new NoteStore(context)) {
      TranscriptDraft draft = s.prepareDraft("Words", "en-US", 1);
      draft.discard();
      capture.ready(draft, false);
      assertEquals(0, capture.saved);
      assertEquals("Recording is no longer pending.", capture.error);
    }
  }

  public void testResolvedDraftSavesReceivedAndFinalTextOnce() {
    try (NoteStore s = new NoteStore(context)) {
      TranscriptDraft draft = s.prepareDraft("Received words", "en-US", 4);
      assertTrue(s.list("").isEmpty());
      long id = draft.resolve("Corrected words");
      assertTrue(id > 0);
      assertEquals(-1L, draft.resolve("Duplicate"));
      draft.discard();
      assertEquals(1, s.list("").size());
      assertEquals("Corrected words", s.list("").get(0).text);
      assertEquals("Received words", s.list("").get(0).originalText);
    }
  }

  public void testDiscardedDraftWritesNothing() {
    try (NoteStore s = new NoteStore(context)) {
      TranscriptDraft draft = s.prepareDraft("Discard me", "en-US", 1);
      draft.discard();
      assertEquals(-1L, draft.resolve("Too late"));
      assertTrue(s.list("").isEmpty());
      assertFalse(s.recoverDraft());
    }
  }

  public void testInterruptedResultRecoversIntoNotesWithoutCopying() {
    getInstrumentation()
        .getUiAutomation()
        .adoptShellPermissionIdentity("android.permission.READ_CLIPBOARD_IN_BACKGROUND");
    Prefs.copy(context, "Existing clipboard");
    Prefs.get(context).edit().putBoolean("copy", true).commit();
    try (NoteStore s = new NoteStore(context)) {
      s.draft("Earlier partial", "en-US", 1);
      s.prepareDraft("Completed transcription", "en-US", 5);
      // A previous process owns the durable row; no callback or in-memory handle survives.
      s.getWritableDatabase().execSQL("UPDATE transcript_drafts SET owner='previous-process'");
    }
    try (NoteStore reopened = new NoteStore(context)) {
      assertTrue(reopened.recoverDraft());
      assertFalse(reopened.recoverDraft());
      assertEquals(1, reopened.list("").size());
      assertEquals("Completed transcription", reopened.list("").get(0).text);
      assertEquals("Completed transcription", reopened.list("").get(0).originalText);
    }
    main(
        () ->
            assertEquals(
                "Existing clipboard",
                ((android.content.ClipboardManager)
                        context.getSystemService(Context.CLIPBOARD_SERVICE))
                    .getPrimaryClip()
                    .getItemAt(0)
                    .getText()
                    .toString()));
    getInstrumentation().getUiAutomation().dropShellPermissionIdentity();
  }

  public void testOpeningNotesDoesNotResolveLiveDraft() {
    try (NoteStore s = new NoteStore(context)) {
      TranscriptDraft draft = s.prepareDraft("Still editing", "en-US", 2);
      assertFalse(s.recoverDraft());
      assertTrue(s.list("").isEmpty());
      draft.discard();
    }
  }

  public void testSystemResultCanWaitForResolution() {
    TranscriptDraft[] result = new TranscriptDraft[1];
    Capture waiting =
        new Capture() {
          public void ready(TranscriptDraft draft, boolean provisional) {
            result[0] = draft;
          }
        };
    main(
        () -> {
          engine.close();
          engine = new DictationEngine(context, waiting, fake);
          engine.start(false);
          fake.partial("Partial words");
          engine.stop();
          fake.result("Received system words");
          assertEquals(0, waiting.saved);
          assertNotNull(result[0]);
          engine.close();
        });
    try (NoteStore s = new NoteStore(context)) {
      assertTrue(s.list("").isEmpty());
      assertFalse(s.recoverDraft());
      assertTrue(result[0].resolve("Edited system words") > 0);
      assertEquals(1, s.list("").size());
      assertEquals("Received system words", s.list("").get(0).originalText);
      assertEquals("Edited system words", s.list("").get(0).text);
    }
  }

  public void testActualHoldControlStartsAndStopsOnRelease() {
    RecordingPanel[] panel = new RecordingPanel[1];
    View[] mic = new View[1];
    main(
        () -> {
          panel[0] = new RecordingPanel(context, () -> {}, fake);
          mic[0] = find(panel[0], "Hold or tap to talk");
          touch(mic[0], MotionEvent.ACTION_DOWN);
        });
    SystemClock.sleep(350);
    main(
        () -> {
          assertEquals(1, fake.starts);
          fake.partial("Held microphone words");
          touch(mic[0], MotionEvent.ACTION_UP);
          assertEquals(1, fake.stops);
          fake.result("Held microphone words.");
          assertNotNull(find(panel[0], "Saved"));
          panel[0].close();
        });
    try (NoteStore s = new NoteStore(context)) {
      assertEquals("Held microphone words.", s.list("").get(0).text);
    }
  }

  public void testActualTapControlTogglesRecording() {
    main(
        () -> {
          RecordingPanel panel = new RecordingPanel(context, () -> {}, fake);
          View mic = find(panel, "Hold or tap to talk");
          touch(mic, MotionEvent.ACTION_DOWN);
          touch(mic, MotionEvent.ACTION_UP);
          assertEquals(1, fake.starts);
          assertEquals(0, fake.stops);
          assertNotNull(find(panel, "Done & save"));
          fake.partial("Tapped words");
          touch(mic, MotionEvent.ACTION_DOWN);
          touch(mic, MotionEvent.ACTION_UP);
          assertEquals(1, fake.stops);
          fake.result("Tapped words.");
          assertNotNull(find(panel, "Saved"));
          panel.close();
        });
  }

  static void touch(View v, int action) {
    MotionEvent e =
        MotionEvent.obtain(
            SystemClock.uptimeMillis(), SystemClock.uptimeMillis(), action, 10, 10, 0);
    v.dispatchTouchEvent(e);
    e.recycle();
  }

  public void testAssistantMetadataAndUi() {
    try (android.content.res.XmlResourceParser parser =
        context
            .getPackageManager()
            .getServiceInfo(
                new ComponentName(context, HushAssistant.class),
                android.content.pm.PackageManager.GET_META_DATA)
            .loadXmlMetaData(context.getPackageManager(), "android.voice_interaction")) {
      while (parser.next() != org.xmlpull.v1.XmlPullParser.START_TAG) {}
      assertEquals("voice-interaction-service", parser.getName());
      assertEquals(
          HushSessionService.class.getName(),
          parser.getAttributeValue("http://schemas.android.com/apk/res/android", "sessionService"));
    } catch (Exception e) {
      throw new AssertionError(e);
    }
    MainActivity activity =
        (MainActivity)
            getInstrumentation()
                .startActivitySync(
                    new Intent(context, MainActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    getInstrumentation().waitForIdleSync();
    main(
        () -> {
          assertNull(find(activity.getWindow().getDecorView(), "Hold to dictate"));
          assertNull(find(activity.getWindow().getDecorView(), "Shortcut"));
          View settings = find(activity.getWindow().getDecorView(), "Settings");
          assertNotNull(settings);
          ((View) settings.getParent()).performClick();
          assertNotNull(find(activity.getWindow().getDecorView(), "Side button"));
          assertNotNull(find(activity.getWindow().getDecorView(), "Default assistant"));
          assertNull(find(activity.getWindow().getDecorView(), "Copy transcript after saving"));
          activity.finish();
        });
  }

  static View find(View v, String text) {
    if (v instanceof TextView t && t.getText().toString().equals(text)) return v;
    if (v instanceof ViewGroup g) {
      for (int i = 0; i < g.getChildCount(); i++) {
        View found = find(g.getChildAt(i), text);
        if (found != null) return found;
      }
    }
    return null;
  }
}
