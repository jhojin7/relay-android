package com.hush.voice;

import android.app.Activity;
import android.os.Bundle;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;

/** In-process editor fixture, kept entirely out of release builds. */
public final class AccessibilityFixtureActivity extends Activity {
  EditText first, second, password, visiblePassword, numericPassword;

  @Override
  public void onCreate(Bundle state) {
    super.onCreate(state);
    LinearLayout layout = new LinearLayout(this);
    layout.setOrientation(LinearLayout.VERTICAL);
    first = editor(layout, "first", InputType.TYPE_CLASS_TEXT);
    second = editor(layout, "second", InputType.TYPE_CLASS_TEXT);
    password =
        editor(
            layout, "password", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
    visiblePassword =
        editor(
            layout,
            "visible password",
            InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
    numericPassword =
        editor(
            layout,
            "numeric password",
            InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
    setContentView(layout);
  }

  private EditText editor(LinearLayout layout, String id, int inputType) {
    EditText edit = new EditText(this);
    edit.setHint(id);
    edit.setInputType(inputType);
    layout.addView(edit);
    return edit;
  }
}
