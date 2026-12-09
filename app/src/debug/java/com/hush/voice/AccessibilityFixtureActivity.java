package com.hush.voice;

import android.app.Activity;
import android.os.Bundle;
import android.widget.EditText;
import android.widget.LinearLayout;

/** In-process editor fixture, kept entirely out of release builds. */
public final class AccessibilityFixtureActivity extends Activity {
  EditText first, second, password;

  @Override
  public void onCreate(Bundle state) {
    super.onCreate(state);
    LinearLayout layout = new LinearLayout(this);
    layout.setOrientation(LinearLayout.VERTICAL);
    first = editor(layout, "first", false);
    second = editor(layout, "second", false);
    password = editor(layout, "password", true);
    setContentView(layout);
  }

  private EditText editor(LinearLayout layout, String id, boolean secret) {
    EditText edit = new EditText(this);
    edit.setHint(id);
    if (secret) edit.setInputType(129);
    layout.addView(edit);
    return edit;
  }
}
