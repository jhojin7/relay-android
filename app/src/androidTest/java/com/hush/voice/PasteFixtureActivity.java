package com.hush.voice;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.LinearLayout;

/** A real foreign-app editor: this Activity runs in the test APK's separate process/package. */
public final class PasteFixtureActivity extends Activity {
  private EditText first, second;
  private boolean openKeyboard;
  private int selectionEnd;

  @Override
  public void onWindowFocusChanged(boolean focused) {
    super.onWindowFocusChanged(focused);
    if (focused) showKeyboardWhenFocused();
  }

  // Request the IME and apply the fixture selection after the foreign window gains focus.
  private void showKeyboardWhenFocused() {
    if (!hasWindowFocus() || !openKeyboard) return;
    first.post(
        () -> {
          if (!hasWindowFocus() || !openKeyboard) return;
          openKeyboard = false;
          first.requestFocus();
          first.setSelection(7, selectionEnd);
          getSystemService(InputMethodManager.class)
              .showSoftInput(first, InputMethodManager.SHOW_IMPLICIT);
        });
  }

  @Override
  public void onCreate(Bundle state) {
    super.onCreate(state);
    LinearLayout layout = new LinearLayout(this);
    layout.setOrientation(LinearLayout.VERTICAL);
    first = new EditText(this);
    second = new EditText(this);
    second.setContentDescription("Replacement target");
    first.setSingleLine(true);
    second.setSingleLine(true);
    layout.addView(first);
    layout.addView(second);
    setContentView(layout);
    configure(getIntent());
  }

  @Override
  public void onNewIntent(Intent intent) {
    super.onNewIntent(intent);
    configure(intent);
  }

  private void configure(Intent intent) {
    String scenario = intent.getStringExtra("scenario");
    if ("finish".equals(scenario)) {
      finish();
      return;
    }
    if ("changed".equals(scenario)) {
      second.requestFocus();
      return;
    }
    first.setText("selection".equals(scenario) ? "before wrong after" : "before  after");
    first.requestFocus();
    selectionEnd = "selection".equals(scenario) ? 12 : 7;
    first.setSelection(7, selectionEnd);
    openKeyboard = true;
    showKeyboardWhenFocused();
  }
}
