package com.hush.voice;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Compact, non-editing capture surface. The waveform only contains microphone levels. */
final class RecordingPill extends LinearLayout {
  private final LinearLayout body;
  private final View stop;
  private final Runnable stopRecording;
  private final TextView label;
  private final View dot;
  private final Meter meter;
  private final View cancel;
  private View edit, confirm;
  private float progress;
  private boolean showProgress;
  private Runnable dismiss, pause;
  private float downX, downY;

  RecordingPill(Context context, Runnable stopRecording, Runnable discard) {
    super(context);
    this.stopRecording = stopRecording;
    setGravity(Gravity.CENTER_VERTICAL);
    setOrientation(HORIZONTAL);
    Ui.pad(this, Ui.GAP, 4, 4);
    setBackground(Ui.shape(context, Ui.surface(context), 32));
    setElevation(Ui.dp(context, 8));
    body = Ui.row(context);
    addView(body, new LayoutParams(-2, Ui.dp(context, 48)));
    dot = new View(context);
    dot.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    dot.setBackground(Ui.shape(context, 0xffd93025, 8));
    body.addView(dot, new LayoutParams(Ui.dp(context, 8), Ui.dp(context, 8)));
    meter = new Meter(context);
    LayoutParams waveform = new LayoutParams(Ui.dp(context, 76), Ui.dp(context, 36));
    waveform.setMargins(Ui.dp(context, Ui.GAP), 0, Ui.dp(context, Ui.GAP), 0);
    body.addView(meter, waveform);
    label = Ui.text(context, "00:00", 16, Ui.onSurface(context));
    label.setMaxWidth(Ui.dp(context, 240));
    label.setSingleLine(true);
    label.setEllipsize(android.text.TextUtils.TruncateAt.END);
    label.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
    body.addView(label, new LayoutParams(-2, -2));
    stop = Ui.iconButton(context, "stop", "Stop recording", true, stopRecording);
    addAction(stop, Ui.SECTION_GAP);
    cancel = Ui.iconButton(context, "close", "Discard recording", false, discard);
    addAction(cancel, Ui.GAP);
  }

  private void addAction(View button, int gap) {
    LayoutParams params = (LayoutParams) button.getLayoutParams();
    params.setMarginStart(Ui.dp(getContext(), gap));
    addView(button, params);
  }

  void ready(String text, Runnable paste, Runnable editAction, Runnable save, Runnable pause) {
    recording(false);
    label(text);
    label.setMaxWidth(Ui.dp(getContext(), 160));
    label.setOnClickListener(v -> editAction.run());
    label.setContentDescription("Edit transcript: " + text);
    edit = Ui.iconButton(getContext(), "edit", "Edit transcript", false, editAction);
    confirm = Ui.iconButton(getContext(), "check", "Paste transcript", false, paste);
    addAction(edit, Ui.GAP);
    addAction(confirm, Ui.GAP);
    showProgress = true;
    // Draw the fill along the bottom edge without taking space from the transcript.
    setWillNotDraw(false);
    dismiss = save;
    this.pause = pause;
  }

  void progress(float fraction) {
    progress = fraction;
    invalidate();
  }

  void pauseCountdown() {
    showProgress = false;
    invalidate();
    confirm.setContentDescription("Paste transcript");
  }

  @Override
  protected void onDraw(Canvas canvas) {
    super.onDraw(canvas);
    if (!showProgress) return;
    Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    paint.setColor(Ui.primary(getContext()));
    float inset = Ui.dp(getContext(), 20);
    canvas.drawRect(
        inset,
        getHeight() - Ui.dp(getContext(), 4),
        inset + (getWidth() - 2 * inset) * progress,
        getHeight(),
        paint);
  }

  @Override
  public boolean dispatchTouchEvent(android.view.MotionEvent event) {
    if (event.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) {
      if (pause != null) pause.run();
      downX = event.getX();
      downY = event.getY();
    } else if (event.getActionMasked() == android.view.MotionEvent.ACTION_UP
        && dismiss != null
        && Math.hypot(event.getX() - downX, event.getY() - downY) > Ui.dp(getContext(), 64)) {
      android.view.MotionEvent cancel = android.view.MotionEvent.obtain(event);
      cancel.setAction(android.view.MotionEvent.ACTION_CANCEL);
      super.dispatchTouchEvent(cancel);
      cancel.recycle();
      dismiss.run();
      return true;
    }
    return super.dispatchTouchEvent(event);
  }

  void recording(boolean active) {
    dot.setVisibility(active ? VISIBLE : GONE);
    meter.setVisibility(active ? VISIBLE : GONE);
    stop.setVisibility(active ? VISIBLE : GONE);
    // Without Stop, ✕ is the first action and needs the label-to-buttons gap.
    LayoutParams cancelParams = (LayoutParams) cancel.getLayoutParams();
    int gap = Ui.dp(getContext(), active ? Ui.GAP : Ui.SECTION_GAP);
    if (cancelParams.getMarginStart() != gap) {
      cancelParams.setMarginStart(gap);
      cancel.requestLayout();
    }
    body.setOnClickListener(active ? v -> stopRecording.run() : null);
    body.setClickable(active);
    body.setFocusable(active);
    body.setContentDescription(active ? "Stop recording" : null);
    label.setImportantForAccessibility(
        active ? IMPORTANT_FOR_ACCESSIBILITY_NO : IMPORTANT_FOR_ACCESSIBILITY_AUTO);
  }

  void label(String text) {
    label.setText(text);
  }

  void level(float value) {
    meter.level(value);
  }

  void resolving() {
    cancel.setVisibility(GONE);
    if (edit != null) edit.setVisibility(GONE);
    if (confirm != null) confirm.setVisibility(GONE);
    label.setOnClickListener(null);
    label.setClickable(false);
    label.setContentDescription(null);
    dismiss = null;
    pause = null;
    showProgress = false;
    invalidate();
  }

  void terminal(String text) {
    recording(false);
    label(text);
    cancel.setVisibility(GONE);
    label.setOnClickListener(null);
    label.setContentDescription(null);
    if (edit != null) edit.setVisibility(GONE);
    if (confirm != null) confirm.setVisibility(GONE);
    showProgress = false;
    invalidate();
    dismiss = null;
    pause = null;
  }

  private static final class Meter extends View {
    private final float[] levels = new float[15];
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

    Meter(Context context) {
      super(context);
      setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    void level(float value) {
      System.arraycopy(levels, 1, levels, 0, levels.length - 1);
      levels[levels.length - 1] = Math.max(0, Math.min(1, value));
      invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
      paint.setColor(Ui.primary(getContext()));
      float step = (float) getWidth() / levels.length;
      for (int n = 0; n < levels.length; n++) {
        float height = Math.max(Ui.dp(getContext(), 2), levels[n] * getHeight());
        float x = n * step;
        canvas.drawRoundRect(
            x,
            (getHeight() - height) / 2,
            x + step * .55f,
            (getHeight() + height) / 2,
            step,
            step,
            paint);
      }
    }
  }
}
