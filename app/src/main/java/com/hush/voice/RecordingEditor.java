package com.hush.voice;

import android.content.Context;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.function.Consumer;

/** The only focusable window in the pill flow. Never used as a paste target. */
final class RecordingEditor extends LinearLayout {
  final EditText input;
  private final Runnable save;
  private final TextView status;
  private View accept;
  private boolean swipeFromFrame;
  private float downX, downY;
  private BackHandler back;

  RecordingEditor(
      Context context,
      String text,
      Consumer<String> changed,
      Runnable confirm,
      Runnable discard,
      Runnable save) {
    super(context);
    this.save = save;
    setOrientation(VERTICAL);
    setPadding(Ui.dp(context, 12), Ui.dp(context, 8), Ui.dp(context, 12), Ui.dp(context, 8));
    setBackground(Ui.shape(context, Ui.surface(context), 24));
    setElevation(Ui.dp(context, 8));
    input =
        new EditText(context) {
          @Override
          public boolean onKeyPreIme(int keyCode, KeyEvent event) {
            if (keyCode == KeyEvent.KEYCODE_BACK) {
              if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) save.run();
              return true;
            }
            return super.onKeyPreIme(keyCode, event);
          }
        };
    input.setContentDescription("Transcript editor");
    input.setTextColor(Ui.onSurface(context));
    input.setBackgroundTintList(android.content.res.ColorStateList.valueOf(Ui.primary(context)));
    input.setTextSize(16);
    input.setInputType(
        android.text.InputType.TYPE_CLASS_TEXT
            | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
    input.setGravity(Gravity.TOP | Gravity.START);
    input.setMinLines(2);
    input.setMaxLines(5);
    input.setVerticalScrollBarEnabled(true);
    input.setText(text);
    input.setSelection(input.length());
    input.addTextChangedListener(
        new TextWatcher() {
          public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

          public void onTextChanged(CharSequence s, int start, int before, int count) {}

          public void afterTextChanged(Editable value) {
            updateAccept();
            changed.accept(value.toString());
          }
        });
    addView(input, new LayoutParams(-1, -2));
    LinearLayout actions = Ui.row(context);
    status = Ui.text(context, "", 13, Ui.muted(context));
    Ui.weighted(actions, status);
    View cancel = Ui.iconButton(context, "close", "Discard recording", false, discard);
    accept = Ui.iconButton(context, "check", "Paste transcript", false, confirm);
    LayoutParams cancelParams = (LayoutParams) cancel.getLayoutParams();
    cancelParams.setMarginStart(Ui.dp(context, Ui.SECTION_GAP));
    LayoutParams acceptParams = (LayoutParams) accept.getLayoutParams();
    acceptParams.setMarginStart(Ui.dp(context, Ui.GAP));
    actions.addView(cancel, cancelParams);
    actions.addView(accept, acceptParams);
    addView(actions);
    updateAccept();
    getViewTreeObserver()
        .addOnWindowFocusChangeListener(
            focused -> {
              if (focused)
                input.post(
                    () -> {
                      if (isAttachedToWindow() && hasWindowFocus())
                        context
                            .getSystemService(InputMethodManager.class)
                            .showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
                    });
            });
  }

  private void updateAccept() {
    boolean enabled = !input.getText().toString().trim().isEmpty();
    accept.setEnabled(enabled);
    accept.setAlpha(enabled ? 1f : 0.38f);
  }

  void saveFailed() {
    status.setText("Couldn't save. Try again.");
  }

  @Override
  protected void onAttachedToWindow() {
    super.onAttachedToWindow();
    if (android.os.Build.VERSION.SDK_INT >= 33) back = new BackHandler(this, save);
  }

  @Override
  protected void onDetachedFromWindow() {
    if (back != null) back.close();
    super.onDetachedFromWindow();
  }

  /** Keep API 33 callback construction off the Android 12/12L editor path. */
  @android.annotation.TargetApi(33)
  private static final class BackHandler {
    private final android.window.OnBackInvokedDispatcher dispatcher;
    private final android.window.OnBackInvokedCallback callback;

    BackHandler(android.view.View view, Runnable save) {
      dispatcher = view.findOnBackInvokedDispatcher();
      callback = save::run;
      if (dispatcher != null)
        dispatcher.registerOnBackInvokedCallback(
            android.window.OnBackInvokedDispatcher.PRIORITY_OVERLAY, callback);
    }

    void close() {
      if (dispatcher != null) dispatcher.unregisterOnBackInvokedCallback(callback);
    }
  }

  @Override
  public boolean dispatchKeyEvent(KeyEvent event) {
    if (event.getKeyCode() == KeyEvent.KEYCODE_BACK) {
      if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) save.run();
      return true;
    }
    return super.dispatchKeyEvent(event);
  }

  @Override
  public boolean dispatchTouchEvent(MotionEvent event) {
    if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
      downX = event.getX();
      downY = event.getY();
      android.graphics.Rect bounds = new android.graphics.Rect();
      input.getHitRect(bounds);
      swipeFromFrame = !bounds.contains((int) downX, (int) downY);
    } else if (swipeFromFrame
        && event.getActionMasked() == MotionEvent.ACTION_UP
        && Math.abs(event.getX() - downX) > Ui.dp(getContext(), 96)
        && Math.abs(event.getX() - downX) > Math.abs(event.getY() - downY) * 2) {
      // Horizontal dismissal leaves vertical dragging available to scroll the transcript.
      MotionEvent cancel = MotionEvent.obtain(event);
      cancel.setAction(MotionEvent.ACTION_CANCEL);
      super.dispatchTouchEvent(cancel);
      cancel.recycle();
      save.run();
      return true;
    }
    return super.dispatchTouchEvent(event);
  }
}
