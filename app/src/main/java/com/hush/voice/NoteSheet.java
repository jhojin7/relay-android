package com.hush.voice;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/** Bottom sheet for one saved note: edit, then Save, Copy, Share or Delete. */
final class NoteSheet extends Dialog {
  interface Actions {
    /** Persists the trimmed text. The caller re-renders. */
    void save(String text);

    void share(String text);

    /** Shows the existing delete confirmation. */
    void delete();
  }

  private final NoteStore.Note note;
  private final EditText input;
  private final TextView save;
  private AlertDialog discard;

  NoteSheet(Context context, NoteStore.Note note, String metadata, Actions actions) {
    super(context);
    this.note = note;
    requestWindowFeature(Window.FEATURE_NO_TITLE);
    LinearLayout content = Ui.column(context);
    Ui.pad(content, Ui.SCREEN_PADDING, Ui.CARD_PADDING, Ui.SCREEN_PADDING);
    GradientDrawable background = new GradientDrawable();
    background.setColor(Ui.surface(context));
    float radius = Ui.dp(context, 24);
    background.setCornerRadii(new float[] {radius, radius, radius, radius, 0, 0, 0, 0});
    content.setBackground(background);

    content.addView(Ui.text(context, metadata, 11, Ui.muted(context)));
    Ui.gap(content, Ui.GAP);
    input = new EditText(context);
    input.setInputType(
        InputType.TYPE_CLASS_TEXT
            | InputType.TYPE_TEXT_FLAG_MULTI_LINE
            | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
    input.setContentDescription("Edit note");
    input.setTextColor(Ui.onSurface(context));
    input.setBackgroundTintList(ColorStateList.valueOf(Ui.primary(context)));
    input.setTextSize(17);
    input.setGravity(Gravity.TOP | Gravity.START);
    input.setMinLines(5);
    input.setMaxLines(12);
    input.setVerticalScrollBarEnabled(true);
    input.setText(note.text);
    content.addView(input, new LinearLayout.LayoutParams(-1, -2));
    Ui.gap(content, Ui.SECTION_GAP);

    LinearLayout row = Ui.row(context);
    row.addView(
        compact(
            Ui.button(
                context,
                "Copy",
                false,
                () -> {
                  Prefs.copy(context, input.getText().toString());
                  if (android.os.Build.VERSION.SDK_INT < 33)
                    Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show();
                })),
        spaced(context));
    row.addView(
        compact(
            Ui.button(context, "Share", false, () -> actions.share(input.getText().toString()))),
        spaced(context));
    row.addView(compact(Ui.button(context, "Delete", false, actions::delete)), spaced(context));
    row.addView(new View(context), new LinearLayout.LayoutParams(0, 0, 1));
    save =
        compact(
            Ui.button(
                context,
                "Save",
                true,
                () -> {
                  // Accessibility clicks bypass the disabled state; check again.
                  if (!canSave()) return;
                  actions.save(trimmed());
                  dismiss();
                }));
    row.addView(save);
    content.addView(row);

    input.addTextChangedListener(
        new TextWatcher() {
          public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

          public void onTextChanged(CharSequence s, int start, int before, int count) {}

          public void afterTextChanged(Editable value) {
            updateSave();
          }
        });
    updateSave();

    setContentView(content);
    setCanceledOnTouchOutside(true);
    Window window = getWindow();
    window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
    window.setGravity(Gravity.BOTTOM);
    window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    window.setSoftInputMode(
        WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            | WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN);
  }

  private static TextView compact(TextView button) {
    Ui.pad(button, 14, 12, 12);
    return button;
  }

  private static LinearLayout.LayoutParams spaced(Context context) {
    LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
    params.setMarginEnd(Ui.dp(context, Ui.GAP));
    return params;
  }

  private String trimmed() {
    return input.getText().toString().trim();
  }

  /** Whitespace at either end does not count as a change. */
  boolean hasChanges() {
    return !trimmed().equals(note.text.trim());
  }

  private boolean canSave() {
    return hasChanges() && !trimmed().isEmpty();
  }

  private void updateSave() {
    boolean enabled = canSave();
    save.setEnabled(enabled);
    save.setAlpha(enabled ? 1f : 0.38f);
  }

  /** Back and outside taps both cancel; ask before dropping unsaved edits. */
  @Override
  public void cancel() {
    if (!hasChanges()) {
      super.cancel();
      return;
    }
    if (discard != null && discard.isShowing()) return;
    discard =
        new AlertDialog.Builder(getContext())
            .setTitle("Discard changes?")
            .setNegativeButton("Keep editing", null)
            .setPositiveButton("Discard", (d, w) -> super.cancel())
            .create();
    discard.show();
  }

  @Override
  public void dismiss() {
    if (discard != null) discard.dismiss();
    super.dismiss();
  }
}
