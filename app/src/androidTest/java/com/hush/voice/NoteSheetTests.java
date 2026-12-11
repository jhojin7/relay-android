package com.hush.voice;

import static com.hush.voice.HushTests.*;

import android.accessibilityservice.AccessibilityService;
import android.app.*;
import android.content.*;
import android.os.*;
import android.view.*;
import android.view.accessibility.AccessibilityNodeInfo;

/** The long-press note sheet, driven through the real Notes list. */
public final class NoteSheetTests {
  private final Instrumentation instrumentation;
  private final CloudTests cloud;
  private Context context;
  private Activity activity;

  NoteSheetTests(Instrumentation i) {
    instrumentation = i;
    cloud = new CloudTests(i);
  }

  void setUp() {
    cloud.setUp();
    context = instrumentation.getTargetContext();
    try (NoteStore store = new NoteStore(context)) {
      store.save("Meet at three.", "en-US", 4);
    }
  }

  void tearDown() {
    if (activity != null) cloud.main(activity::finish);
    cloud.tearDown();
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

  private View card() {
    return (View) find(activity.getWindow().getDecorView(), "Meet at three.").getParent();
  }

  private void start() {
    activity =
        instrumentation.startActivitySync(
            new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    instrumentation.waitForIdleSync();
  }

  private void openSheet() {
    start();
    cloud.main(() -> assertTrue(card().performLongClick()));
    instrumentation.waitForIdleSync();
    cloud.await(() -> node("Edit note") != null);
  }

  private void setText(String text) {
    Bundle args = new Bundle();
    args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
    assertTrue(node("Edit note").performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args));
    instrumentation.waitForIdleSync();
  }

  private void click(String label) {
    cloud.await(() -> node(label) != null);
    assertTrue(node(label).performAction(AccessibilityNodeInfo.ACTION_CLICK));
    instrumentation.waitForIdleSync();
  }

  private void back() {
    settle();
    assertTrue(
        instrumentation
            .getUiAutomation()
            .performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK));
    instrumentation.waitForIdleSync();
  }

  private void settle() {
    instrumentation.waitForIdleSync();
    try {
      instrumentation.getUiAutomation().waitForIdle(200, 5000);
    } catch (java.util.concurrent.TimeoutException e) {
      throw new AssertionError(e);
    }
  }

  private String stored() {
    try (NoteStore store = new NoteStore(context)) {
      return store.list("").get(0).text;
    }
  }

  private String editorText() {
    AccessibilityNodeInfo editor = node("Edit note");
    assertNotNull(editor);
    return editor.getText() == null ? "" : editor.getText().toString();
  }

  public void testLongPressOpensSheetDirectly() {
    openSheet();
    assertEquals("Meet at three.", editorText());
    assertNotNull(node("Save"));
    assertNotNull(node("Copy"));
    assertNotNull(node("Share"));
    assertNotNull(node("Delete"));
    assertNull(node("Export"));
    assertNull(node("Edit"));
  }

  public void testShortTapStillCopies() {
    start();
    cloud.main(() -> assertTrue(card().performClick()));
    settle();
    cloud.main(
        () -> {
          ClipboardManager clipboard =
              (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
          assertEquals(
              "Meet at three.", clipboard.getPrimaryClip().getItemAt(0).getText().toString());
        });
    assertNull(node("Edit note"));
  }

  public void testSaveDisabledUntilTextChanges() {
    openSheet();
    assertFalse(node("Save").isEnabled());
    setText("Meet at three.  ");
    settle();
    assertFalse(node("Save").isEnabled());
    setText("");
    settle();
    assertFalse(node("Save").isEnabled());
    setText("Meet at four.");
    cloud.await(() -> node("Save").isEnabled());
  }

  public void testSavePersistsEdit() {
    openSheet();
    setText("Meet at four.");
    cloud.await(() -> node("Save").isEnabled());
    click("Save");
    cloud.await(() -> stored().equals("Meet at four."));
    cloud.await(() -> node("Edit note") == null);
    cloud.await(() -> node("Meet at four.") != null);
  }

  public void testBackWithChangesAsksBeforeDiscarding() {
    openSheet();
    setText("Meet at four.");
    back();
    cloud.await(() -> node("Discard changes?") != null);
    click("Keep editing");
    cloud.await(() -> node("Edit note") != null);
    assertEquals("Meet at four.", editorText());
    back();
    cloud.await(() -> node("Discard changes?") != null);
    click("Discard");
    cloud.await(() -> node("Edit note") == null);
    assertEquals("Meet at three.", stored());
  }

  public void testBackWithoutChangesClosesImmediately() {
    openSheet();
    setText("Meet at three. ");
    back();
    cloud.await(() -> node("Edit note") == null);
    settle();
    assertNull(node("Discard changes?"));
    assertNull(node("Edit note"));
  }

  public void testDeleteFromSheetUsesConfirmation() {
    openSheet();
    click("Delete");
    cloud.await(() -> node("Delete this note?") != null);
    click("Delete");
    cloud.await(
        () -> {
          try (NoteStore store = new NoteStore(context)) {
            return store.list("").isEmpty();
          }
        });
    cloud.await(() -> node("Edit note") == null);
  }

  public void testCancelledDeleteKeepsSheet() {
    openSheet();
    setText("Meet at four.");
    click("Delete");
    cloud.await(() -> node("Delete this note?") != null);
    click("Keep");
    cloud.await(() -> node("Edit note") != null);
    assertEquals("Meet at four.", editorText());
    assertEquals("Meet at three.", stored());
  }

  public void testListRefreshKeepsSheetEdits() {
    openSheet();
    setText("Meet at four.");
    context.sendBroadcast(
        new Intent("com.hush.voice.NOTES_CHANGED").setPackage(context.getPackageName()),
        "com.hush.voice.INTERNAL");
    SystemClock.sleep(500);
    settle();
    assertEquals("Meet at four.", editorText());
    assertEquals("Meet at three.", stored());
  }

  @SuppressWarnings("unchecked")
  public void testRecreateWhileSheetOpenDoesNotLeak() throws Exception {
    openSheet();
    Instrumentation.ActivityMonitor monitor =
        instrumentation.addMonitor(MainActivity.class.getName(), null, false);
    try {
      final Dialog[] sheet = new Dialog[1];
      cloud.main(
          () -> {
            try {
              java.lang.reflect.Field field = MainActivity.class.getDeclaredField("ownedDialogs");
              field.setAccessible(true);
              sheet[0] = ((java.util.List<Dialog>) field.get(activity)).get(0);
            } catch (ReflectiveOperationException e) {
              throw new AssertionError(e);
            }
            assertTrue(sheet[0].isShowing());
            activity.recreate();
          });
      Activity replacement = monitor.waitForActivityWithTimeout(5000);
      assertNotNull(replacement);
      activity = replacement;
      settle();
      cloud.main(() -> assertFalse(sheet[0].isShowing()));
      assertNull(node("Edit note"));
    } finally {
      instrumentation.removeMonitor(monitor);
    }
  }
}
