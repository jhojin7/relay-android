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
    awaitTargetSelection(7, 7);
    await(() -> node("Start dictation") != null);
    stableButtonBounds();
  }

  private void awaitTargetSelection(int start, int end) throws Exception {
    await(
        () -> {
          RelayAccessibilityService service = RelayAccessibilityService.connected();
          RelayAccessibilityService.Field field = service.captureTarget();
          return field != null
              && field.selectionStart == start
              && field.selectionEnd == end
              && service.getInputMethod() != null
              && service.getInputMethod().getCurrentInputEditorInfo() != null
              && field.packageName.equals(
                  service.getInputMethod().getCurrentInputEditorInfo().packageName);
        });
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
    android.app.UiAutomation automation =
        i.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
    android.accessibilityservice.AccessibilityServiceInfo info = automation.getServiceInfo();
    info.flags |=
        android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
    automation.setServiceInfo(info);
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
        "am start -W -f 0x10008000 -n"
            + " com.hush.voice.test/com.hush.voice.PasteFixtureActivity --es scenario finish");
    shell("input keyevent 3");
    await(
        () -> {
          try {
            String activities = shellOutput("dumpsys activity activities");
            return !activities.contains("com.hush.voice.FloatingFixtureActivity")
                && !activities.contains("com.hush.voice.PasteFixtureActivity");
          } catch (Exception failure) {
            throw new RuntimeException(failure);
          }
        });
    RecordingService.engineFactory = original;
    shell("settings put secure enabled_accessibility_services null");
    shell("settings put secure accessibility_enabled 0");
    await(() -> RelayAccessibilityService.connected() == null);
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

  private android.view.View action(android.view.View root, String description) {
    if (android.text.TextUtils.equals(description, root.getContentDescription())) return root;
    if (root instanceof android.view.ViewGroup group)
      for (int n = 0; n < group.getChildCount(); n++) {
        android.view.View found = action(group.getChildAt(n), description);
        if (found != null) return found;
      }
    return null;
  }

  private android.view.accessibility.AccessibilityNodeInfo node(String label) {
    for (android.view.accessibility.AccessibilityWindowInfo window :
        i.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES).getWindows()) {
      android.view.accessibility.AccessibilityNodeInfo found = findNode(window.getRoot(), label);
      if (found != null) return found;
    }
    return null;
  }

  private android.view.accessibility.AccessibilityNodeInfo findNode(
      android.view.accessibility.AccessibilityNodeInfo root, String label) {
    if (root == null) return null;
    if (label.contentEquals(
            root.getContentDescription() == null ? "" : root.getContentDescription())
        || label.contentEquals(root.getHintText() == null ? "" : root.getHintText())) return root;
    for (int n = 0; n < root.getChildCount(); n++) {
      android.view.accessibility.AccessibilityNodeInfo found = findNode(root.getChild(n), label);
      if (found != null) return found;
    }
    return null;
  }

  private android.graphics.Rect stableButtonBounds() throws Exception {
    return stableBounds("Start dictation");
  }

  private android.graphics.Rect stableBounds(String label) throws Exception {
    android.graphics.Rect before = new android.graphics.Rect();
    // Wait for IME animation and overlay layout to settle before measuring or tapping.
    long stableSince = SystemClock.uptimeMillis();
    long deadline = stableSince + 15000;
    while (SystemClock.uptimeMillis() - stableSince < 400) {
      android.graphics.Rect current = new android.graphics.Rect();
      android.view.accessibility.AccessibilityNodeInfo found = node(label);
      if (found != null) found.getBoundsInScreen(current);
      if (!current.equals(before)) {
        before.set(current);
        stableSince = SystemClock.uptimeMillis();
      }
      assertTrue(SystemClock.uptimeMillis() < deadline);
      Thread.sleep(50);
    }
    return before;
  }

  private void tapNode(String label) throws Exception {
    await(() -> node(label) != null);
    // Overlays reposition after insets settle; tap only once the target stops moving.
    android.graphics.Rect bounds = stableBounds(label);
    shell("input tap " + bounds.centerX() + " " + bounds.centerY());
  }

  private void externalEditor() throws Exception {
    shell(
        "am start -W -f 0x10008000 -n com.hush.voice.test/com.hush.voice.FloatingFixtureActivity");
    await(() -> RelayAccessibilityService.connected().state().keyboardVisible);
    await(() -> RelayAccessibilityService.connected().state().eligibleFieldFocused);
  }

  public void testForeignFixtureOpensKeyboardAfterWindowFocus() throws Exception {
    shell(
        "am start -W -f 0x10008000 -n com.hush.voice.test/com.hush.voice.FloatingFixtureActivity");
    // No early coordinate tap: the fixture must open its editor after gaining window focus.
    await(() -> RelayAccessibilityService.connected().state().keyboardVisible);
    await(() -> RelayAccessibilityService.connected().state().eligibleFieldFocused);
  }

  public void testFixtureTeardownRemovesForeignTask() throws Exception {
    externalEditor();
    RecordingEditor editor = startEditing("unfinished correction").editor;
    tearDown();
    try {
      assertFalse(editor.isAttachedToWindow());
      String activities = shellOutput("dumpsys activity activities");
      assertFalse(activities.contains("com.hush.voice.FloatingFixtureActivity"));
      assertFalse(activities.contains("com.hush.voice.PasteFixtureActivity"));
      assertNull(RecordingService.current);
      assertNull(node("Transcript editor"));
    } finally {
      setUp();
    }
  }

  public void testFloatingButtonKeyboardPasswordsAndOwnApp() throws Exception {
    externalEditor();
    await(() -> node("Start dictation") != null);
    screenshot("floating-button-keyboard-synthetic");
    for (String password : new String[] {"Password 129", "Password 145", "Password 18"}) {
      tapNode(password);
      await(() -> node("Start dictation") == null);
      tapNode("External editor");
      await(() -> node("Start dictation") != null);
    }
    shell("input keyevent 4");
    await(() -> !RelayAccessibilityService.connected().state().keyboardVisible);
    long hiddenAt = SystemClock.uptimeMillis();
    await(() -> node("Start dictation") == null);
    assertTrue(SystemClock.uptimeMillis() - hiddenAt < 1000);
    tapNode("External editor");
    await(() -> node("Start dictation") != null);
    i.runOnMainSync(
        () -> activity.startActivity(new Intent(context, AccessibilityFixtureActivity.class)));
    await(() -> node("Start dictation") == null);
  }

  public void testFloatingButtonStartsPillAndCapturesCurrentTarget() throws Exception {
    externalEditor();
    shell("input text synthetic");
    tapNode("Start dictation");
    await(() -> RecordingService.current != null && speech.starts > 0);
    await(() -> node("Start dictation") == null);
    assertNotNull(RecordingService.current.target);
    assertEquals("com.hush.voice.test", RecordingService.current.target.packageName);
    assertTrue(RecordingService.current.target.selectionStart == 9);
    i.runOnMainSync(() -> RecordingService.current.discard());
    await(() -> RecordingService.current == null);
    await(() -> node("Start dictation") != null);
  }

  public void testFloatingButtonSettingAndDragPersist() throws Exception {
    externalEditor();
    await(() -> node("Start dictation") != null);
    android.graphics.Rect before = new android.graphics.Rect();
    before.set(stableButtonBounds());
    shell(
        "input swipe "
            + before.centerX()
            + " "
            + before.centerY()
            + " "
            + before.centerX()
            + " "
            + (before.centerY() - 100)
            + " 400");
    android.graphics.Rect moved = new android.graphics.Rect();
    await(
        () -> {
          android.view.accessibility.AccessibilityNodeInfo button = node("Start dictation");
          if (button == null) return false;
          button.getBoundsInScreen(moved);
          return Math.abs(moved.top - (before.top - 100)) < 8;
        });
    // Compare restoration with the final layout, rather than an in-flight drag frame.
    moved.set(stableButtonBounds());
    assertNull(RecordingService.current);
    Prefs.get(context).edit().putBoolean("floating_button", false).commit();
    await(() -> node("Start dictation") == null);
    Prefs.get(context).edit().putBoolean("floating_button", true).commit();
    await(() -> node("Start dictation") != null);
    android.graphics.Rect restored = new android.graphics.Rect();
    await(
        () -> {
          android.view.accessibility.AccessibilityNodeInfo button = node("Start dictation");
          if (button == null) return false;
          button.getBoundsInScreen(restored);
          return Math.abs(restored.top - moved.top) < 5;
        });
    shell("input keyevent 4");
    await(() -> node("Start dictation") == null);
    tapNode("External editor");
    await(() -> node("Start dictation") != null);
    await(
        () -> {
          android.view.accessibility.AccessibilityNodeInfo button = node("Start dictation");
          if (button == null) return false;
          button.getBoundsInScreen(restored);
          return Math.abs(restored.top - moved.top) < 5;
        });
    shell("settings put secure enabled_accessibility_services null");
    shell("settings put secure accessibility_enabled 0");
    await(() -> RelayAccessibilityService.connected() == null);
    await(() -> node("Start dictation") == null);
    shell(
        "settings put secure enabled_accessibility_services"
            + " com.hush.voice/.RelayAccessibilityService");
    shell("settings put secure accessibility_enabled 1");
    await(() -> node("Start dictation") != null);
    await(
        () -> {
          android.view.accessibility.AccessibilityNodeInfo button = node("Start dictation");
          if (button == null) return false;
          button.getBoundsInScreen(restored);
          return Math.abs(restored.top - moved.top) < 5;
        });
  }

  public void testFloatingButtonGeometryPreservesRememberedOffset() {
    float remembered = 100;
    assertEquals(40, FloatingDictationButton.positionY(80, 40, remembered, 1));
    assertEquals(-1, FloatingDictationButton.positionY(20, 40, remembered, 1));
    assertEquals(200, FloatingDictationButton.positionY(300, 40, remembered, 1));
  }

  public void testFloatingButtonOverlayIsNotOwnApplication() {
    int overlay = android.view.accessibility.AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY;
    int app = android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION;
    assertFalse(
        RelayAccessibilityService.ownApplicationWindow(
            overlay, true, false, "com.hush.voice", "com.hush.voice"));
    assertTrue(
        RelayAccessibilityService.ownApplicationWindow(
            app, false, true, "com.hush.voice", "com.hush.voice"));
    assertFalse(
        RelayAccessibilityService.ownApplicationWindow(
            app, true, true, "external.editor", "com.hush.voice"));
  }

  public void testFloatingButtonPeriodicRefreshAfterKeyboardClose() throws Exception {
    externalEditor();
    await(() -> node("Start dictation") != null);
    RelayAccessibilityService service = RelayAccessibilityService.connected();
    // Disconnect event delivery while retaining the service's scheduled IME re-check.
    android.accessibilityservice.AccessibilityServiceInfo original = service.getServiceInfo();
    android.accessibilityservice.AccessibilityServiceInfo quiet = service.getServiceInfo();
    int originalEvents = original.eventTypes;
    quiet.eventTypes = 0;
    i.runOnMainSync(() -> service.setServiceInfo(quiet));
    try {
      shell("input keyevent 4");
      await(() -> !service.state().keyboardVisible);
      await(() -> node("Start dictation") == null);
    } finally {
      original.eventTypes = originalEvents;
      i.runOnMainSync(() -> service.setServiceInfo(original));
    }
  }

  public void testFloatingButtonSettingsSwitch() throws Exception {
    Activity settings =
        i.startActivitySync(
            new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    try {
      i.runOnMainSync(
          () -> {
            ((android.view.View) find(settings.getWindow().getDecorView(), "Settings").getParent())
                .performClick();
            android.widget.Switch toggle =
                (android.widget.Switch)
                    find(settings.getWindow().getDecorView(), "Floating dictation button");
            assertTrue(toggle.isChecked());
            toggle.performClick();
          });
      assertFalse(Prefs.get(context).getBoolean("floating_button", true));
      externalEditor();
      long until = SystemClock.uptimeMillis() + 1000;
      while (SystemClock.uptimeMillis() < until) {
        assertNull(node("Start dictation"));
        Thread.sleep(50);
      }
    } finally {
      i.runOnMainSync(settings::finish);
    }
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

  private void editText(String value) throws Exception {
    await(
        () ->
            RecordingService.current != null
                && RecordingService.current.editor != null
                && RecordingService.current.editor.input.hasWindowFocus());
    i.runOnMainSync(
        () -> {
          android.widget.EditText input = RecordingService.current.editor.input;
          assertTrue(input.isFocused());
          input.selectAll();
        });
    shell("input text " + value.replace(" ", "%s"));
    await(() -> value.equals(RecordingService.current.editor.input.getText().toString()));
  }

  private void awaitEditorAboveKeyboard(RecordingOverlay overlay) throws Exception {
    await(
        () -> {
          java.util.concurrent.atomic.AtomicBoolean above =
              new java.util.concurrent.atomic.AtomicBoolean();
          i.runOnMainSync(
              () -> {
                int[] position = new int[2];
                overlay.editor.getLocationOnScreen(position);
                above.set(
                    overlay.editor.getHeight() > 0
                        && position[1] + overlay.editor.getHeight()
                            <= RelayAccessibilityService.connected().state().keyboardTop);
              });
          return above.get();
        });
  }

  public void testEditorRestoresCursorAndSavesBothVersionsOnce() throws Exception {
    foreignEditor();
    Prefs.get(context).edit().putInt("countdown_ms", 1000).commit();
    invoke();
    RecordingOverlay overlay = RecordingService.current;
    i.runOnMainSync(
        () -> {
          speech.result("wrong word");
          action(overlay.pill, "Edit transcript").performClick();
        });
    editText("edited word");
    assertTrue(shellOutput("dumpsys input_method").contains("mInputShown=true"));
    awaitEditorAboveKeyboard(overlay);
    Thread.sleep(1200);
    assertTrue(RecordingService.current == overlay);
    screenshot("pill-editor-synthetic");
    i.runOnMainSync(
        () -> {
          overlay.confirm();
          android.view.View label = find(overlay.pill, "edited word");
          assertFalse(label.isClickable());
          assertNull(label.getContentDescription());
          overlay.confirm();
        });
    await(() -> RecordingService.current == null);
    assertTrue(foreignText("before edited word after"));
    try (NoteStore store = new NoteStore(context)) {
      assertEquals(1, store.list("").size());
      assertEquals("wrong word", store.list("").get(0).originalText);
      assertEquals("edited word", store.list("").get(0).text);
    }
  }

  private RecordingOverlay startEditing(String originalText) throws Exception {
    Prefs.get(context).edit().putInt("countdown_ms", 0).commit();
    invoke();
    RecordingOverlay overlay = RecordingService.current;
    i.runOnMainSync(
        () -> {
          speech.result(originalText);
          find(overlay.pill, originalText).performClick();
        });
    await(() -> overlay.editor != null && overlay.editor.input.hasWindowFocus());
    await(() -> node("Start dictation") == null);
    i.runOnMainSync(
        () -> {
          RelayAccessibilityService.Field field =
              RelayAccessibilityService.connected().captureTarget();
          assertTrue(field == null || !context.getPackageName().equals(field.packageName));
          assertEquals(originalText, overlay.editor.input.getText().toString());
          assertEquals(originalText.length(), overlay.editor.input.getSelectionStart());
          assertEquals(originalText.length(), overlay.editor.input.getSelectionEnd());
          assertFalse(
              RelayAccessibilityService.eligible(
                  overlay.editor.input.createAccessibilityNodeInfo(),
                  name -> context.getPackageName().contentEquals(name)));
        });
    return overlay;
  }

  public void testBlankEditorCannotPasteAndBackKeepsOriginal() throws Exception {
    foreignEditor();
    RecordingOverlay overlay = startEditing("received text");
    for (String blank : new String[] {"", "   \n"}) {
      i.runOnMainSync(() -> overlay.editor.input.setText(blank));
      i.runOnMainSync(
          () -> {
            android.view.View accept = action(overlay.editor, "Paste transcript");
            assertFalse(accept.isEnabled());
            assertFalse(accept.createAccessibilityNodeInfo().isEnabled());
            overlay.confirm();
            assertTrue(overlay.editor != null);
          });
    }
    shell("input keyevent 4");
    await(() -> RecordingService.current == null);
    assertTrue(foreignText("before  after"));
    try (NoteStore store = new NoteStore(context)) {
      assertEquals(1, store.list("").size());
      assertEquals("received text", store.list("").get(0).text);
      assertEquals("received text", store.list("").get(0).originalText);
    }
  }

  public void testEditorDebouncesDraftWritesAndFlushesLatestOnClose() throws Exception {
    RecordingOverlay overlay = startEditing("received");
    i.runOnMainSync(
        () -> {
          overlay.editor.input.setText("first");
          overlay.editor.input.setText("latest correction");
          try (NoteStore store = new NoteStore(context);
              android.database.Cursor c =
                  store
                      .getReadableDatabase()
                      .rawQuery("SELECT final_text FROM transcript_drafts", null)) {
            assertTrue(c.moveToFirst());
            assertTrue(c.isNull(0));
          }
        });
    await(
        () -> {
          try (NoteStore store = new NoteStore(context);
              android.database.Cursor c =
                  store
                      .getReadableDatabase()
                      .rawQuery("SELECT final_text FROM transcript_drafts", null)) {
            return c.moveToFirst() && "latest correction".equals(c.getString(0));
          }
        });
    i.runOnMainSync(
        () -> {
          overlay.editor.input.setText("last keystroke");
          overlay.close();
        });
    try (NoteStore store = new NoteStore(context)) {
      assertEquals("last keystroke", store.list("").get(0).text);
    }
  }

  public void testSelectionDragInsideEditorDoesNotDismiss() throws Exception {
    RecordingOverlay overlay = startEditing("received text with enough words to select");
    i.runOnMainSync(
        () -> {
          RecordingEditor editor = overlay.editor;
          editor.input.selectAll();
          long now = SystemClock.uptimeMillis();
          float x = editor.input.getLeft() + 4;
          float y = editor.input.getTop() + 10;
          android.view.MotionEvent down = android.view.MotionEvent.obtain(now, now, 0, x, y, 0);
          android.view.MotionEvent up =
              android.view.MotionEvent.obtain(now, now + 700, 1, x + Ui.dp(context, 150), y, 0);
          editor.dispatchTouchEvent(down);
          editor.dispatchTouchEvent(up);
          down.recycle();
          up.recycle();
          assertTrue(overlay.editor == editor);
          assertTrue(editor.isAttachedToWindow());
          overlay.discard();
        });
  }

  public void testEditorLongTranscriptScrollsAboveKeyboard() throws Exception {
    foreignEditor();
    shell("input keyevent 4");
    await(() -> !RelayAccessibilityService.connected().state().keyboardVisible);
    RecordingOverlay overlay = startEditing("received");
    await(() -> RelayAccessibilityService.connected().state().keyboardVisible);
    assertTrue(shellOutput("dumpsys input_method").contains("mInputShown=true"));
    String lines = "one\ntwo\nthree\nfour\nfive\nsix\nseven\neight";
    i.runOnMainSync(() -> overlay.editor.input.setText(lines));
    i.waitForIdleSync();
    awaitEditorAboveKeyboard(overlay);
    i.runOnMainSync(
        () -> {
          android.widget.EditText input = overlay.editor.input;
          assertTrue(input.getLineCount() >= 8);
          assertTrue(
              input.getHeight()
                  < input.getLayout().getHeight()
                      + input.getCompoundPaddingTop()
                      + input.getCompoundPaddingBottom());
          int[] location = new int[2];
          overlay.editor.getLocationOnScreen(location);
          assertTrue(
              location[1] + overlay.editor.getHeight()
                  <= RelayAccessibilityService.connected().state().keyboardTop);
          overlay.saveWithoutPaste();
        });
    await(() -> RecordingService.current == null);
    assertTrue(foreignText("before  after"));
    try (NoteStore store = new NoteStore(context)) {
      assertEquals(lines, store.list("").get(0).text);
    }
  }

  public void testEditorSelectionReplacement() throws Exception {
    shell(
        "am start -W -n com.hush.voice.test/com.hush.voice.PasteFixtureActivity --es scenario"
            + " selection");
    await(() -> RelayAccessibilityService.connected().state().eligibleFieldFocused);
    await(() -> RelayAccessibilityService.connected().state().keyboardVisible);
    awaitTargetSelection(7, 12);
    await(() -> node("Start dictation") != null);
    stableButtonBounds();
    RecordingOverlay overlay = startEditing("wrong");
    editText("correct");
    i.runOnMainSync(() -> action(overlay.editor, "Paste transcript").performClick());
    await(() -> RecordingService.current == null);
    assertTrue(foreignText("before correct after"));
  }

  public void testEditorChangedTargetCopiesWithoutPaste() throws Exception {
    foreignEditor();
    RecordingOverlay overlay = startEditing("received");
    editText("corrected fallback");
    shell(
        "am start -W -n com.hush.voice.test/com.hush.voice.PasteFixtureActivity --es scenario"
            + " changed");
    await(
        () -> {
          android.view.accessibility.AccessibilityNodeInfo field = node("Replacement target");
          return field != null && field.isFocused();
        });
    i.runOnMainSync(overlay::confirm);
    await(() -> RecordingService.current == null);
    assertTrue(foreignText("before  after"));
    assertFalse(foreignText("corrected fallback"));
    clipboardEquals("corrected fallback");
  }

  public void testEditorBackSwipeScreenOffAndStopSaveWithoutPaste() throws Exception {
    i.runOnMainSync(() -> Prefs.copy(context, "clipboard sentinel"));
    for (int mode = 0; mode < 8; mode++) {
      foreignEditor();
      speech = new HushTests.Fake();
      RecordingOverlay overlay = startEditing("received text");
      editText("corrected text");
      if (mode >= 4) i.runOnMainSync(() -> overlay.editor.input.setText("   "));
      int exit = mode % 4;
      if (exit == 0) shell("input keyevent 4");
      else if (exit == 1) {
        i.runOnMainSync(
            () -> {
              long now = SystemClock.uptimeMillis();
              android.view.MotionEvent down =
                  android.view.MotionEvent.obtain(now, now, 0, 10, 10, 0);
              android.view.MotionEvent up =
                  android.view.MotionEvent.obtain(now, now + 100, 1, Ui.dp(context, 200), 10, 0);
              overlay.editor.dispatchTouchEvent(down);
              overlay.editor.dispatchTouchEvent(up);
              down.recycle();
              up.recycle();
            });
      } else if (exit == 2) shell("input keyevent 223");
      else
        context
            .getSystemService(NotificationManager.class)
            .getActiveNotifications()[0]
            .getNotification()
            .actions[0]
            .actionIntent
            .send();
      await(() -> RecordingService.current == null);
      shell("input keyevent 224");
      shell("wm dismiss-keyguard");
      await(() -> foreignText("before  after"));
      clipboardEquals("clipboard sentinel");
      try (NoteStore store = new NoteStore(context)) {
        assertEquals(mode + 1, store.list("").size());
        assertEquals("received text", store.list("").get(0).originalText);
        assertEquals(mode >= 4 ? "received text" : "corrected text", store.list("").get(0).text);
      }
    }
  }

  public void testEditedTextSurvivesFailedResolve() throws Exception {
    RecordingOverlay overlay = startEditing("received text");
    editText("durable correction");
    try (NoteStore store = new NoteStore(context)) {
      store
          .getWritableDatabase()
          .execSQL(
              "CREATE TRIGGER fail_edit BEFORE INSERT ON notes BEGIN SELECT RAISE(ABORT, 'Synthetic"
                  + " failure'); END");
      try {
        i.runOnMainSync(overlay::confirm);
        await(() -> RecordingService.current == null);
        assertTrue(store.list("").isEmpty());
        try (android.database.Cursor row =
            store
                .getReadableDatabase()
                .rawQuery("SELECT text,final_text FROM transcript_drafts", null)) {
          assertTrue(row.moveToFirst());
          assertEquals("received text", row.getString(0));
          assertEquals("durable correction", row.getString(1));
        }
      } finally {
        store.getWritableDatabase().execSQL("DROP TRIGGER fail_edit");
      }
      assertTrue(store.recoverDraft());
      assertEquals("durable correction", store.list("").get(0).text);
      assertEquals("received text", store.list("").get(0).originalText);
      assertFalse(store.recoverDraft());
    }
  }

  public void testEditorDiscardDeletesCloudAudioWithoutNote() throws Exception {
    foreignEditor();
    invoke();
    RecordingOverlay overlay = RecordingService.current;
    File audio = new File(CloudJobs.directory(context), "synthetic-edit.wav");
    try (WavFile wav = new WavFile(audio)) {
      wav.write(new short[1600], 1600);
    }
    try (NoteStore store = new NoteStore(context)) {
      NoteStore.Pending pending =
          new NoteStore.Pending(
              "edit-discard", 1000, audio.getName(), Prefs.GROQ_URL, "model", "en-US", 1, "ready");
      store.addPending(pending);
      TranscriptDraft draft = store.preparePending(pending, "received cloud text");
      i.runOnMainSync(
          () -> {
            overlay.ready(draft, false);
            overlay.beginEditing();
          });
      editText("discarded correction");
      i.runOnMainSync(() -> action(overlay.editor, "Discard recording").performClick());
      await(() -> RecordingService.current == null);
      assertFalse(audio.exists());
      assertTrue(store.list("").isEmpty());
      assertTrue(store.pending().isEmpty());
      assertFalse(store.recoverDraft());
    }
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
    await(
        () -> {
          java.util.concurrent.atomic.AtomicBoolean positioned =
              new java.util.concurrent.atomic.AtomicBoolean();
          i.runOnMainSync(
              () -> {
                int[] position = new int[2];
                first.pill.getLocationOnScreen(position);
                positioned.set(
                    first.pill.getHeight() > 0
                        && position[1] + first.pill.getHeight()
                            <= RelayAccessibilityService.connected().state().keyboardTop);
              });
          return positioned.get();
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
                      && action(RecordingService.current.pill, "Paste transcript") != null);
          i.runOnMainSync(() -> RecordingService.current.confirm());
        }
        if (scenario == 5) {
          await(
              () ->
                  !CloudJobs.any()
                      && RecordingService.current != null
                      && action(RecordingService.current.pill, "Paste transcript") != null);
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

  private android.view.accessibility.AccessibilityNodeInfo recordingStopTarget(boolean button) {
    for (android.view.accessibility.AccessibilityWindowInfo window :
        i.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES).getWindows()) {
      android.view.accessibility.AccessibilityNodeInfo root = window.getRoot();
      if (root == null) continue;
      for (android.view.accessibility.AccessibilityNodeInfo candidate :
          root.findAccessibilityNodeInfosByText("Stop recording")) {
        if ("Stop recording".contentEquals(candidate.getContentDescription())
            && ("android.widget.Button".contentEquals(candidate.getClassName()) == button))
          return candidate;
      }
    }
    return null;
  }

  private android.graphics.Rect recordingStopBounds(boolean button) throws Exception {
    await(() -> recordingStopTarget(button) != null);
    android.view.accessibility.AccessibilityNodeInfo target = recordingStopTarget(button);
    assertTrue(target.isClickable());
    assertTrue(
        target
            .getActionList()
            .contains(
                android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK));
    android.graphics.Rect bounds = new android.graphics.Rect();
    // Overlay positioning can still follow an IME/window update after the node first appears.
    long stableSince = SystemClock.uptimeMillis();
    long deadline = stableSince + 15000;
    while (SystemClock.uptimeMillis() - stableSince < 400) {
      android.graphics.Rect current = new android.graphics.Rect();
      target = recordingStopTarget(button);
      assertNotNull(target);
      target.getBoundsInScreen(current);
      assertFalse(current.isEmpty());
      if (!current.equals(bounds)) {
        bounds.set(current);
        stableSince = SystemClock.uptimeMillis();
      }
      assertTrue(SystemClock.uptimeMillis() < deadline);
      Thread.sleep(50);
    }
    return bounds;
  }

  private void stoppedCaptureReachesReady(RecordingOverlay overlay) throws Exception {
    await(() -> speech.stops == 1);
    i.runOnMainSync(
        () -> {
          assertTrue(overlay == RecordingService.current);
          assertNotNull(find(overlay.pill, "Transcribing…"));
        });
    await(() -> recordingStopTarget(true) == null && recordingStopTarget(false) == null);
    i.runOnMainSync(() -> speech.result("Synthetic manually stopped words"));
    await(() -> node("Paste transcript") != null);
    assertTrue(overlay == RecordingService.current);
    try (NoteStore store = new NoteStore(context)) {
      assertTrue(store.list("").isEmpty());
    }
    i.runOnMainSync(
        () -> {
          assertNotNull(find(overlay.pill, "Synthetic manually stopped words"));
          overlay.saveWithoutPaste();
        });
    await(() -> RecordingService.current == null);
    try (NoteStore store = new NoteStore(context)) {
      assertTrue(store.list("").size() == 1);
      assertEquals("Synthetic manually stopped words", store.list("").get(0).text);
    }
  }

  public void testRecordingStopButtonReachesReady() throws Exception {
    Prefs.get(context).edit().putInt("countdown_ms", 0).commit();
    invoke();
    RecordingOverlay overlay = RecordingService.current;
    android.graphics.Rect stop = recordingStopBounds(true);
    android.graphics.Rect discard = new android.graphics.Rect();
    node("Discard recording").getBoundsInScreen(discard);
    assertFalse(android.graphics.Rect.intersects(stop, discard));
    assertTrue(stop.width() >= Ui.dp(context, 48));
    assertTrue(stop.height() >= Ui.dp(context, 48));
    i.runOnMainSync(
        () -> {
          speech.partial("Synthetic manually stopped words");
          for (int n = 0; n < 15; n++) speech.listener.onRmsChanged(2 + n % 6);
        });
    screenshot("pill-recording-stop-" + (Ui.isDark(context) ? "dark" : "light"));
    shell("input tap " + stop.centerX() + " " + stop.centerY());
    stoppedCaptureReachesReady(overlay);
  }

  public void testRecordingPillBodyTapReachesReady() throws Exception {
    Prefs.get(context).edit().putInt("countdown_ms", 0).commit();
    // Exercise the dot, waveform and timer portions of the body with real touch events.
    for (float fraction : new float[] {.03f, .4f, .9f}) {
      speech = new HushTests.Fake();
      invoke();
      RecordingOverlay overlay = RecordingService.current;
      android.graphics.Rect body = recordingStopBounds(false);
      int x = body.left + Math.round(body.width() * fraction);
      shell("input tap " + x + " " + body.centerY());
      stoppedCaptureReachesReady(overlay);
      try (NoteStore store = new NoteStore(context)) {
        store.getWritableDatabase().delete("notes", null, null);
      }
    }
  }

  public void testRecordingPillBodyAccessibilityClickReachesReady() throws Exception {
    Prefs.get(context).edit().putInt("countdown_ms", 0).commit();
    invoke();
    RecordingOverlay overlay = RecordingService.current;
    recordingStopBounds(false);
    assertTrue(
        recordingStopTarget(false)
            .performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK));
    stoppedCaptureReachesReady(overlay);
  }

  public void testRecordingDiscardButtonSavesNothing() throws Exception {
    invoke();
    i.runOnMainSync(() -> speech.partial("Synthetic discarded words"));
    tapNode("Discard recording");
    await(() -> RecordingService.current == null);
    i.runOnMainSync(() -> speech.result("Late synthetic discarded words"));
    try (NoteStore store = new NoteStore(context)) {
      assertTrue(store.list("").isEmpty());
      assertTrue(store.pending().isEmpty());
      assertFalse(store.recoverDraft());
    }
    File[] audio = CloudJobs.directory(context).listFiles();
    assertTrue(audio == null || audio.length == 0);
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
