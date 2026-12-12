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
  private boolean closed, terminal, capturing, resolving;
  private TranscriptDraft draft;
  RecordingEditor editor;
  private WindowManager.LayoutParams editorParams;
  private Runnable pasteAttempt;
  private Runnable pasteTimeout;
  private final Runnable persistPendingEdit =
      () -> {
        if (editor != null && draft != null && !closed && !resolving) persistEditor();
      };
  private long readyAt;
  private int countdown;
  private final Runnable countdownTick =
      new Runnable() {
        @Override
        public void run() {
          if (closed || terminal || resolving || draft == null || countdown == 0) return;
          float fraction =
              Math.min(1f, (SystemClock.elapsedRealtime() - readyAt) / (float) countdown);
          pill.progress(fraction);
          if (fraction >= 1) confirm();
          else handler.postDelayed(this, 16);
        }
      };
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
    pill = new RecordingPill(context, this::stop, this::discard);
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
    if (editor != null) {
      WindowInsets insets = editor.getRootWindowInsets();
      if (insets != null)
        bottom = Math.max(bottom, insets.getInsets(WindowInsets.Type.ime()).bottom);
      int y = bottom + Ui.dp(context, 12);
      if (editorParams.y != y && editor.isAttachedToWindow()) {
        editorParams.y = y;
        windows.updateViewLayout(editor, editorParams);
      }
    }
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
      draft.resolve(draft.finalText());
      return;
    }
    if (this.draft != null) return;
    this.draft = draft;
    capturing = false;
    handler.removeCallbacks(tick);
    countdown = Prefs.countdownMillis(context);
    readyAt = SystemClock.elapsedRealtime();
    // Keep the target editor and its input connection focused throughout Ready.
    pill.ready(
        draft.finalText(),
        this::confirm,
        this::beginEditing,
        this::saveWithoutPaste,
        this::pauseCountdown);
    if (countdown == 0) pill.pauseCountdown();
    else countdownTick.run();
  }

  private void pauseCountdown() {
    countdown = 0;
    handler.removeCallbacks(countdownTick);
    pill.pauseCountdown();
  }

  void beginEditing() {
    if (closed || terminal || resolving || draft == null || editor != null) return;
    pauseCountdown();
    editor =
        new RecordingEditor(
            context,
            draft.finalText(),
            this::persistEdit,
            this::confirm,
            this::discard,
            this::saveWithoutPaste);
    editorParams =
        new WindowManager.LayoutParams(
            Math.min(
                Ui.dp(context, 400),
                windows.getCurrentWindowMetrics().getBounds().width() - Ui.dp(context, 24)),
            -2,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT);
    editorParams.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
    editorParams.softInputMode =
        WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE;
    editorParams.setFitInsetsTypes(0);
    editor.setOnApplyWindowInsetsListener(
        (view, insets) -> {
          view.post(this::position);
          return insets;
        });
    windows.removeViewImmediate(pill);
    windows.addView(editor, editorParams);
    editor.input.requestFocus();
    position();
  }

  private void persistEdit(String text) {
    if (draft == null || closed || resolving) return;
    handler.removeCallbacks(persistPendingEdit);
    handler.postDelayed(persistPendingEdit, 400);
  }

  private boolean persistEditor() {
    handler.removeCallbacks(persistPendingEdit);
    if (editor == null) return true;
    try {
      draft.edit(editor.input.getText().toString());
      return true;
    } catch (RuntimeException failure) {
      editor.saveFailed();
      return false;
    }
  }

  private void removeEditor() {
    if (editor == null) return;
    if (editor.isAttachedToWindow()) windows.removeViewImmediate(editor);
    editor = null;
    if (!closed && !pill.isAttachedToWindow()) windows.addView(pill, params);
    position();
  }

  void confirm() {
    if (closed || terminal || resolving || draft == null) return;
    if (editor != null && editor.input.getText().toString().trim().isEmpty()) return;
    if (!persistEditor()) return;
    pill.label(draft.finalText());
    resolving = true; // Set BEFORE scheduling or dispatching: countdown and ✓ can race.
    handler.removeCallbacks(countdownTick);
    pill.resolving();
    boolean restoringEditor = editor != null;
    long previousInput = accessibility.inputGeneration();
    removeEditor();
    if (closed) return;
    long invocation = generation;
    // Focus and accessibility input-start callbacks drive restoration. A deadline handles
    // missing/changed targets without polling or ever retaining the overlay connection.
    pasteAttempt =
        () -> {
          if (closed || terminal || invocation != generation || draft == null) return;
          if (restoringEditor && accessibility.inputGeneration() <= previousInput) return;
          try {
            if (accessibility.paste(target, draft.finalText())) {
              stopWaitingForPaste();
              resolveReady("Pasted");
            }
          } catch (RelayAccessibilityService.UncertainDispatch uncertainDispatch) {
            stopWaitingForPaste();
            resolveReady("Saved");
          }
        };
    pasteTimeout =
        () -> {
          if (closed || terminal || invocation != generation || draft == null) return;
          stopWaitingForPaste();
          String message = "Copied";
          try {
            Prefs.copy(context, draft.finalText());
          } catch (RuntimeException clipboardUnavailable) {
            message = "Saved · Couldn't copy";
          }
          resolveReady(message);
        };
    accessibility.addInputListener(pasteAttempt);
    handler.post(pasteAttempt);
    handler.postDelayed(
        pasteTimeout, target != null && android.os.Build.VERSION.SDK_INT >= 33 ? 1000 : 0);
  }

  private void stopWaitingForPaste() {
    if (pasteAttempt != null) {
      accessibility.removeInputListener(pasteAttempt);
      handler.removeCallbacks(pasteAttempt);
      pasteAttempt = null;
    }
    if (pasteTimeout != null) {
      handler.removeCallbacks(pasteTimeout);
      pasteTimeout = null;
    }
  }

  void saveWithoutPaste() {
    if (closed || terminal || resolving || draft == null) return;
    if (!persistEditor()) return;
    resolving = true;
    handler.removeCallbacks(countdownTick);
    removeEditor();
    if (closed) return;
    resolveReady("Saved");
  }

  private void resolveReady(String message) {
    TranscriptDraft pending = draft;
    draft = null;
    try {
      if (pending.resolve(pending.finalText()) <= 0 && !"Pasted".equals(message)) {
        finishBriefly("Recording is no longer pending");
        return;
      }
      finishBriefly(message);
    } catch (RuntimeException failure) {
      finishBriefly("Couldn't save. Draft kept in Relay");
    }
  }

  @Override
  public void error(String message) {
    error(message, DictationEngine.Failure.GENERAL);
  }

  @Override
  public void error(String message, DictationEngine.Failure failure) {
    // A draft already in Ready (e.g. partial system speech before a late error) stays usable.
    if (!closed && !terminal && draft == null)
      finishBriefly(
          failure == DictationEngine.Failure.TRANSCRIPTION_AUDIO_KEPT
              ? "Transcription failed · Audio kept"
              : message);
  }

  private void finishBriefly(String message) {
    removeEditor();
    terminal = true;
    capturing = false;
    handler.removeCallbacks(tick);
    pill.terminal(message);
    params.flags =
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;
    if (pill.isAttachedToWindow()) windows.updateViewLayout(pill, params);
    long invocation = generation;
    handler.postDelayed(
        () -> {
          if (invocation == generation) close();
        },
        1600);
  }

  void stop() {
    if (closed) return;
    if (draft != null || terminal) close();
    else engine.stop();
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
    if (resolving) return;
    if (draft != null) {
      TranscriptDraft pending = draft;
      draft = null;
      try {
        pending.discard();
      } catch (RuntimeException failure) {
        error("Couldn't discard. Draft kept in Relay");
        return;
      }
    }
    engine.cancel();
    close();
  }

  void close() {
    if (closed) return;
    stopWaitingForPaste();
    if (draft != null) {
      if (editor != null) {
        try {
          draft.edit(editor.input.getText().toString());
        } catch (RuntimeException failure) {
          /* The prior durable correction remains recoverable. */
        }
      }
      TranscriptDraft pending = draft;
      draft = null;
      try {
        pending.resolve(pending.finalText());
      } catch (RuntimeException failure) {
        /* Durable draft remains recoverable, without paste. */
      }
    }
    closed = true;
    if (editor != null && editor.isAttachedToWindow()) windows.removeViewImmediate(editor);
    editor = null;
    generation++;
    handler.removeCallbacksAndMessages(null);
    RelayAccessibilityService.removeListener(changes);
    // Only explicit discard deletes audio; detached cloud jobs finish into Notes.
    engine.close();
    if (pill.isAttachedToWindow()) windows.removeViewImmediate(pill);
    finished.run();
  }
}
