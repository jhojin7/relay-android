package com.hush.voice;

import android.content.Context;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.WindowInsets;
import android.view.WindowManager;
import java.util.Locale;

/** One invocation. Closing invalidates every queued callback before disposing its engine. */
final class RecordingOverlay implements DictationEngine.Listener {
  interface EngineFactory {
    DictationController create(Context context, DictationEngine.Listener listener);
  }

  final RecordingPill pill;
  final RelayAccessibilityService.Field target;
  private final Context context;
  private final RelayAccessibilityService accessibility;
  private final WindowManager windows;
  private final DictationController engine;
  private final Runnable finished;
  private final Handler handler = new Handler(Looper.getMainLooper());
  private final RelayAccessibilityService.Listener changes = this::position;
  private final WindowManager.LayoutParams params;
  private boolean closed, terminal, capturing;
  private long generation = 1;
  private final long started = SystemClock.elapsedRealtime();
  private final Runnable tick =
      new Runnable() {
        public void run() {
          if (closed || !capturing) return;
          long seconds = (SystemClock.elapsedRealtime() - started) / 1000;
          pill.label(String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60));
          handler.postDelayed(this, 1000);
        }
      };

  RecordingOverlay(
      Context context,
      RelayAccessibilityService accessibility,
      RelayAccessibilityService.Field target,
      EngineFactory factory,
      Runnable finished) {
    this.context = context;
    this.accessibility = accessibility;
    this.target = target;
    this.finished = finished;
    windows = accessibility.overlayWindowManager();
    pill = new RecordingPill(context, this::discard);
    params =
        new WindowManager.LayoutParams(
            -2,
            -2,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT);
    params.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
    // Position against full display coordinates, including IME and navigation bar insets.
    params.setFitInsetsTypes(0);
    engine = factory.create(context, this);
  }

  void start() {
    windows.addView(pill, params);
    RelayAccessibilityService.addListener(changes);
    position();
    pill.post(this::position);
    engine.start(true);
  }

  private void position() {
    if (closed) return;
    if (RelayAccessibilityService.connected() != accessibility) {
      close();
      return;
    }
    android.view.WindowMetrics metrics = windows.getCurrentWindowMetrics();
    int bottom =
        metrics
            .getWindowInsets()
            .getInsetsIgnoringVisibility(
                WindowInsets.Type.navigationBars() | WindowInsets.Type.systemGestures())
            .bottom;
    WindowInsets attached = pill.getRootWindowInsets();
    if (attached != null)
      bottom =
          Math.max(
              bottom,
              attached.getInsetsIgnoringVisibility(
                      WindowInsets.Type.navigationBars() | WindowInsets.Type.systemGestures())
                  .bottom);
    RelayAccessibilityService.State state = accessibility.state();
    if (state.keyboardVisible && state.keyboardTop >= 0)
      bottom = Math.max(bottom, metrics.getBounds().bottom - state.keyboardTop);
    params.y = bottom + Ui.dp(context, 12);
    if (pill.isAttachedToWindow()) windows.updateViewLayout(pill, params);
  }

  @Override
  public void state(String text, boolean active) {
    if (closed || terminal) return;
    capturing = active;
    pill.recording(active);
    handler.removeCallbacks(tick);
    if (active) tick.run();
    else pill.label("Transcribing…");
  }

  @Override
  public void text(String text) {}

  @Override
  public void level(float value) {
    if (!closed && capturing) pill.level(value);
  }

  @Override
  public void saved(String text, long id, boolean provisional) {}

  @Override
  public void ready(TranscriptDraft draft, boolean provisional) {
    if (closed || terminal) {
      draft.resolve(draft.receivedText);
      return;
    }
    try {
      if (draft.resolve(draft.receivedText) <= 0) {
        error("Recording is no longer pending");
        return;
      }
      Prefs.copy(context, draft.receivedText);
      finishBriefly("Copied");
    } catch (RuntimeException failure) {
      error("Couldn't save. Draft kept in Relay");
    }
  }

  @Override
  public void error(String message) {
    error(message, DictationEngine.Failure.GENERAL);
  }

  @Override
  public void error(String message, DictationEngine.Failure failure) {
    if (!closed && !terminal)
      finishBriefly(
          failure == DictationEngine.Failure.TRANSCRIPTION_AUDIO_KEPT
              ? "Transcription failed · Audio kept"
              : message);
  }

  private void finishBriefly(String message) {
    terminal = true;
    capturing = false;
    handler.removeCallbacks(tick);
    pill.terminal(message);
    long invocation = generation;
    handler.postDelayed(
        () -> {
          if (invocation == generation) close();
        },
        1600);
  }

  void stop() {
    if (!closed && !terminal) engine.stop();
  }

  boolean finished() {
    return terminal || closed;
  }

  @Override
  public void interrupted() {
    close();
  }

  void discard() {
    if (closed || terminal) return;
    engine.cancel();
    close();
  }

  void close() {
    if (closed) return;
    closed = true;
    generation++;
    handler.removeCallbacksAndMessages(null);
    RelayAccessibilityService.removeListener(changes);
    // Only explicit discard deletes audio; detached cloud jobs finish into Notes.
    engine.close();
    if (pill.isAttachedToWindow()) windows.removeViewImmediate(pill);
    finished.run();
  }
}
