package com.hush.voice;

import static com.hush.voice.HushTests.*;

import android.app.*;
import android.content.*;
import android.os.*;
import android.view.*;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.*;
import java.io.*;

/** Real settings/editor UI; only microphone input and provider HTTP are controlled. */
public final class EvaluationUiTests {
  private final Instrumentation instrumentation;
  private final CloudTests cloud;
  private Context context;

  EvaluationUiTests(Instrumentation i) {
    instrumentation = i;
    cloud = new CloudTests(i);
  }

  void setUp() {
    cloud.setUp();
    context = instrumentation.getTargetContext();
  }

  void tearDown() {
    cloud.tearDown();
  }

  private void screenshot(String name) throws Exception {
    instrumentation.waitForIdleSync();
    instrumentation.getUiAutomation().waitForIdle(200, 5000);
    File dir = new File(context.getFilesDir(), "verification");
    assertTrue(dir.isDirectory() || dir.mkdirs());
    // Accessibility idle can precede the compositor presenting a new dialog or scroll frame.
    SystemClock.sleep(350);
    android.graphics.Bitmap bitmap = instrumentation.getUiAutomation().takeScreenshot();
    assertNotNull(bitmap);
    try (OutputStream out = new FileOutputStream(new File(dir, name + ".png"))) {
      assertTrue(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out));
    } finally {
      bitmap.recycle();
    }
  }

  private AccessibilityNodeInfo node(String label) {
    AccessibilityNodeInfo root = instrumentation.getUiAutomation().getRootInActiveWindow();
    if (root == null) return null;
    for (AccessibilityNodeInfo n : root.findAccessibilityNodeInfosByText(label)) {
      if (label.equalsIgnoreCase(n.getText() == null ? "" : n.getText().toString())
          || label.equalsIgnoreCase(
              n.getContentDescription() == null ? "" : n.getContentDescription().toString()))
        return n;
    }
    return null;
  }

  public void testDateChangesPreserveSearchFocusAndText() throws Exception {
    MainActivity activity =
        (MainActivity)
            instrumentation.startActivitySync(
                new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    try {
      cloud.main(
          () -> {
            EditText search = findSearch(activity.getWindow().getDecorView());
            search.setText("search wording");
            search.requestFocus();
            search.setSelection(3);
            try {
              java.lang.reflect.Field field = MainActivity.class.getDeclaredField("updates");
              field.setAccessible(true);
              BroadcastReceiver receiver = (BroadcastReceiver) field.get(activity);
              for (String action :
                  new String[] {
                    Intent.ACTION_DATE_CHANGED,
                    Intent.ACTION_TIME_CHANGED,
                    Intent.ACTION_TIMEZONE_CHANGED
                  }) {
                receiver.onReceive(context, new Intent(action));
                assertTrue(search == findSearch(activity.getWindow().getDecorView()));
                assertTrue(search.hasFocus());
                assertEquals("search wording", search.getText().toString());
                assertEquals(3, search.getSelectionStart());
              }
            } catch (ReflectiveOperationException e) {
              throw new AssertionError(e);
            }
          });
    } finally {
      cloud.main(activity::finish);
    }
  }

  public void testSettingsLanguageMatchesPicker() throws Exception {
    Prefs.get(context).edit().putString("language", "en-US").commit();
    MainActivity activity =
        (MainActivity)
            instrumentation.startActivitySync(
                new Intent(context, MainActivity.class)
                    .putExtra("setup", true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    try {
      cloud.main(
          () -> {
            assertNotNull(find(activity.getWindow().getDecorView(), "English (US)"));
            try {
              java.lang.reflect.Method method = MainActivity.class.getDeclaredMethod("language");
              method.setAccessible(true);
              method.invoke(activity);
            } catch (ReflectiveOperationException e) {
              throw new AssertionError(e);
            }
          });
      instrumentation.waitForIdleSync();
      assertNotNull(node("English (US)"));
      instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
    } finally {
      cloud.main(activity::finish);
    }
  }

  public void testOwnedDialogsDismissOnRecreation() throws Exception {
    for (String methodName : new String[] {"microphoneDenied", "deleteNote"}) {
      MainActivity activity =
          (MainActivity)
              instrumentation.startActivitySync(
                  new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
      Instrumentation.ActivityMonitor monitor =
          instrumentation.addMonitor(MainActivity.class.getName(), null, false);
      try {
        final Dialog[] dialog = new Dialog[1];
        cloud.main(
            () -> {
              try {
                java.lang.reflect.Method method;
                if (methodName.equals("deleteNote")) {
                  try (NoteStore store = new NoteStore(context)) {
                    store.save("Keep this note", "en-US", 1);
                    method =
                        MainActivity.class.getDeclaredMethod(
                            methodName, NoteStore.Note.class, Runnable.class);
                    method.setAccessible(true);
                    method.invoke(activity, store.list("").get(0), null);
                  }
                } else {
                  method = MainActivity.class.getDeclaredMethod(methodName);
                  method.setAccessible(true);
                  method.invoke(activity);
                }
                java.lang.reflect.Field field = MainActivity.class.getDeclaredField("ownedDialogs");
                field.setAccessible(true);
                dialog[0] = ((java.util.List<Dialog>) field.get(activity)).get(0);
                assertTrue(dialog[0].isShowing());
                activity.recreate();
              } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
              }
            });
        Activity replacement = monitor.waitForActivityWithTimeout(5000);
        assertNotNull(replacement);
        cloud.main(
            () -> {
              assertFalse(dialog[0].isShowing());
              replacement.finish();
            });
      } finally {
        instrumentation.removeMonitor(monitor);
        cloud.main(activity::finish);
      }
    }
  }

  public void testNotesAndSettingsScreenshots() throws Exception {
    cloud.groq();
    try (NoteStore store = new NoteStore(context)) {
      store.save("오늘 meeting에서 API deadline을 확인했어요.", "auto", 8);
      store.save("Send the revised schedule tomorrow morning.", "en-US", 5);
      long old = store.save("Review the release checklist.", "en-US", 4);
      java.util.Calendar yesterday = java.util.Calendar.getInstance();
      yesterday.add(java.util.Calendar.DAY_OF_YEAR, -1);
      store
          .getWritableDatabase()
          .execSQL(
              "UPDATE notes SET created=? WHERE id=?",
              new Object[] {yesterday.getTimeInMillis(), old});
      File audio = cloud.wave("screenshot-pending.wav");
      store.addPending(
          new NoteStore.Pending(
              "screenshot-pending",
              1L,
              audio.getName(),
              Prefs.GROQ_URL,
              "model",
              "auto",
              3,
              "ready"));
    }
    MainActivity activity =
        (MainActivity)
            instrumentation.startActivitySync(
                new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    instrumentation.waitForIdleSync();
    String mode =
        (context.getResources().getConfiguration().uiMode
                    & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES
            ? "dark"
            : "light";
    try {
      screenshot("notes-" + mode);
      cloud.main(
          () ->
              ((View) find(activity.getWindow().getDecorView(), "Settings").getParent())
                  .performClick());
      screenshot("settings-" + mode);
    } finally {
      cloud.main(activity::finish);
    }
  }

  /** Synthetic fixtures for the spacing audit; run once in each system theme. */
  public void testSpacingScreenshots() throws Exception {
    String mode = Ui.isDark(context) ? "dark" : "light";
    Prefs.get(context).edit().putString("language", "en-US").commit();
    MainActivity activity = spacingActivity(false);
    try {
      screenshot("spacing-" + mode + "-notes-empty");
    } finally {
      cloud.main(activity::finish);
    }
    try (NoteStore store = new NoteStore(context)) {
      store.save("Confirm the meeting time.", "en-US", 3);
      store.save("Send the revised schedule tomorrow morning.", "en-US", 5);
      long old = store.save("Review the release checklist.", "en-US", 4);
      java.util.Calendar yesterday = java.util.Calendar.getInstance();
      yesterday.add(java.util.Calendar.DAY_OF_YEAR, -1);
      store
          .getWritableDatabase()
          .execSQL(
              "UPDATE notes SET created=? WHERE id=?",
              new Object[] {yesterday.getTimeInMillis(), old});
    }
    activity = spacingActivity(false);
    MainActivity notesActivity = activity;
    try {
      screenshot("spacing-" + mode + "-notes");
      cloud.main(
          () ->
              ((View)
                      find(
                              notesActivity.getWindow().getDecorView(),
                              "Send the revised schedule tomorrow morning.")
                          .getParent())
                  .performLongClick());
      cloud.await(() -> node("Edit note") != null);
      screenshot("spacing-" + mode + "-note-sheet");
      instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
    } finally {
      cloud.main(activity::finish);
    }
    try (NoteStore store = new NoteStore(context)) {
      File audio = cloud.wave("spacing-pending.wav");
      store.addPending(
          new NoteStore.Pending(
              "spacing-pending",
              1L,
              audio.getName(),
              Prefs.GROQ_URL,
              "whisper-large-v3-turbo",
              "en-US",
              3,
              "failed"));
    }
    activity = spacingActivity(false);
    MainActivity pendingActivity = activity;
    try {
      cloud.main(
          () ->
              find(pendingActivity.getWindow().getDecorView(), "1 recording didn't upload · Show")
                  .performClick());
      screenshot("spacing-" + mode + "-pending");
    } finally {
      cloud.main(activity::finish);
    }
    for (String provider : new String[] {"groq", "device"}) {
      Prefs.get(context).edit().putString("provider", provider).commit();
      activity = spacingActivity(true);
      MainActivity settingsActivity = activity;
      try {
        String[] labels = {
          "Settings",
          "Setup",
          "Floating dictation button",
          "Accessibility",
          "Evaluation data",
          "Storage"
        };
        String[] names = {"top", "setup", "floating", "accessibility", "evaluation", "storage"};
        for (int n = 0; n < labels.length; n++) {
          String label = labels[n];
          cloud.main(
              () -> {
                View target = find(settingsActivity.getWindow().getDecorView(), label);
                assertNotNull(target);
                View current = target;
                while (!(current.getParent() instanceof ScrollView)) {
                  current = (View) current.getParent();
                }
                ScrollView scroll = (ScrollView) current.getParent();
                int[] location = new int[2], viewport = new int[2];
                target.getLocationInWindow(location);
                scroll.getLocationInWindow(viewport);
                scroll.scrollBy(0, location[1] - viewport[1] - Ui.dp(context, 20));
              });
          screenshot("spacing-" + mode + "-settings-" + provider + "-" + names[n]);
        }
      } finally {
        cloud.main(activity::finish);
      }
    }
    activity = spacingActivity(false);
    MainActivity recorderActivity = activity;
    Dialog[] recorder = new Dialog[1];
    RecordingPanel[] panel = new RecordingPanel[1];
    try {
      cloud.main(
          () -> {
            recorder[0] = new Dialog(recorderActivity);
            recorder[0].requestWindowFeature(Window.FEATURE_NO_TITLE);
            panel[0] = new RecordingPanel(recorderActivity, recorder[0]::dismiss);
            recorder[0].setContentView(panel[0]);
            recorder[0]
                .getWindow()
                .setBackgroundDrawable(
                    new android.graphics.drawable.ColorDrawable(
                        android.graphics.Color.TRANSPARENT));
            recorder[0].getWindow().setGravity(Gravity.BOTTOM);
            recorder[0].show();
            recorder[0].getWindow().setLayout(-1, -2);
          });
      SystemClock.sleep(450);
      screenshot("spacing-" + mode + "-recording-panel");
    } finally {
      cloud.main(
          () -> {
            if (panel[0] != null) panel[0].close();
            if (recorder[0] != null) recorder[0].dismiss();
            recorderActivity.finish();
          });
    }
  }

  private MainActivity spacingActivity(boolean settings) {
    // Earlier keyboard-driven tests can leave a default focus highlight on the scroller.
    instrumentation.setInTouchMode(true);
    MainActivity activity =
        (MainActivity)
            instrumentation.startActivitySync(
                new Intent(context, MainActivity.class)
                    .putExtra("setup", settings)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    instrumentation.waitForIdleSync();
    return activity;
  }

  public void testNotesCopySearchAndPreserveOriginal() throws Exception {
    try (NoteStore store = new NoteStore(context)) {
      long id = store.save("Received wording", "auto", 2);
      store.update(id, "Final wording");
    }
    MainActivity activity =
        (MainActivity)
            instrumentation.startActivitySync(
                new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    instrumentation.waitForIdleSync();
    try {
      cloud.main(
          () -> {
            View root = activity.getWindow().getDecorView();
            assertNotNull(find(root, "Today"));
            assertNull(find(root, "Shortcut"));
            View text = find(root, "Final wording");
            assertNotNull(text);
            View tile = (View) text.getParent();
            AccessibilityNodeInfo info = tile.createAccessibilityNodeInfo();
            java.util.List<String> actions = new java.util.ArrayList<>();
            for (AccessibilityNodeInfo.AccessibilityAction action : info.getActionList()) {
              if (action.getLabel() != null) actions.add(action.getLabel().toString());
            }
            assertTrue(actions.containsAll(java.util.List.of("Copy", "Edit", "Share", "Delete")));
            tile.performClick();
            ClipboardManager clipboard =
                (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
            assertEquals(
                "Final wording", clipboard.getPrimaryClip().getItemAt(0).getText().toString());
            assertNull(find(root, "Edit note"));
            EditText search = findSearch(root);
            assertNotNull(search);
            search.setText("missing words");
            assertNotNull(find(root, "No matching notes"));
            search.setText("Final");
            assertNotNull(find(root, "Final wording"));
          });
      try (NoteStore store = new NoteStore(context)) {
        assertEquals("Received wording", store.list("").get(0).originalText);
      }
    } finally {
      cloud.main(activity::finish);
    }
  }

  public void testFailedRecordingRowExpandsAndDeletesAudio() throws Exception {
    File audio = cloud.wave("failed-row.wav");
    try (NoteStore store = new NoteStore(context)) {
      store.addPending(
          new NoteStore.Pending(
              "failed-row", 1L, audio.getName(), Prefs.GROQ_URL, "model", "auto", 3, "failed"));
    }
    MainActivity activity =
        (MainActivity)
            instrumentation.startActivitySync(
                new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    instrumentation.waitForIdleSync();
    try {
      cloud.main(
          () -> {
            View root = activity.getWindow().getDecorView();
            View summary = find(root, "1 recording didn't upload · Show");
            assertNotNull(summary);
            View retry = find(root, "Retry with current model");
            assertNotNull(retry);
            assertFalse(retry.isShown());
            assertEquals("Collapsed", summary.getStateDescription().toString());
            summary.performClick();
            assertEquals(
                "1 recording didn't upload · Hide", ((TextView) summary).getText().toString());
            assertEquals("Expanded", summary.getStateDescription().toString());
            summary.performClick();
            assertEquals(
                "1 recording didn't upload · Show", ((TextView) summary).getText().toString());
            assertEquals("Collapsed", summary.getStateDescription().toString());
            summary.performClick();
            assertTrue(retry.isShown());
            assertTrue(retry.isEnabled());
            Bundle saved = new Bundle();
            activity.onSaveInstanceState(saved);
            assertTrue(saved.getBoolean("failedExpanded"));
            activity.onRequestPermissionsResult(99, new String[0], new int[0]);
            assertTrue(
                find(activity.getWindow().getDecorView(), "Retry with current model").isShown());
            find(activity.getWindow().getDecorView(), "Delete").performClick();
            assertTrue(audio.exists());
          });
      instrumentation.waitForIdleSync();
      instrumentation.getUiAutomation().waitForIdle(200, 5000);
      AccessibilityNodeInfo confirm = node("Delete");
      assertNotNull(confirm);
      assertTrue(confirm.performAction(AccessibilityNodeInfo.ACTION_CLICK));
      cloud.await(() -> !audio.exists());
      assertFalse(audio.exists());
      try (NoteStore store = new NoteStore(context)) {
        assertTrue(store.pending().isEmpty());
        assertTrue(store.list("").isEmpty());
      }
    } finally {
      cloud.main(activity::finish);
    }
  }

  private EditText findSearch(View view) {
    if (view instanceof EditText edit
        && "Search local notes".contentEquals(edit.getContentDescription())) return edit;
    if (view instanceof ViewGroup group)
      for (int i = 0; i < group.getChildCount(); i++) {
        EditText found = findSearch(group.getChildAt(i));
        if (found != null) return found;
      }
    return null;
  }

  public void testDayLabelsUseCalendarDays() {
    java.util.Calendar day = java.util.Calendar.getInstance();
    assertEquals("Today", MainActivity.dayLabel(day.getTimeInMillis()));
    day.add(java.util.Calendar.DAY_OF_YEAR, -1);
    assertEquals("Yesterday", MainActivity.dayLabel(day.getTimeInMillis()));
    day.add(java.util.Calendar.DAY_OF_YEAR, -1);
    assertEquals(
        new java.text.SimpleDateFormat("EEEE", java.util.Locale.getDefault()).format(day.getTime()),
        MainActivity.dayLabel(day.getTimeInMillis()));
    day.add(java.util.Calendar.DAY_OF_YEAR, -10);
    assertEquals(
        new java.text.SimpleDateFormat("MMM d, yyyy", java.util.Locale.getDefault())
            .format(day.getTime()),
        MainActivity.dayLabel(day.getTimeInMillis()));
  }

  public void testLiveDraftHasNoPendingRecordingActions() throws Exception {
    TranscriptDraft draft;
    try (NoteStore store = new NoteStore(context)) {
      File audio = cloud.wave("live-review.wav");
      NoteStore.Pending pending =
          new NoteStore.Pending(
              "live-review", 1L, audio.getName(), Prefs.GROQ_URL, "model", "en-US", 1, "ready");
      store.addPending(pending);
      draft = store.preparePending(pending, "Received words");
    }
    MainActivity activity =
        (MainActivity)
            instrumentation.startActivitySync(
                new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    instrumentation.waitForIdleSync();
    try {
      cloud.main(
          () -> {
            assertNull(
                find(activity.getWindow().getDecorView(), "1 recording didn't upload · Show"));
            assertNull(find(activity.getWindow().getDecorView(), "Retry with current model"));
            assertNull(find(activity.getWindow().getDecorView(), "Delete"));
          });
      try (NoteStore store = new NoteStore(context)) {
        assertTrue(store.list("").isEmpty());
        assertEquals("draft", store.pending().get(0).state);
      }
    } finally {
      cloud.main(activity::finish);
      draft.discard();
    }
  }

  public void testEvaluationSettingsCaptureAndEdit() throws Exception {
    cloud.groq();
    MainActivity a =
        (MainActivity)
            instrumentation.startActivitySync(
                new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    instrumentation.waitForIdleSync();
    try {
      cloud.main(
          () -> {
            ((View) find(a.getWindow().getDecorView(), "Settings").getParent()).performClick();
          });
      instrumentation.waitForIdleSync();
      cloud.main(
          () -> {
            Switch toggle =
                (Switch) find(a.getWindow().getDecorView(), "Keep recordings for evaluation");
            assertFalse(toggle.isChecked());
            toggle.requestRectangleOnScreen(
                new android.graphics.Rect(0, 0, toggle.getWidth(), toggle.getHeight()), true);
          });
      screenshot("retention-before");
      cloud.main(
          () ->
              find(a.getWindow().getDecorView(), "Keep recordings for evaluation").performClick());
      assertTrue(Prefs.keepRecordings(context));
      screenshot("retention-enabled");
      // Feed deterministic PCM and a synthetic response through the existing production boundaries.
      CloudTests.Audio audio = new CloudTests.Audio();
      CloudDictationEngine[] engine = new CloudDictationEngine[1];
      cloud.main(
          () -> {
            engine[0] =
                new CloudDictationEngine(
                    context,
                    new HushTests.Capture(),
                    () -> audio,
                    new CloudClient(
                        url ->
                            new CloudTests.Http(
                                200, "{\"text\":\"Evaluation sample: meet at tree.\"}")));
            engine[0].start(false);
          });
      audio.waitForFrames();
      cloud.main(engine[0]::stop);
      cloud.await(
          () -> {
            try (NoteStore s = new NoteStore(context)) {
              return s.evaluationCount() == 1 && !CloudJobs.any();
            }
          });
      cloud.main(engine[0]::close);
      cloud.main(
          () -> {
            ((View) find(a.getWindow().getDecorView(), "Notes").getParent()).performClick();
            View sample = find(a.getWindow().getDecorView(), "Evaluation sample: meet at tree.");
            assertNotNull(sample);
            ((View) sample.getParent()).performLongClick();
          });
      instrumentation.waitForIdleSync();
      cloud.await(() -> node("Edit note") != null);
      Bundle edit = new Bundle();
      edit.putCharSequence(
          AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
          "Evaluation sample: meet at three.");
      assertTrue(node("Edit note").performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, edit));
      screenshot("transcript-correction");
      assertTrue(node("Save").performAction(AccessibilityNodeInfo.ACTION_CLICK));
      cloud.await(
          () -> {
            try (NoteStore s = new NoteStore(context)) {
              return s.list("").get(0).text.equals("Evaluation sample: meet at three.");
            }
          });
      try (NoteStore s = new NoteStore(context);
          android.database.Cursor c =
              s.getReadableDatabase().rawQuery("SELECT original_text FROM evaluation", null)) {
        assertTrue(c.moveToFirst());
        assertEquals("Evaluation sample: meet at tree.", c.getString(0));
      }
      cloud.main(
          () -> {
            ((View) find(a.getWindow().getDecorView(), "Settings").getParent()).performClick();
          });
      instrumentation.waitForIdleSync();
      cloud.main(
          () -> {
            View export = find(a.getWindow().getDecorView(), "Export evaluation ZIP");
            export.requestRectangleOnScreen(
                new android.graphics.Rect(0, 0, export.getWidth(), export.getHeight()), true);
          });
      screenshot("evaluation-saved");
    } finally {
      cloud.main(a::finish);
    }
  }
}
