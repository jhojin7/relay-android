package com.hush.voice;

import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.FrameLayout;

/** Service-lifetime keyboard entry point; never owns recording or retains an editor. */
final class FloatingDictationButton {
  private final RelayAccessibilityService service;
  private final WindowManager windows;
  private final SharedPreferences preferences;
  private final FrameLayout button;
  private final WindowManager.LayoutParams params;
  private final RelayAccessibilityService.Listener changes = this::update;
  private final SharedPreferences.OnSharedPreferenceChangeListener preferenceChanges =
      (prefs, key) -> {
        if (key == null || "floating_button".equals(key)) {
          refreshPreference();
          update();
        }
      };
  private float downX, downY, initialOffset, offset, maxOffset;
  private boolean dragging, closed;

  FloatingDictationButton(RelayAccessibilityService service) {
    this.service = service;
    windows = service.overlayWindowManager();
    preferences = Prefs.get(service);
    offset = preferences.getFloat("floating_button_offset", 0);
    button = new FrameLayout(service);
    button.setContentDescription("Start dictation");
    button.setAccessibilityDelegate(
        new android.view.View.AccessibilityDelegate() {
          @Override
          public void onInitializeAccessibilityNodeInfo(
              android.view.View host, android.view.accessibility.AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(host, info);
            info.setClassName("android.widget.Button");
          }
        });
    button.setAlpha(.88f);
    button.setBackground(
        new RippleDrawable(
            ColorStateList.valueOf(0x22000000),
            Ui.pill(service, Ui.surfaceVariant(service)),
            null));
    button.addView(
        new Ui.Icon(service, "mic", Ui.onSurface(service)),
        new FrameLayout.LayoutParams(Ui.dp(service, 24), Ui.dp(service, 24), Gravity.CENTER));
    button.setOnClickListener(
        v -> {
          // Re-check live focus, including passwords/own windows, at the user's invocation.
          if (RecordingService.current == null && service.captureTarget() != null) {
            hide();
            RecordingService.invoke(service);
          }
        });
    int size = Ui.dp(service, 48);
    params =
        new WindowManager.LayoutParams(
            size,
            size,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT);
    params.gravity = Gravity.TOP | Gravity.RIGHT;
    params.setFitInsetsTypes(0);
    button.setOnTouchListener(
        (view, event) -> {
          switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
              downX = event.getRawX();
              downY = event.getRawY();
              initialOffset = offset;
              dragging = false;
              return true;
            case MotionEvent.ACTION_MOVE:
              float distance = downY - event.getRawY();
              if (Math.hypot(event.getRawX() - downX, distance)
                  > ViewConfiguration.get(service).getScaledTouchSlop()) dragging = true;
              if (dragging) {
                float density = service.getResources().getDisplayMetrics().density;
                offset = Math.max(0, Math.min(initialOffset + distance / density, maxOffset));
                position();
              }
              return true;
            case MotionEvent.ACTION_UP:
              if (dragging) preferences.edit().putFloat("floating_button_offset", offset).apply();
              else if (event.getX() >= 0
                  && event.getX() < view.getWidth()
                  && event.getY() >= 0
                  && event.getY() < view.getHeight()) view.performClick();
              return true;
            case MotionEvent.ACTION_CANCEL:
              offset = initialOffset;
              position();
              dragging = false;
              return true;
            default:
              return false;
          }
        });
    RelayAccessibilityService.addListener(changes);
    preferences.registerOnSharedPreferenceChangeListener(preferenceChanges);
    update();
  }

  private void refreshPreference() {
    service.refreshSoon();
  }

  private void update() {
    if (closed) return;
    RelayAccessibilityService.State state = service.state();
    if (RelayAccessibilityService.connected() != service
        || !preferences.getBoolean("floating_button", true)
        || !state.keyboardVisible
        || state.keyboardTop < 0
        || !state.eligibleFieldFocused
        || state.relayFieldFocused
        || RecordingService.current != null) {
      hide();
      return;
    }
    try {
      if (!position()) return;
      if (!button.isAttachedToWindow()) windows.addView(button, params);
    } catch (RuntimeException unavailable) {
      // Rebinding or display removal can invalidate an overlay token.
      hide();
    }
  }

  static int positionY(int base, int min, float offset, float density) {
    if (base < min) return -1;
    float clamped = Math.max(0, Math.min(offset, (base - min) / density));
    return base - Math.round(clamped * density);
  }

  private boolean position() {
    android.view.WindowMetrics metrics = windows.getCurrentWindowMetrics();
    Rect bounds = metrics.getBounds();
    android.graphics.Insets safe =
        metrics
            .getWindowInsets()
            .getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars()
                    | WindowInsets.Type.displayCutout()
                    | WindowInsets.Type.systemGestures());
    int gap = Ui.dp(service, 8);
    int base = service.state().keyboardTop - params.height - gap;
    int min = bounds.top + safe.top + gap;
    float density = service.getResources().getDisplayMetrics().density;
    maxOffset = Math.max(0, (base - min) / density);
    int y = positionY(base, min, offset, density);
    if (y < 0) {
      hide();
      return false;
    }
    params.x = safe.right + gap;
    params.y = y - bounds.top;
    if (button.isAttachedToWindow()) windows.updateViewLayout(button, params);
    return true;
  }

  private void hide() {
    if (button.isAttachedToWindow()) windows.removeViewImmediate(button);
  }

  void close() {
    closed = true;
    RelayAccessibilityService.removeListener(changes);
    preferences.unregisterOnSharedPreferenceChangeListener(preferenceChanges);
    hide();
  }
}
