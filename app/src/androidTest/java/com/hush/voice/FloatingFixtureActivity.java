package com.hush.voice;

import android.app.Activity;
import android.os.Bundle;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;

/** External-package editor: no test-only eligibility bypass in the production service. */
public final class FloatingFixtureActivity extends Activity {
  private EditText first;
  private boolean openKeyboard = true;

  @Override
  public void onWindowFocusChanged(boolean focused) {
    super.onWindowFocusChanged(focused);
    if (!focused || !openKeyboard) return;
    first.requestFocus();
    first.post(
        () -> {
          if (!hasWindowFocus() || !openKeyboard) return;
          openKeyboard = false;
          getSystemService(android.view.inputmethod.InputMethodManager.class)
              .showSoftInput(first, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
        });
  }

  @Override
  public void onCreate(Bundle state) {
    setTheme(android.R.style.Theme_Material_Light_NoActionBar);
    super.onCreate(state);
    LinearLayout column = new LinearLayout(this);
    column.setPadding(0, (int) (48 * getResources().getDisplayMetrics().density), 0, 0);
    column.setOrientation(LinearLayout.VERTICAL);
    for (int type :
        new int[] {
          InputType.TYPE_CLASS_TEXT,
          InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD,
          InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
          InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD
        }) {
      EditText editor = new EditText(this);
      if (first == null) first = editor;
      editor.setInputType(type);
      editor.setHint(type == InputType.TYPE_CLASS_TEXT ? "External editor" : "Password " + type);
      column.addView(editor);
    }
    setContentView(column);
  }
}
