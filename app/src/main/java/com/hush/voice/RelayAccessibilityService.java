package com.hush.voice;

import android.accessibilityservice.AccessibilityService;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.provider.Settings;
import android.view.Display;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import java.util.concurrent.CopyOnWriteArraySet;

/** Main-thread service API. Snapshots contain metadata only, never editor text. */
public final class RelayAccessibilityService extends AccessibilityService {
  public enum SetupState {
    NOT_ENABLED,
    ENABLED_NOT_CONNECTED,
    CONNECTED
  }

  public interface Listener {
    void onAccessibilityChanged();
  }

  private static final CopyOnWriteArraySet<Listener> listeners = new CopyOnWriteArraySet<>();
  private static volatile RelayAccessibilityService instance;
  private volatile State state = new State(false, -1, null);
  private WindowManager overlay;
  // Package-private seam for the in-process instrumentation fixture. Production uses own package.
  java.util.function.Predicate<CharSequence> ownPackage =
      name -> getPackageName().contentEquals(name);

  public static final class Field {
    public final String packageName, viewId;
    public final int windowId, selectionStart, selectionEnd;
    public final String uniqueId;

    private Field(AccessibilityNodeInfo node) {
      packageName = node.getPackageName().toString();
      viewId = node.getViewIdResourceName();
      windowId = node.getWindowId();
      selectionStart = node.getTextSelectionStart();
      selectionEnd = node.getTextSelectionEnd();
      // Keep only an opaque identity: a node copy would retain its text payload.
      uniqueId = android.os.Build.VERSION.SDK_INT >= 33 ? node.getUniqueId() : null;
    }
  }

  public static final class State {
    public final boolean keyboardVisible;

    /** Screen-coordinate top edge; -1 when unavailable or hidden. */
    public final int keyboardTop;

    public final Field field;

    private State(boolean visible, int top, Field field) {
      keyboardVisible = visible;
      keyboardTop = top;
      this.field = field;
    }
  }

  public static RelayAccessibilityService connected() {
    return instance;
  }

  public State state() {
    return state;
  }

  public static void addListener(Listener listener) {
    listeners.add(listener);
  }

  public static void removeListener(Listener listener) {
    listeners.remove(listener);
  }

  private static void notifyListeners() {
    for (Listener listener : listeners) listener.onAccessibilityChanged();
  }

  public static SetupState setupState(Context context) {
    String enabled =
        Settings.Secure.getString(
            context.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
    ComponentName own = new ComponentName(context, RelayAccessibilityService.class);
    boolean found = false;
    if (enabled != null)
      for (String entry : enabled.split(":")) {
        if (own.equals(ComponentName.unflattenFromString(entry))) found = true;
      }
    if (!found
        || Settings.Secure.getInt(
                context.getContentResolver(), Settings.Secure.ACCESSIBILITY_ENABLED, 0)
            != 1) return SetupState.NOT_ENABLED;
    return instance == null ? SetupState.ENABLED_NOT_CONNECTED : SetupState.CONNECTED;
  }

  @Override
  protected void onServiceConnected() {
    instance = this;
    refresh();
  }

  @Override
  public void onAccessibilityEvent(AccessibilityEvent event) {
    refresh();
  }

  private void refresh() {
    boolean visible = false;
    int top = -1;
    for (AccessibilityWindowInfo window : getWindows()) {
      if (window.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
        Rect bounds = new Rect();
        window.getBoundsInScreen(bounds);
        if (!bounds.isEmpty()) {
          visible = true;
          top = top < 0 ? bounds.top : Math.min(top, bounds.top);
        }
      }
    }
    Field field = null;
    AccessibilityNodeInfo root = getRootInActiveWindow();
    if (root != null) {
      AccessibilityNodeInfo focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
      if (focused != null
          && focused.isEditable()
          && !focused.isPassword()
          && focused.getPackageName() != null
          && !ownPackage.test(focused.getPackageName())) field = new Field(focused);
    }
    state = new State(visible, top, field);
    notifyListeners();
  }

  /** Valid only for this connected service lifetime; remove owned views on disconnect. */
  public WindowManager overlayWindowManager() {
    if (instance != this) throw new IllegalStateException("Accessibility service disconnected");
    if (overlay == null) {
      Display display = getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
      overlay =
          createDisplayContext(display)
              .createWindowContext(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, null)
              .getSystemService(WindowManager.class);
    }
    return overlay;
  }

  private void disconnect() {
    if (instance != this) return;
    instance = null;
    overlay = null;
    state = new State(false, -1, null);
    notifyListeners();
  }

  @Override
  public boolean onUnbind(Intent intent) {
    disconnect();
    return super.onUnbind(intent);
  }

  @Override
  public void onDestroy() {
    disconnect();
    super.onDestroy();
  }

  @Override
  public void onInterrupt() {}
}
