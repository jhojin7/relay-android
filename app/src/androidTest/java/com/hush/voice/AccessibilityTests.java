package com.hush.voice;

import static com.hush.voice.HushTests.*;

import android.app.Instrumentation;
import android.content.Intent;
import android.os.ParcelFileDescriptor;
import android.view.inputmethod.InputMethodManager;
import java.io.FileInputStream;
import java.util.function.BooleanSupplier;

public final class AccessibilityTests {
  private final Instrumentation i;
  private AccessibilityFixtureActivity activity;
  private android.app.Activity settings;
  private RelayAccessibilityService service;

  AccessibilityTests(Instrumentation i) {
    this.i = i;
  }

  void setUp() throws Exception {
    i.getUiAutomation(android.app.UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
    shell("settings put secure enabled_accessibility_services null");
    shell("settings put secure accessibility_enabled 0");
    await(() -> RelayAccessibilityService.connected() == null);
  }

  void tearDown() throws Exception {
    if (settings != null) i.runOnMainSync(() -> settings.finish());
    if (activity != null) i.runOnMainSync(() -> activity.finish());
    shell("settings put secure enabled_accessibility_services null");
    shell("settings put secure accessibility_enabled 0");
  }

  private void shell(String command) throws Exception {
    try (ParcelFileDescriptor fd =
            i.getUiAutomation(android.app.UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
                .executeShellCommand(command);
        FileInputStream in = new FileInputStream(fd.getFileDescriptor())) {
      in.readAllBytes();
    }
  }

  private void await(BooleanSupplier condition) throws Exception {
    long end = android.os.SystemClock.uptimeMillis() + 15000;
    while (!condition.getAsBoolean() && android.os.SystemClock.uptimeMillis() < end)
      Thread.sleep(100);
    assertTrue(condition.getAsBoolean());
  }

  private void awaitSelection(int start, int end) throws Exception {
    await(
        () -> {
          java.util.concurrent.atomic.AtomicBoolean matches =
              new java.util.concurrent.atomic.AtomicBoolean();
          i.runOnMainSync(
              () -> {
                RelayAccessibilityService.Field field = service.captureTarget(name -> false);
                matches.set(
                    field != null && field.selectionStart == start && field.selectionEnd == end);
              });
          return matches.get();
        });
  }

  public void testPasswordInputTypesWithoutPasswordFlag() {
    android.view.accessibility.AccessibilityNodeInfo node =
        android.view.accessibility.AccessibilityNodeInfo.obtain();
    try {
      int[] types = {
        android.text.InputType.TYPE_CLASS_TEXT
            | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD,
        android.text.InputType.TYPE_CLASS_TEXT
            | android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
        android.text.InputType.TYPE_CLASS_TEXT
            | android.text.InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
        android.text.InputType.TYPE_CLASS_NUMBER
            | android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
      };
      for (int type : types) {
        node.setInputType(type);
        assertFalse(node.isPassword());
        assertTrue(RelayAccessibilityService.password(node));
      }
      node.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
      assertFalse(RelayAccessibilityService.password(node));
      node.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
      assertFalse(RelayAccessibilityService.password(node));
      node.setPassword(true);
      assertTrue(RelayAccessibilityService.password(node));
    } finally {
      if (android.os.Build.VERSION.SDK_INT < 33) node.recycle();
    }
  }

  public void testKeyboardFocusAndSetupStatus() throws Exception {
    assertTrue(
        RelayAccessibilityService.setupState(i.getTargetContext())
            == RelayAccessibilityService.SetupState.NOT_ENABLED);
    settings =
        i.startActivitySync(
            new Intent(i.getTargetContext(), MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    i.runOnMainSync(
        () ->
            ((android.view.View) find(settings.getWindow().getDecorView(), "Settings").getParent())
                .performClick());
    i.runOnMainSync(
        () ->
            assertNotNull(find(settings.getWindow().getDecorView(), "Accessibility not enabled")));
    shell("appops set com.hush.voice ACCESS_RESTRICTED_SETTINGS allow");
    shell(
        "settings put secure enabled_accessibility_services"
            + " com.hush.voice/.RelayAccessibilityService");
    shell("settings put secure accessibility_enabled 1");
    await(() -> RelayAccessibilityService.connected() != null);
    assertTrue(
        RelayAccessibilityService.setupState(i.getTargetContext())
            == RelayAccessibilityService.SetupState.CONNECTED);
    i.runOnMainSync(
        () -> assertNotNull(find(settings.getWindow().getDecorView(), "Accessibility connected")));
    i.runOnMainSync(
        () -> {
          assertTrue(RelayAccessibilityService.connected().state().eligibleFieldFocused == false);
          assertNotNull(RelayAccessibilityService.connected().overlayWindowManager());
        });
    activity =
        (AccessibilityFixtureActivity)
            i.startActivitySync(
                new Intent(i.getTargetContext(), AccessibilityFixtureActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    i.runOnMainSync(
        () -> {
          activity.first.requestFocus();
          activity.first.postDelayed(
              () ->
                  activity
                      .getSystemService(InputMethodManager.class)
                      .showSoftInput(activity.first, InputMethodManager.SHOW_IMPLICIT),
              500);
        });
    await(() -> RelayAccessibilityService.connected().state().keyboardVisible);
    assertFalse(RelayAccessibilityService.connected().state().eligibleFieldFocused);
    i.runOnMainSync(() -> assertNull(RelayAccessibilityService.connected().captureTarget()));
    i.runOnMainSync(
        () -> {
          service = RelayAccessibilityService.connected();
          activity.second.requestFocus();
        });
    await(() -> RelayAccessibilityService.connected().state().relayFieldFocused);
    assertTrue(RelayAccessibilityService.connected().state().keyboardTop >= 0);
    i.runOnMainSync(
        () -> {
          activity.second.setText("xx");
          activity.second.requestFocus();
          activity.second.setSelection(2);
        });
    awaitSelection(2, 2);
    i.runOnMainSync(
        () -> {
          assertNull(RelayAccessibilityService.connected().captureTarget());
          RelayAccessibilityService.Field target = service.captureTarget(name -> false);
          assertNotNull(target);
          assertTrue(target.selectionStart == 2 && target.selectionEnd == 2);
          assertEquals(activity.getPackageName(), target.packageName);
          activity.second.setSelection(0, 2);
        });
    awaitSelection(0, 2);
    i.runOnMainSync(
        () -> {
          RelayAccessibilityService.Field selected = service.captureTarget(name -> false);
          assertNotNull(selected);
          assertTrue(selected.selectionStart == 0 && selected.selectionEnd == 2);
          android.view.accessibility.AccessibilityNodeInfo node =
              activity.second.createAccessibilityNodeInfo();
          assertTrue(RelayAccessibilityService.eligible(node, name -> false));
          assertFalse(RelayAccessibilityService.eligible(node, name -> true));
        });
    i.runOnMainSync(
        () ->
            activity
                .getSystemService(InputMethodManager.class)
                .hideSoftInputFromWindow(activity.second.getWindowToken(), 0));
    await(() -> !RelayAccessibilityService.connected().state().keyboardVisible);
    assertFalse(RelayAccessibilityService.connected().state().eligibleFieldFocused);
    java.util.concurrent.atomic.AtomicInteger notifications =
        new java.util.concurrent.atomic.AtomicInteger();
    RelayAccessibilityService.Listener listener = notifications::incrementAndGet;
    RelayAccessibilityService.addListener(listener);
    try {
      i.runOnMainSync(
          () -> {
            for (int count = 0; count < 100; count++) {
              android.view.accessibility.AccessibilityEvent event =
                  android.view.accessibility.AccessibilityEvent.obtain(
                      android.view.accessibility.AccessibilityEvent.TYPE_VIEW_FOCUSED);
              service.onAccessibilityEvent(event);
              event.recycle();
            }
          });
      Thread.sleep(300);
      assertTrue(notifications.get() == 0);
    } finally {
      RelayAccessibilityService.removeListener(listener);
    }
    i.runOnMainSync(() -> activity.password.requestFocus());
    await(() -> RelayAccessibilityService.connected().state().eligibleFieldFocused == false);
    for (android.widget.EditText secret :
        new android.widget.EditText[] {activity.visiblePassword, activity.numericPassword}) {
      i.runOnMainSync(
          () -> {
            activity.second.requestFocus();
          });
      await(() -> RelayAccessibilityService.connected().state().relayFieldFocused);
      i.runOnMainSync(() -> secret.requestFocus());
      await(() -> !RelayAccessibilityService.connected().state().eligibleFieldFocused);
      i.runOnMainSync(() -> assertNull(RelayAccessibilityService.connected().captureTarget()));
    }
    i.runOnMainSync(() -> activity.finish());
    i.waitForIdleSync();
    shell("settings put secure enabled_accessibility_services null");
    shell("settings put secure accessibility_enabled 0");
    await(() -> RelayAccessibilityService.connected() == null);
    assertTrue(
        RelayAccessibilityService.setupState(i.getTargetContext())
            == RelayAccessibilityService.SetupState.NOT_ENABLED);
    Thread.sleep(300);
    assertNull(RelayAccessibilityService.connected());
    i.runOnMainSync(
        () ->
            assertNotNull(find(settings.getWindow().getDecorView(), "Accessibility not enabled")));
  }
}
