package com.hush.voice;

import static com.hush.voice.HushTests.*;

import android.app.*;
import android.content.*;
import android.os.*;
import java.io.*;
import java.util.function.BooleanSupplier;

/** Synthetic speech, real assistant handoff, foreground service, overlay and durable storage. */
public final class RecordingTests {
  private final Instrumentation i;
  private Context context;
  private HushTests.Fake speech;
  private RecordingOverlay.EngineFactory original;
  private Activity activity;

  RecordingTests(Instrumentation i) {
    this.i = i;
  }

  void shell(String command) throws Exception {
    try (ParcelFileDescriptor fd =
            i.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
                .executeShellCommand(command);
        FileInputStream input = new FileInputStream(fd.getFileDescriptor())) {
      input.readAllBytes();
    }
  }

  String shellOutput(String command) throws Exception {
    try (ParcelFileDescriptor fd =
            i.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
                .executeShellCommand(command);
        FileInputStream input = new FileInputStream(fd.getFileDescriptor())) {
      return new String(input.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
    }
  }

  void foreignEditor() throws Exception {
    shell("am start -W -n com.hush.voice.test/com.hush.voice.PasteFixtureActivity");
    await(() -> RelayAccessibilityService.connected().state().keyboardVisible);
    await(() -> RelayAccessibilityService.connected().state().eligibleFieldFocused);
    Thread.sleep(400);
  }

  void clipboardEquals(String expected) throws Exception {
    i.runOnMainSync(() -> activity.finish());
    activity =
        i.startActivitySync(
            new Intent(context, AccessibilityFixtureActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    i.runOnMainSync(
        () ->
            assertEquals(
                expected,
                context
                    .getSystemService(ClipboardManager.class)
                    .getPrimaryClip()
                    .getItemAt(0)
                    .getText()
                    .toString()));
  }

  void await(BooleanSupplier condition) throws Exception {
    long end = SystemClock.uptimeMillis() + 15000;
    while (!condition.getAsBoolean() && SystemClock.uptimeMillis() < end) Thread.sleep(50);
    assertTrue(condition.getAsBoolean());
  }

  void setUp() throws Exception {
    context = i.getTargetContext();
    shell("input keyevent 224");
    shell("wm dismiss-keyguard");
    context.deleteDatabase("hush.db");
    File[] files = CloudJobs.directory(context).listFiles();
    if (files != null) for (File file : files) file.delete();
    Prefs.get(context).edit().clear().commit();
    speech = new HushTests.Fake();
    original = RecordingService.engineFactory;
    RecordingService.engineFactory = (c, listener) -> new DictationEngine(c, listener, speech);
    shell("pm grant com.hush.voice android.permission.RECORD_AUDIO");
    shell("pm grant com.hush.voice android.permission.POST_NOTIFICATIONS");
    shell("settings put secure enabled_accessibility_services null");
    shell("settings put secure accessibility_enabled 0");
    await(() -> RelayAccessibilityService.connected() == null);
    shell("appops set com.hush.voice ACCESS_RESTRICTED_SETTINGS allow");
    shell(
        "settings put secure enabled_accessibility_services"
            + " com.hush.voice/.RelayAccessibilityService");
    shell("settings put secure accessibility_enabled 1");
    shell("settings put secure voice_interaction_service com.hush.voice/.HushAssistant");
    shell("settings put secure assistant com.hush.voice/.HushAssistant");
    await(() -> RelayAccessibilityService.connected() != null && RecordingService.ready(context));
    activity =
        i.startActivitySync(
            new Intent(context, AccessibilityFixtureActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
  }

  void tearDown() throws Exception {
    i.runOnMainSync(
        () -> {
          context.stopService(new Intent(context, RecordingService.class));
          if (activity != null) activity.finish();
        });
    await(() -> RecordingService.current == null);
    shell(
        "am start -W -n com.hush.voice.test/com.hush.voice.PasteFixtureActivity --es scenario"
            + " finish");
    RecordingService.engineFactory = original;
    shell("settings put secure enabled_accessibility_services null");
    shell("settings put secure accessibility_enabled 0");
  }

  void invoke() throws Exception {
    shell("input keyevent 219");
    await(() -> RecordingService.current != null && speech.starts > 0);
  }

  void screenshot(String name) throws Exception {
    Thread.sleep(250);
    File directory = new File(context.getFilesDir(), "verification");
    directory.mkdirs();
    android.graphics.Bitmap bitmap =
        i.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES).takeScreenshot();
    try (FileOutputStream output = new FileOutputStream(new File(directory, name + ".png"))) {
      bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, output);
    }
    bitmap.recycle();
  }

  private boolean foreignText(String text) {
    android.view.accessibility.AccessibilityNodeInfo root =
        i.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
            .getRootInActiveWindow();
    if (root == null) return false;
    for (android.view.accessibility.AccessibilityNodeInfo node :
        root.findAccessibilityNodeInfosByText(text))
      if (text.contentEquals(node.getText())) return true;
    return false;
  }

  public void testReadyPastesOnceAndChangedFieldCopies() throws Exception {
    shell("am start -W -n com.hush.voice.test/com.hush.voice.PasteFixtureActivity");
    await(() -> RelayAccessibilityService.connected().state().keyboardVisible);
    await(() -> RelayAccessibilityService.connected().state().eligibleFieldFocused);
    Thread.sleep(400);
    Prefs.get(context).edit().putInt("countdown_ms", 1000).commit();
    invoke();
    RecordingOverlay first = RecordingService.current;
    assertNotNull(first.target);
    i.runOnMainSync(() -> speech.result("INSERT"));
    i.runOnMainSync(
        () -> {
          RelayAccessibilityService service = RelayAccessibilityService.connected();
          assertEquals(first.target, service.captureTarget());
          assertNotNull(service.getInputMethod().getCurrentInputConnection());
          assertFalse(first.pill.hasWindowFocus());
        });
    assertTrue(
        shellOutput("dumpsys window")
            .lines()
            .anyMatch(
                line ->
                    line.contains("mCurrentFocus=")
                        && line.contains(
                            "com.hush.voice.test/com.hush.voice.PasteFixtureActivity")));
    assertTrue(shellOutput("dumpsys input_method").contains("mInputShown=true"));
    // Let the bar expire without pressing confirm, then challenge the paste-once guard.
    await(() -> foreignText("before INSERT after"));
    i.runOnMainSync(
        () -> {
          first.confirm();
          first.confirm();
        });
    await(() -> foreignText("before INSERT after"));
    assertTrue(shellOutput("dumpsys input_method").contains("mInputShown=true"));
    await(() -> RecordingService.current == null);
    try (NoteStore store = new NoteStore(context)) {
      assertTrue(store.list("").size() == 1);
    }

    speech = new HushTests.Fake();
    Prefs.get(context).edit().putInt("countdown_ms", 0).commit();
    invoke();
    RecordingOverlay second = RecordingService.current;
    assertNotNull(second.target);
    shell(
        "am start -W -n com.hush.voice.test/com.hush.voice.PasteFixtureActivity --es scenario"
            + " changed");
    Thread.sleep(300);
    i.runOnMainSync(
        () -> {
          speech.result("FALLBACK");
          second.confirm();
        });
    await(() -> RecordingService.current == null);
    assertTrue(foreignText("before INSERT after"));
    assertFalse(foreignText("FALLBACK"));
    // Android blocks clipboard reads while Relay is backgrounded; bring its fixture forward.
    i.runOnMainSync(() -> activity.finish());
    activity =
        i.startActivitySync(
            new Intent(context, AccessibilityFixtureActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    i.runOnMainSync(
        () -> {
          android.content.ClipData clip =
              context.getSystemService(ClipboardManager.class).getPrimaryClip();
          assertNotNull(clip);
          assertEquals("FALLBACK", clip.getItemAt(0).getText().toString());
        });
    try (NoteStore store = new NoteStore(context)) {
      assertTrue(store.list("").size() == 2);
    }
  }

  public void testReadyTouchPauseSwipeAndStopSaveWithoutCopy() throws Exception {
    i.runOnMainSync(() -> Prefs.copy(context, "clipboard sentinel"));
    for (int mode = 0; mode < 5; mode++) {
      foreignEditor();
      speech = new HushTests.Fake();
      Prefs.get(context).edit().putInt("countdown_ms", mode >= 3 ? 0 : 1000).commit();
      invoke();
      RecordingOverlay overlay = RecordingService.current;
      i.runOnMainSync(
          () -> {
            speech.result("Synthetic saved ready text");
            long now = SystemClock.uptimeMillis();
            android.view.MotionEvent down = android.view.MotionEvent.obtain(now, now, 0, 1, 1, 0);
            android.view.MotionEvent cancel = android.view.MotionEvent.obtain(now, now, 3, 1, 1, 0);
            overlay.pill.dispatchTouchEvent(down);
            overlay.pill.dispatchTouchEvent(cancel);
            down.recycle();
            cancel.recycle();
          });
      Thread.sleep(1300);
      assertTrue(RecordingService.current == overlay);
      try (NoteStore store = new NoteStore(context)) {
        assertTrue(store.list("").size() == mode);
      }
      if (mode == 0 || mode == 3) {
        shell("input keyevent 223");
      } else if (mode == 1) {
        i.runOnMainSync(
            () -> {
              long now = SystemClock.uptimeMillis();
              android.view.MotionEvent down =
                  android.view.MotionEvent.obtain(now, now, 0, 10, 10, 0);
              android.view.MotionEvent up =
                  android.view.MotionEvent.obtain(now, now + 100, 1, 300, 10, 0);
              overlay.pill.dispatchTouchEvent(down);
              overlay.pill.dispatchTouchEvent(up);
              down.recycle();
              up.recycle();
            });
      } else {
        Notification.Action action =
            context
                .getSystemService(NotificationManager.class)
                .getActiveNotifications()[0]
                .getNotification()
                .actions[0];
        action.actionIntent.send();
      }
      await(() -> RecordingService.current == null);
      shell("input keyevent 224");
      shell("wm dismiss-keyguard");
      await(() -> foreignText("before  after"));
      await(
          () ->
              context.getSystemService(NotificationManager.class).getActiveNotifications().length
                  == 0);
      clipboardEquals("clipboard sentinel");
      try (NoteStore store = new NoteStore(context)) {
        assertTrue(store.list("").size() == mode + 1);
      }
    }
  }

  public void testReadyConfirmRacesExpiryOnce() throws Exception {
    foreignEditor();
    Prefs.get(context).edit().putInt("countdown_ms", 1000).commit();
    invoke();
    RecordingOverlay overlay = RecordingService.current;
    i.runOnMainSync(
        () -> {
          speech.result("RACE");
          new Handler(Looper.getMainLooper())
              .postDelayed(
                  () -> {
                    overlay.confirm();
                    overlay.confirm();
                  },
                  1000);
        });
    await(() -> RecordingService.current == null);
    assertTrue(foreignText("before RACE after"));
    try (NoteStore store = new NoteStore(context)) {
      assertTrue(store.list("").size() == 1);
    }
  }

  public void testReadyResolveFailureKeepsRecoverableText() throws Exception {
    Prefs.get(context).edit().putInt("countdown_ms", 0).commit();
    invoke();
    i.runOnMainSync(() -> speech.result("Synthetic recoverable ready text"));
    try (NoteStore store = new NoteStore(context)) {
      store
          .getWritableDatabase()
          .execSQL(
              "CREATE TRIGGER fail_ready BEFORE INSERT ON notes BEGIN SELECT RAISE(ABORT,"
                  + " 'Synthetic failure'); END");
      try {
        RecordingOverlay overlay = RecordingService.current;
        i.runOnMainSync(
            () -> {
              overlay.saveWithoutPaste();
              overlay.confirm();
            });
        await(() -> RecordingService.current == null);
        assertTrue(store.list("").isEmpty());
      } finally {
        store.getWritableDatabase().execSQL("DROP TRIGGER fail_ready");
      }
      assertTrue(store.recoverDraft());
      assertFalse(store.recoverDraft());
      assertEquals("Synthetic recoverable ready text", store.list("").get(0).text);
    }
  }

  public void testReadyOffWaitsAndDiscardWritesNothing() throws Exception {
    Prefs.get(context).edit().putInt("countdown_ms", 0).commit();
    invoke();
    i.runOnMainSync(() -> speech.result("Synthetic pending ready text"));
    Thread.sleep(1800);
    screenshot("pill-ready-off-synthetic");
    assertNotNull(RecordingService.current);
    try (NoteStore store = new NoteStore(context)) {
      assertTrue(store.list("").isEmpty());
    }
    i.runOnMainSync(() -> RecordingService.current.discard());
    await(() -> RecordingService.current == null);
    try (NoteStore store = new NoteStore(context)) {
      assertTrue(store.list("").isEmpty());
      assertTrue(store.pending().isEmpty());
    }
  }

  public void testAssistantPillSavesAndCopiesOnce() throws Exception {
    invoke();
    RecordingOverlay first = RecordingService.current;
    shell("input keyevent 219");
    Thread.sleep(300);
    assertTrue(first == RecordingService.current);
    i.runOnMainSync(
        () -> {
          android.view.WindowMetrics metrics =
              activity.getWindowManager().getCurrentWindowMetrics();
          int inset =
              metrics
                  .getWindowInsets()
                  .getInsetsIgnoringVisibility(
                      android.view.WindowInsets.Type.navigationBars()
                          | android.view.WindowInsets.Type.systemGestures())
                  .bottom;
          int[] position = new int[2];
          first.pill.getLocationOnScreen(position);
          assertTrue(inset > 0);
          assertTrue(position[1] + first.pill.getHeight() <= metrics.getBounds().bottom - inset);
        });
    screenshot("pill-recording-synthetic");
    i.runOnMainSync(
        () -> {
          AccessibilityFixtureActivity fixture = (AccessibilityFixtureActivity) activity;
          fixture.first.requestFocus();
          fixture
              .getSystemService(android.view.inputmethod.InputMethodManager.class)
              .showSoftInput(
                  fixture.first, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
        });
    await(() -> RelayAccessibilityService.connected().state().keyboardVisible);
    Thread.sleep(300);
    i.runOnMainSync(
        () -> {
          int[] position = new int[2];
          first.pill.getLocationOnScreen(position);
          assertTrue(
              position[1] + first.pill.getHeight()
                  <= RelayAccessibilityService.connected().state().keyboardTop);
        });
    screenshot("pill-keyboard-synthetic");
    i.runOnMainSync(
        () ->
            activity
                .getSystemService(android.view.inputmethod.InputMethodManager.class)
                .hideSoftInputFromWindow(
                    ((AccessibilityFixtureActivity) activity).first.getWindowToken(), 0));
    await(() -> !RelayAccessibilityService.connected().state().keyboardVisible);

    i.runOnMainSync(
        () -> {
          speech.partial("Synthetic relay transcript");
          speech.result("Synthetic relay transcript");
        });
    await(
        () -> {
          try (NoteStore store = new NoteStore(context)) {
            return store.list("").size() == 1;
          }
        });
    i.runOnMainSync(
        () -> {
          try (NoteStore store = new NoteStore(context)) {
            assertTrue(store.list("").size() == 1);
          }
          assertEquals(
              "Synthetic relay transcript",
              context
                  .getSystemService(ClipboardManager.class)
                  .getPrimaryClip()
                  .getItemAt(0)
                  .getText()
                  .toString());
        });
    screenshot("pill-copied-synthetic");
    shell("input keyevent 219");
    await(() -> RecordingService.current != null && RecordingService.current != first);
    i.runOnMainSync(() -> RecordingService.current.discard());
    await(() -> RecordingService.current == null);
  }

  public void testDiscardCapturingAndFinishingSavesNothing() throws Exception {
    invoke();
    i.runOnMainSync(
        () -> {
          speech.partial("Synthetic discarded words");
          RecordingService.current.discard();
        });
    await(() -> RecordingService.current == null);
    speech = new HushTests.Fake();
    invoke();
    i.runOnMainSync(
        () -> {
          speech.partial("Synthetic discarded words");
          speech.listener.onRmsChanged(5);
        });
    // Hold the backend's final result to exercise cancellation during transcription.
    i.runOnMainSync(() -> RecordingService.current.state("Transcribing…", false));
    screenshot("pill-transcribing-synthetic");
    i.runOnMainSync(() -> RecordingService.current.discard());
    await(() -> RecordingService.current == null);
    i.runOnMainSync(() -> speech.result("Late synthetic result"));
    try (NoteStore store = new NoteStore(context)) {
      assertTrue(store.list("").isEmpty());
    }
    File[] audio = CloudJobs.directory(context).listFiles();
    assertTrue(audio == null || audio.length == 0);
  }

  public void testCloudPillCancelDeletesAudioAndFailureKeepsAudio() throws Exception {
    Prefs.get(context).edit().putString("provider", "groq").putInt("countdown_ms", 0).commit();
    CredentialStore.put(context, Prefs.GROQ_URL, "test-only-token");
    for (int scenario = 0; scenario < 6; scenario++) {
      if (scenario >= 3) {
        try (NoteStore store = new NoteStore(context)) {
          for (NoteStore.Pending pending : store.pending()) store.removePending(pending.id);
        }
        for (File file : CloudJobs.directory(context).listFiles()) file.delete();
      }
      CloudTests.Audio audio = new CloudTests.Audio();
      CloudTests.Http http =
          new CloudTests.Http(scenario == 2 ? 503 : 200, "{\"text\":\"Synthetic cloud words\"}");
      http.wait = 800;
      CloudDictationEngine[] engine = new CloudDictationEngine[1];
      RecordingService.engineFactory =
          (c, listener) -> {
            engine[0] =
                new CloudDictationEngine(c, listener, () -> audio, new CloudClient(url -> http));
            return engine[0];
          };
      shell("input keyevent 219");
      await(() -> RecordingService.current != null && engine[0] != null);
      audio.waitForFrames();
      if (scenario == 0) {
        i.runOnMainSync(() -> RecordingService.current.discard());
      } else {
        i.runOnMainSync(engine[0]::stop);
        await(CloudJobs::any);
        if (scenario == 1) i.runOnMainSync(() -> RecordingService.current.discard());
        if (scenario == 3) {
          await(
              () ->
                  !CloudJobs.any()
                      && RecordingService.current != null
                      && find(RecordingService.current.pill, "✓") != null);
          i.runOnMainSync(() -> RecordingService.current.confirm());
        }
        if (scenario == 5) {
          await(
              () ->
                  !CloudJobs.any()
                      && RecordingService.current != null
                      && find(RecordingService.current.pill, "✓") != null);
          assertTrue(CloudJobs.directory(context).listFiles().length > 0);
          i.runOnMainSync(() -> RecordingService.current.discard());
        }
        if (scenario == 4)
          i.runOnMainSync(() -> context.stopService(new Intent(context, RecordingService.class)));
      }
      await(
          () ->
              RecordingService.current == null
                  && !CloudJobs.any()
                  && !engine[0].busy()
                  && !RecordingOwnership.capturing());
      try (NoteStore store = new NoteStore(context)) {
        assertTrue(store.list("").size() == (scenario >= 4 ? 2 : scenario == 3 ? 1 : 0));
        if (scenario == 3 || scenario == 4)
          assertEquals("Synthetic cloud words", store.list("").get(0).text);
        if (scenario == 2) {
          assertTrue(store.pending().size() == 1);
          assertEquals("failed", store.pending().get(0).state);
          assertTrue(CloudJobs.directory(context).listFiles().length == 1);
        } else {
          assertTrue(store.pending().isEmpty());
          assertTrue(CloudJobs.directory(context).listFiles().length == 0);
        }
      }
    }
  }

  public void testNotificationStopSavesCapture() throws Exception {
    invoke();
    i.runOnMainSync(() -> speech.partial("Synthetic notification words"));
    android.service.notification.StatusBarNotification[] notifications =
        context.getSystemService(NotificationManager.class).getActiveNotifications();
    assertTrue(notifications.length == 1);
    Notification.Action action = notifications[0].getNotification().actions[0];
    assertEquals("Stop", action.title.toString());
    action.actionIntent.send();
    await(() -> speech.stops > 0);
    i.runOnMainSync(() -> speech.result("Synthetic notification words"));
    await(() -> RecordingService.current == null);
    try (NoteStore store = new NoteStore(context)) {
      assertTrue(store.list("").size() == 1);
    }
  }

  public void testCaptureFailureKeepsItsExplicitMessage() throws Exception {
    invoke();
    i.runOnMainSync(
        () -> {
          RecordingOverlay overlay = RecordingService.current;
          String message = "No speech detected. Audio was kept locally; retry or delete it.";
          overlay.error(message, DictationEngine.Failure.CAPTURE_AUDIO_KEPT);
          assertNotNull(find(overlay.pill, message));
        });
    await(() -> RecordingService.current == null);
  }

  public void testScreenOffStopsAndSavesCapture() throws Exception {
    invoke();
    i.runOnMainSync(() -> speech.partial("Synthetic screen-off words"));
    shell("input keyevent 223");
    try {
      await(() -> speech.stops > 0);
      i.runOnMainSync(() -> speech.result("Synthetic screen-off words"));
      await(() -> RecordingService.current == null);
      try (NoteStore store = new NoteStore(context)) {
        assertTrue(store.list("").size() == 1);
      }
    } finally {
      shell("input keyevent 224");
      shell("wm dismiss-keyguard");
    }
  }

  public void testOwnershipHandoffClosesPill() throws Exception {
    invoke();
    DictationEngine[] next = new DictationEngine[1];
    i.runOnMainSync(
        () -> {
          speech.partial("Synthetic handoff words");
          next[0] = new DictationEngine(context, new HushTests.Capture(), new HushTests.Fake());
          next[0].start(false);
        });
    await(() -> RecordingService.current == null);
    i.runOnMainSync(() -> next[0].close());
    try (NoteStore store = new NoteStore(context)) {
      assertTrue(store.list("").size() == 1);
    }
  }

  public void testDisconnectedAccessibilityOpensSetup() throws Exception {
    shell("settings put secure enabled_accessibility_services null");
    shell("settings put secure accessibility_enabled 0");
    await(() -> RelayAccessibilityService.connected() == null);
    shell("input keyevent 219");
    await(
        () -> {
          android.view.accessibility.AccessibilityNodeInfo root =
              i.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
                  .getRootInActiveWindow();
          return root != null
              && !root.findAccessibilityNodeInfosByText("Default assistant").isEmpty();
        });
    assertNull(RecordingService.current);
    assertTrue(speech.starts == 0);
  }
}
