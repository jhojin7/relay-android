package com.hush.voice;

import android.accessibilityservice.AccessibilityService;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.view.Display;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArraySet;

/** Main-thread service API. Continuous state contains no editor text. */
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
  private volatile State state = new State(false, -1, false, false);
  private WindowManager overlay;
  private FloatingDictationButton floating;
  private long inputGeneration;

  long inputGeneration() {
    return inputGeneration;
  }

  private final CopyOnWriteArraySet<Runnable> inputListeners = new CopyOnWriteArraySet<>();

  void addInputListener(Runnable listener) {
    inputListeners.add(listener);
  }

  void removeInputListener(Runnable listener) {
    inputListeners.remove(listener);
  }

  private void inputChanged() {
    for (Runnable listener : inputListeners) listener.run();
  }

  @Override
  @android.annotation.TargetApi(33)
  public android.accessibilityservice.InputMethod onCreateInputMethod() {
    return new android.accessibilityservice.InputMethod(this) {
      @Override
      public void onStartInput(android.view.inputmethod.EditorInfo info, boolean restarting) {
        super.onStartInput(info, restarting);
        inputGeneration++;
        handler.post(() -> inputChanged());
      }
    };
  }

  private final Handler handler = new Handler(Looper.getMainLooper());
  private long refreshAt = Long.MAX_VALUE;
  private final Runnable refreshPending =
      () -> {
        refreshAt = Long.MAX_VALUE;
        if (instance == this) refresh();
      };
  private final java.util.function.Predicate<CharSequence> ownPackage =
      name -> getPackageName().contentEquals(name);

  public static final class Field {
    public final String packageName, viewId;
    public final int windowId, selectionStart, selectionEnd;
    // Framework hash uses source-node identity and window id, without retaining node payloads.
    private final int sourceIdentity, inputType;
    public final String uniqueId;

    private Field(AccessibilityNodeInfo node) {
      packageName = node.getPackageName().toString();
      viewId = node.getViewIdResourceName();
      windowId = node.getWindowId();
      sourceIdentity = node.hashCode();
      inputType = node.getInputType();
      selectionStart = node.getTextSelectionStart();
      selectionEnd = node.getTextSelectionEnd();
      // Some native/custom editors have no uniqueId; retain the framework source hash too.
      uniqueId = android.os.Build.VERSION.SDK_INT >= 33 ? node.getUniqueId() : null;
    }

    @Override
    public boolean equals(Object value) {
      if (!(value instanceof Field other)) return false;
      return sourceIdentity == other.sourceIdentity
          && inputType == other.inputType
          && windowId == other.windowId
          && selectionStart == other.selectionStart
          && selectionEnd == other.selectionEnd
          && Objects.equals(packageName, other.packageName)
          && Objects.equals(viewId, other.viewId)
          && Objects.equals(uniqueId, other.uniqueId);
    }

    @Override
    public int hashCode() {
      return Objects.hash(
          packageName,
          viewId,
          windowId,
          sourceIdentity,
          inputType,
          selectionStart,
          selectionEnd,
          uniqueId);
    }
  }

  public static final class State {
    public final boolean keyboardVisible;

    /** Screen-coordinate top edge; -1 when unavailable or hidden. */
    public final int keyboardTop;

    public final boolean eligibleFieldFocused, relayFieldFocused;

    private State(boolean visible, int top, boolean eligible, boolean own) {
      keyboardVisible = visible;
      keyboardTop = top;
      eligibleFieldFocused = eligible;
      relayFieldFocused = own;
    }

    @Override
    public boolean equals(Object value) {
      if (!(value instanceof State other)) return false;
      return keyboardVisible == other.keyboardVisible
          && keyboardTop == other.keyboardTop
          && eligibleFieldFocused == other.eligibleFieldFocused
          && relayFieldFocused == other.relayFieldFocused;
    }

    @Override
    public int hashCode() {
      return Objects.hash(keyboardVisible, keyboardTop, eligibleFieldFocused, relayFieldFocused);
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

  static void notifyListeners() {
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
    floating = new FloatingDictationButton(this);
    notifyListeners();
  }

  @Override
  public void onAccessibilityEvent(AccessibilityEvent event) {
    if (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) return;
    scheduleRefresh(75);
  }

  void refreshSoon() {
    scheduleRefresh(0);
  }

  private void scheduleRefresh(long delay) {
    long at = android.os.SystemClock.uptimeMillis() + delay;
    if (at >= refreshAt) return;
    handler.removeCallbacks(refreshPending);
    refreshAt = at;
    handler.postAtTime(refreshPending, at);
  }

  static boolean ownApplicationWindow(
      int type, boolean active, boolean focused, CharSequence name, CharSequence own) {
    return type == AccessibilityWindowInfo.TYPE_APPLICATION
        && (active || focused)
        && name != null
        && own.toString().contentEquals(name);
  }

  private void refresh() {
    boolean visible = false;
    int top = -1;
    boolean ownApplication = false;
    for (AccessibilityWindowInfo window : getWindows()) {
      if (window.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
        Rect bounds = new Rect();
        window.getBoundsInScreen(bounds);
        if (!bounds.isEmpty()) {
          visible = true;
          top = top < 0 ? bounds.top : Math.min(top, bounds.top);
        }
      }
      if (window.getType() == AccessibilityWindowInfo.TYPE_APPLICATION
          && (window.isActive() || window.isFocused())) {
        AccessibilityNodeInfo root = window.getRoot();
        ownApplication |=
            ownApplicationWindow(
                window.getType(),
                window.isActive(),
                window.isFocused(),
                root == null ? null : root.getPackageName(),
                getPackageName());
        recycle(root);
      }
      if (android.os.Build.VERSION.SDK_INT < 33) window.recycle();
    }
    AccessibilityNodeInfo focused = focusedInput();
    boolean own =
        focused != null
            && focused.getPackageName() != null
            && ownPackage.test(focused.getPackageName());
    State next = new State(visible, top, eligible(focused), own);
    recycle(focused);
    if (ownApplication) next = new State(visible, top, false, true);
    // Poll only for the enabled keyboard entry point; event refreshes can preempt this.
    if (visible && Prefs.get(this).getBoolean("floating_button", true)) scheduleRefresh(150);
    if (!next.equals(state)) {
      state = next;
      notifyListeners();
    }
    inputChanged();
  }

  private AccessibilityNodeInfo focusedInput() {
    return findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
  }

  private static void recycle(AccessibilityNodeInfo node) {
    if (node != null && android.os.Build.VERSION.SDK_INT < 33) node.recycle();
  }

  private boolean eligible(AccessibilityNodeInfo node) {
    return eligible(node, ownPackage);
  }

  static boolean eligible(
      AccessibilityNodeInfo node, java.util.function.Predicate<CharSequence> ownPackage) {
    return node != null
        && node.isEditable()
        && !password(node)
        && node.getPackageName() != null
        && !ownPackage.test(node.getPackageName());
  }

  static boolean password(AccessibilityNodeInfo node) {
    if (node.isPassword()) return true;
    int type = node.getInputType();
    int inputClass = type & InputType.TYPE_MASK_CLASS;
    int variation = type & InputType.TYPE_MASK_VARIATION;
    return (inputClass == InputType.TYPE_CLASS_TEXT
            && (variation == InputType.TYPE_TEXT_VARIATION_PASSWORD
                || variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                || variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD))
        || (inputClass == InputType.TYPE_CLASS_NUMBER
            && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD);
  }

  /** Capture only at explicit dictation invocation; never retained by continuous state. */
  public Field captureTarget() {
    return captureTarget(ownPackage);
  }

  Field captureTarget(java.util.function.Predicate<CharSequence> excludedPackage) {
    if (instance != this) return null;
    AccessibilityNodeInfo node = focusedInput();
    try {
      // Selection may have changed since the last subscribed focus/window event.
      if (node == null || !node.refresh() || !windowFocused(node.getWindowId())) return null;
      return eligible(node, excludedPackage) ? new Field(node) : null;
    } finally {
      recycle(node);
    }
  }

  private boolean windowFocused(int id) {
    boolean focused = false;
    for (AccessibilityWindowInfo window : getWindows()) {
      if (window.getId() == id && window.isFocused()) focused = true;
      if (android.os.Build.VERSION.SDK_INT < 33) window.recycle();
    }
    return focused;
  }

  /** Checks the live editor, including selection, immediately before a single dispatch. */
  boolean paste(Field target, String text) {
    return paste(target, text, ownPackage);
  }

  boolean paste(
      Field target, String text, java.util.function.Predicate<CharSequence> excludedPackage) {
    if (android.os.Build.VERSION.SDK_INT < 33 || instance != this || target == null) return false;
    android.accessibilityservice.InputMethod.AccessibilityInputConnection connection;
    try {
      Field current = captureTarget(excludedPackage);
      if (!target.equals(current) || getInputMethod() == null) return false;
      android.view.inputmethod.EditorInfo info = getInputMethod().getCurrentInputEditorInfo();
      if (info == null || !target.packageName.equals(info.packageName)) return false;
      connection = getInputMethod().getCurrentInputConnection();
      if (connection == null) return false;
    } catch (RuntimeException beforeDispatch) {
      return false;
    }
    // commitText has no success result. Only an exception from dispatch is uncertain.
    try {
      connection.commitText(text, 1, null);
    } catch (RuntimeException failure) {
      throw new UncertainDispatch(failure);
    }
    return true;
  }

  static final class UncertainDispatch extends RuntimeException {
    UncertainDispatch(RuntimeException cause) {
      super(cause);
    }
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
    handler.removeCallbacks(refreshPending);
    refreshAt = Long.MAX_VALUE;
    if (floating != null) {
      floating.close();
      floating = null;
    }
    instance = null;
    overlay = null;
    state = new State(false, -1, false, false);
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
