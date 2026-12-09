package com.hush.voice;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.*;
import android.provider.Settings;
import android.speech.*;
import android.text.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.*;

public final class MainActivity extends Activity {
  private LinearLayout root, body, notesContainer;
  private NoteStore store;
  private int page = 0;
  private boolean failedExpanded;
  private final List<AlertDialog> ownedDialogs = new ArrayList<>();
  private final BroadcastReceiver updates =
      new BroadcastReceiver() {
        public void onReceive(Context c, Intent i) {
          if (root == null || isFinishing()) return;
          String action = i.getAction();
          boolean dateChange =
              Intent.ACTION_DATE_CHANGED.equals(action)
                  || Intent.ACTION_TIME_CHANGED.equals(action)
                  || Intent.ACTION_TIMEZONE_CHANGED.equals(action);
          if (dateChange && page == 0) renderNotes();
          else render();
        }
      };

  // Export-control flags do not exist on Android 12. This branch is signature protected.
  @android.annotation.SuppressLint("UnspecifiedRegisterReceiverFlag")
  private void registerUpdatesLegacy(IntentFilter filter) {
    registerReceiver(updates, filter, "com.hush.voice.INTERNAL", null);
  }

  private TextView accessibilityStatus;
  private final RelayAccessibilityService.Listener accessibilityChanges =
      () -> runOnUiThread(this::updateAccessibilityStatus);
  private final android.database.ContentObserver accessibilitySettings =
      new android.database.ContentObserver(new Handler(Looper.getMainLooper())) {
        @Override
        public void onChange(boolean selfChange) {
          updateAccessibilityStatus();
        }
      };

  private void updateAccessibilityStatus() {
    if (accessibilityStatus == null) return;
    String status =
        switch (RelayAccessibilityService.setupState(this)) {
          case NOT_ENABLED -> "Accessibility not enabled";
          case ENABLED_NOT_CONNECTED -> "Accessibility enabled but not connected";
          case CONNECTED -> "Accessibility connected";
        };
    if (!status.contentEquals(accessibilityStatus.getText())) accessibilityStatus.setText(status);
  }

  private boolean updatesRegistered;
  private String search = "", exportText = "";
  private static final java.util.concurrent.ExecutorService exports =
      java.util.concurrent.Executors.newSingleThreadExecutor();

  @Override
  public void onCreate(Bundle state) {
    super.onCreate(state);
    Prefs.clearLegacyAutoCopy(this);
    IntentFilter changes = new IntentFilter("com.hush.voice.NOTES_CHANGED");
    if (Build.VERSION.SDK_INT >= 33)
      registerReceiver(updates, changes, Context.RECEIVER_NOT_EXPORTED);
    else registerUpdatesLegacy(changes);
    IntentFilter dates = new IntentFilter(Intent.ACTION_DATE_CHANGED);
    dates.addAction(Intent.ACTION_TIME_CHANGED);
    dates.addAction(Intent.ACTION_TIMEZONE_CHANGED);
    if (Build.VERSION.SDK_INT >= 33)
      registerReceiver(updates, dates, Context.RECEIVER_NOT_EXPORTED);
    else registerReceiver(updates, dates);
    updatesRegistered = true;
    getWindow().setStatusBarColor(Ui.background(this));
    getWindow().setNavigationBarColor(Ui.background(this));
    getWindow().setDecorFitsSystemWindows(false);
    store = new NoteStore(this);
    if (state != null) {
      page = state.getInt("page") == 0 ? 0 : 1;
      search = state.getString("search", "");
      failedExpanded = state.getBoolean("failedExpanded");
      exportText = state.getString("export", "");
    }
    try {
      if (!DictationEngine.capturing() && store.recoverDraft())
        Toast.makeText(this, "Recovered your interrupted dictation", Toast.LENGTH_LONG).show();
    } catch (RuntimeException e) {
      Toast.makeText(
              this,
              "Couldn't recover an interrupted dictation. Free up storage and reopen Relay.",
              Toast.LENGTH_LONG)
          .show();
    }
    CloudJobs.recover(this);
    render();
    handleIntent(getIntent());
  }

  @Override
  public void onSaveInstanceState(Bundle state) {
    state.putString("export", exportText);
    state.putInt("page", page);
    state.putBoolean("failedExpanded", failedExpanded);
    state.putString("search", search);
    super.onSaveInstanceState(state);
  }

  @Override
  protected void onNewIntent(Intent i) {
    super.onNewIntent(i);
    setIntent(i);
    handleIntent(i);
  }

  private void handleIntent(Intent i) {
    if (i.getBooleanExtra("setup", false)) {
      i.removeExtra("setup");
      page = 1;
      render();
      return;
    }
    if (i.getBooleanExtra("dictate", false) || Intent.ACTION_ASSIST.equals(i.getAction())) {
      i.removeExtra("dictate");
      i.setAction(null);
      if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
          == PackageManager.PERMISSION_GRANTED) {
        RecordingService.invoke(this);
        return;
      }
      page = 1;
      render();
      if (Prefs.get(this).getBoolean("microphone_requested", false)
          && !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
        microphoneDenied();
      } else {
        Prefs.get(this).edit().putBoolean("microphone_requested", true).apply();
        requestPermissions(new String[] {Manifest.permission.RECORD_AUDIO}, 10);
      }
    }
  }

  private void render() {
    root = Ui.column(this);
    root.setBackgroundColor(Ui.background(this));
    root.setOnApplyWindowInsetsListener(
        (v, i) -> {
          android.graphics.Insets bars =
              i.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.ime());
          root.setPadding(bars.left, bars.top, bars.right, bars.bottom);
          return i;
        });
    setContentView(root);
    root.requestApplyInsets();
    LinearLayout header = Ui.row(this);
    Ui.pad(header, 24, 18, 10);
    Ui.Icon logo = new Ui.Icon(this, "logo", Ui.primary(this));
    header.addView(logo, new LinearLayout.LayoutParams(Ui.dp(this, 30), Ui.dp(this, 30)));
    TextView brand = Ui.bold(this, " Relay", 25, Ui.onSurface(this));
    brand.setLetterSpacing(-.03f);
    Ui.weighted(header, brand);
    TextView local = Ui.text(this, Prefs.providerName(this), 10, Ui.primary(this));
    local.setLetterSpacing(.08f);
    Ui.pad(local, 10, 8, 8);
    local.setBackground(Ui.shape(this, Ui.surface(this), 12));
    header.addView(local);
    root.addView(header);
    ScrollView scroller = new ScrollView(this);
    scroller.setFillViewport(true);
    scroller.setClipToPadding(false);
    body = Ui.column(this);
    Ui.pad(body, 24, 16, 24);
    scroller.addView(body);
    root.addView(scroller, new LinearLayout.LayoutParams(-1, 0, 1));
    if (page == 0) home();
    else settings();
    LinearLayout nav = Ui.row(this);
    Ui.pad(nav, 16, 8, 10);
    String[] labels = {"Notes", "Settings"};
    String[] icons = {"notes", "settings"};
    for (int i = 0; i < 2; i++) {
      final int target = i;
      LinearLayout tab = Ui.column(this);
      tab.setGravity(Gravity.CENTER);
      Ui.pad(tab, 4, 8, 8);
      if (page == i) tab.setBackground(Ui.shape(this, Ui.surface(this), 18));
      tab.addView(
          new Ui.Icon(this, icons[i], page == i ? Ui.primary(this) : Ui.muted(this)),
          new LinearLayout.LayoutParams(Ui.dp(this, 24), Ui.dp(this, 24)));
      TextView label = Ui.text(this, labels[i], 11, page == i ? Ui.primary(this) : Ui.muted(this));
      label.setGravity(Gravity.CENTER);
      tab.addView(label);
      tab.setContentDescription(labels[i] + (page == i ? ", selected" : ""));
      tab.setFocusable(true);
      tab.setOnClickListener(
          v -> {
            page = target;
            render();
          });
      nav.addView(tab, new LinearLayout.LayoutParams(0, -2, 1));
    }
    root.addView(nav);
  }

  private TextView eyebrow(String value) {
    TextView t = Ui.text(this, value, 11, Ui.muted(this));
    t.setLetterSpacing(.13f);
    return t;
  }

  private LinearLayout card() {
    LinearLayout c = Ui.column(this);
    Ui.pad(c, 20, 20, 20);
    c.setBackground(Ui.shape(this, Ui.surface(this), 24));
    return c;
  }

  private void title(String title, String subtitle) {
    body.addView(Ui.bold(this, title, 34, Ui.onSurface(this)));
    Ui.gap(body, 8);
    body.addView(Ui.text(this, subtitle, 15, Ui.muted(this)));
    Ui.gap(body, 26);
  }

  private void home() {
    body.addView(Ui.bold(this, "Notes", 34, Ui.onSurface(this)));
    Ui.gap(body, 16);
    pendingRecordings();
    LinearLayout searchRow = Ui.row(this);
    searchRow.setBackground(Ui.shape(this, Ui.surface(this), 16));
    Ui.pad(searchRow, 14, 0, 0);
    searchRow.addView(
        new Ui.Icon(this, "search", Ui.muted(this)),
        new LinearLayout.LayoutParams(Ui.dp(this, 22), Ui.dp(this, 22)));
    EditText input = new EditText(this);
    input.setSingleLine(true);
    input.setTextColor(Ui.onSurface(this));
    input.setTextSize(14);
    input.setHintTextColor(Ui.muted(this));
    input.setHint("Search transcripts");
    input.setContentDescription("Search local transcripts");
    input.setBackgroundColor(android.graphics.Color.TRANSPARENT);
    Ui.pad(input, 12, 12, 12);
    input.setText(search);
    searchRow.addView(input, new LinearLayout.LayoutParams(0, Ui.dp(this, 52), 1));
    body.addView(searchRow);
    Ui.gap(body, 14);
    notesContainer = Ui.column(this);
    body.addView(notesContainer);
    renderNotes();
    input.addTextChangedListener(
        new TextWatcher() {
          public void beforeTextChanged(CharSequence s, int st, int count, int a) {}

          public void onTextChanged(CharSequence s, int st, int before, int count) {
            search = s.toString();
            renderNotes();
          }

          public void afterTextChanged(Editable e) {}
        });
  }

  private void renderNotes() {
    notesContainer.removeAllViews();
    List<NoteStore.Note> notes = store.list(search);
    if (notes.isEmpty()) {
      LinearLayout empty = Ui.column(this);
      empty.setGravity(Gravity.CENTER);
      Ui.pad(empty, 18, 28, 28);
      empty.addView(
          new Ui.Icon(this, "notes", Ui.muted(this)),
          new LinearLayout.LayoutParams(Ui.dp(this, 32), Ui.dp(this, 32)));
      Ui.gap(empty, 10);
      empty.addView(
          Ui.bold(
              this,
              search.trim().isEmpty() ? "No transcripts yet" : "No matching notes",
              17,
              Ui.onSurface(this)));
      Ui.gap(empty, 6);
      TextView info =
          Ui.text(
              this,
              search.trim().isEmpty()
                  ? "Start a recording with the assistant shortcut."
                  : "Try a different word.",
              13,
              Ui.muted(this));
      info.setGravity(Gravity.CENTER);
      empty.addView(info);
      notesContainer.addView(empty);
      return;
    }
    SimpleDateFormat format = new SimpleDateFormat("h:mm a", Locale.getDefault());
    String previousDay = "";
    SimpleDateFormat dayKey = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT);
    for (NoteStore.Note n : notes) {
      String day = dayKey.format(new Date(n.created));
      if (!day.equals(previousDay)) {
        notesContainer.addView(Ui.bold(this, dayLabel(n.created), 16, Ui.onSurface(this)));
        Ui.gap(notesContainer, 10);
        previousDay = day;
      }
      LinearLayout tile = card();
      Ui.pad(tile, 18, 16, 16);
      TextView metadata =
          Ui.text(
              this,
              format.format(new Date(n.created)) + "  /  " + n.seconds + "s",
              11,
              Ui.muted(this));
      tile.addView(metadata);
      Ui.gap(tile, 8);
      TextView t = Ui.text(this, n.text, 17, Ui.onSurface(this));
      t.setMaxLines(3);
      t.setEllipsize(TextUtils.TruncateAt.END);
      tile.addView(t);
      Ui.gap(tile, 10);
      int count = n.text.trim().split("\\s+").length;
      tile.addView(
          Ui.text(
              this, count + " words  ·  " + Prefs.languageLabel(n.language), 10, Ui.muted(this)));
      tile.setOnClickListener(
          v -> {
            Prefs.copy(this, n.text);
            if (Build.VERSION.SDK_INT < 33)
              Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show();
          });
      tile.setOnLongClickListener(
          v -> {
            new AlertDialog.Builder(this)
                .setTitle("Note")
                .setItems(
                    new String[] {"Edit", "Share", "Delete"},
                    (d, which) -> {
                      if (which == 0) note(n);
                      else if (which == 1) share(n.text);
                      else deleteNote(n);
                    })
                .show();
            return true;
          });
      tile.setAccessibilityDelegate(
          new View.AccessibilityDelegate() {
            @Override
            public void onInitializeAccessibilityNodeInfo(
                View host, android.view.accessibility.AccessibilityNodeInfo info) {
              super.onInitializeAccessibilityNodeInfo(host, info);
              info.addAction(
                  new android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(
                      android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK, "Copy"));
              info.addAction(
                  new android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(
                      R.id.note_edit, "Edit"));
              info.addAction(
                  new android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(
                      R.id.note_share, "Share"));
              info.addAction(
                  new android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(
                      R.id.note_delete, "Delete"));
            }

            @Override
            public boolean performAccessibilityAction(View host, int action, Bundle args) {
              if (action == R.id.note_edit) note(n);
              else if (action == R.id.note_share) share(n.text);
              else if (action == R.id.note_delete) deleteNote(n);
              else return super.performAccessibilityAction(host, action, args);
              return true;
            }
          });
      tile.setFocusable(true);
      tile.setContentDescription("Copy note: " + n.text);
      notesContainer.addView(tile);
      Ui.gap(notesContainer, 10);
    }
  }

  static String dayLabel(long created) {
    Calendar today = Calendar.getInstance();
    today.set(Calendar.HOUR_OF_DAY, 0);
    today.set(Calendar.MINUTE, 0);
    today.set(Calendar.SECOND, 0);
    today.set(Calendar.MILLISECOND, 0);
    if (created >= today.getTimeInMillis()) return "Today";
    Calendar yesterday = (Calendar) today.clone();
    yesterday.add(Calendar.DAY_OF_YEAR, -1);
    if (created >= yesterday.getTimeInMillis()) return "Yesterday";
    Calendar week = (Calendar) today.clone();
    week.add(Calendar.DAY_OF_YEAR, -6);
    return new SimpleDateFormat(
            created >= week.getTimeInMillis() ? "EEEE" : "MMM d, yyyy", Locale.getDefault())
        .format(new Date(created));
  }

  private void showOwnedDialog(AlertDialog dialog) {
    ownedDialogs.add(dialog);
    dialog.setOnDismissListener(d -> ownedDialogs.remove(dialog));
    dialog.show();
  }

  private void deleteNote(NoteStore.Note n) {
    showOwnedDialog(
        new AlertDialog.Builder(this)
            .setTitle("Delete this note?")
            .setMessage(
                "This permanently deletes the local transcript and any saved evaluation audio and"
                    + " original transcription.")
            .setNegativeButton("Keep", null)
            .setPositiveButton(
                "Delete",
                (d, w) -> {
                  store.delete(n.id);
                  render();
                })
            .create());
  }

  private boolean isAssistant() {
    return android.service.voice.VoiceInteractionService.isActiveService(
        this, new ComponentName(this, HushAssistant.class));
  }

  private void setup() {
    body.addView(Ui.bold(this, "Setup", 21, Ui.onSurface(this)));
    Ui.gap(body, 16);
    step(
        "01",
        "Microphone",
        checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            ? "Permission granted."
            : "Allow microphone access to record.",
        "Open app permissions",
        () ->
            openSettings(
                new Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.parse("package:" + getPackageName()))));
    step(
        "02",
        "Default assistant",
        isAssistant()
            ? "Relay is selected. You can change it in Android Settings."
            : "In Default apps, choose Digital assistant app → Relay.",
        "Open Android assistant settings",
        this::chooseAssistant);
    step(
        "03",
        "Side button",
        "Advanced features → Side button → Long press → Digital assistant.",
        "Open Android Settings",
        () -> openSettings(new Intent(Settings.ACTION_SETTINGS)));
    body.addView(
        Ui.text(
            this,
            "Power-button long-press starts recording; a pause or Done stops it.",
            14,
            Ui.muted(this)));
  }

  private void step(String num, String title, String detail, String button, Runnable action) {
    LinearLayout c = Ui.column(this);
    LinearLayout r = Ui.row(this);
    TextView number = Ui.bold(this, num, 14, Ui.primary(this));
    r.addView(number, new LinearLayout.LayoutParams(Ui.dp(this, 40), -2));
    Ui.weighted(r, Ui.bold(this, title, 19, Ui.onSurface(this)));
    c.addView(r);
    Ui.gap(c, 8);
    c.addView(Ui.text(this, detail, 14, Ui.muted(this)));
    Ui.gap(c, 12);
    c.addView(Ui.button(this, button, false, action));
    body.addView(c);
    Ui.gap(body, 24);
  }

  private void chooseAssistant() {
    openSettings(new Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS));
  }

  private void openSettings(Intent intent) {
    try {
      startActivity(intent);
    } catch (ActivityNotFoundException e) {
      Toast.makeText(this, "Open Android Settings manually", Toast.LENGTH_LONG).show();
    }
  }

  private void settings() {
    title("Settings", "");
    LinearLayout dict = card();
    dict.addView(Ui.bold(this, "Transcription", 19, Ui.onSurface(this)));
    Ui.gap(dict, 12);
    dict.addView(Ui.text(this, Prefs.description(this), 15, Ui.onSurface(this)));
    Ui.gap(dict, 8);
    dict.addView(
        Ui.text(
            this,
            Prefs.cloud(this)
                ? "Audio is uploaded to the selected provider after recording. Transcripts stay in"
                    + " local history."
                : Prefs.offline(this)
                    ? "Uses Android's on-device speech engine."
                    : "Uses the Android speech service; it may process audio online.",
            13,
            Ui.muted(this)));
    Ui.gap(dict, 12);
    dict.addView(Ui.button(this, "Change provider", false, this::chooseProvider));
    if (Prefs.cloud(this)) {
      Ui.gap(dict, 10);
      dict.addView(
          Ui.button(
              this,
              "API key and model",
              false,
              () -> CloudConfigDialog.show(this, Prefs.provider(this), this::render)));
      Ui.gap(dict, 10);
      dict.addView(Ui.button(this, "Check connection", false, this::checkConnection));
    }
    Ui.gap(dict, 20);
    dict.addView(Ui.bold(this, "Language", 16, Ui.onSurface(this)));
    Ui.gap(dict, 6);
    dict.addView(Ui.text(this, settingsLanguageLabel(Prefs.language(this)), 14, Ui.muted(this)));
    Ui.gap(dict, 10);
    dict.addView(Ui.button(this, "Change language", false, this::language));
    Ui.gap(dict, 20);
    dict.addView(Ui.bold(this, "Paste countdown", 16, Ui.onSurface(this)));
    int delay = Prefs.countdownMillis(this);
    String countdown =
        delay == 0 ? "Off" : (delay % 1000 == 0 ? Integer.toString(delay / 1000) : "1.5") + " s";
    dict.addView(
        Ui.button(
            this,
            countdown,
            false,
            () -> {
              String[] labels = {"1 s", "1.5 s", "2 s", "3 s", "Off"};
              int[] values = {1000, 1500, 2000, 3000, 0};
              int selected = 1;
              for (int n = 0; n < values.length; n++) if (values[n] == delay) selected = n;
              new AlertDialog.Builder(this)
                  .setTitle("Paste countdown")
                  .setSingleChoiceItems(
                      labels,
                      selected,
                      (dialog, which) -> {
                        Prefs.get(this).edit().putInt("countdown_ms", values[which]).apply();
                        dialog.dismiss();
                        render();
                      })
                  .setNegativeButton("Cancel", null)
                  .show();
            }));
    if (Prefs.offline(this)) {
      Ui.gap(dict, 12);
      dict.addView(Ui.button(this, "Download language model", false, this::downloadModel));
    }
    if (Build.VERSION.SDK_INT >= 33
        && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED) {
      dict.addView(
          Ui.button(
              this,
              "Allow recording notifications",
              false,
              () -> requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, 12)));
    }
    body.addView(dict);
    Ui.gap(body, 20);
    setup();
    Ui.gap(body, 20);
    LinearLayout floating = card();
    Switch floatingToggle = new Switch(this);
    floatingToggle.setText("Floating dictation button");
    floatingToggle.setTextSize(15);
    floatingToggle.setTextColor(Ui.onSurface(this));
    floatingToggle.setMinHeight(Ui.dp(this, 48));
    floatingToggle.setChecked(Prefs.get(this).getBoolean("floating_button", true));
    floatingToggle.setOnCheckedChangeListener(
        (button, enabled) -> Prefs.get(this).edit().putBoolean("floating_button", enabled).apply());
    floating.addView(floatingToggle);
    floating.addView(
        Ui.text(this, "Show above the keyboard in other apps. Drag to move.", 13, Ui.muted(this)));
    body.addView(floating);
    Ui.gap(body, 20);
    LinearLayout accessibility = card();
    accessibility.addView(Ui.bold(this, "Accessibility", 17, Ui.onSurface(this)));
    accessibilityStatus = Ui.text(this, "", 14, Ui.muted(this));
    accessibility.addView(accessibilityStatus);
    updateAccessibilityStatus();
    accessibility.addView(
        Ui.text(this, getString(R.string.accessibility_disclosure), 14, Ui.muted(this)));
    accessibility.addView(
        Ui.button(
            this,
            "Open Android Accessibility settings",
            false,
            () -> openSettings(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))));
    body.addView(accessibility);
    Ui.gap(body, 20);
    LinearLayout evaluation = card();
    evaluation.addView(Ui.bold(this, "Evaluation data", 17, Ui.onSurface(this)));
    Switch keep = new Switch(this);
    keep.setText("Keep recordings for evaluation");
    keep.setTextSize(15);
    keep.setTextColor(Ui.onSurface(this));
    keep.setMinHeight(Ui.dp(this, 48));
    keep.setChecked(Prefs.keepRecordings(this));
    keep.setOnCheckedChangeListener(
        (b, v) -> Prefs.get(this).edit().putBoolean("keep_recordings", v).apply());
    evaluation.addView(keep);
    evaluation.addView(
        Ui.text(
            this,
            "Applies to cloud recordings started while enabled. Keeps original audio and"
                + " transcription with your latest edits, provider and model on this device."
                + " Android speech recordings are not collected. Turning this off keeps previously"
                + " saved data. Delete a transcript to delete its saved audio too. Export before"
                + " uninstalling.",
            13,
            Ui.muted(this)));
    Ui.gap(evaluation, 10);
    evaluation.addView(
        Ui.text(this, "Saved recordings: " + store.evaluationCount(), 14, Ui.muted(this)));
    evaluation.addView(Ui.button(this, "Export evaluation ZIP", false, this::exportEvaluation));
    body.addView(evaluation);
    Ui.gap(body, 20);
    LinearLayout storage = card();
    storage.addView(Ui.bold(this, "Storage", 17, Ui.onSurface(this)));
    Ui.gap(storage, 8);
    storage.addView(
        Ui.text(
            this,
            "Transcripts are stored in private app storage. Unless evaluation retention is enabled,"
                + " cloud audio is deleted after successful transcription. Failed recordings remain"
                + " available for retry or deletion. API"
                + " keys are encrypted with Android Keystore.\n\n"
                + "Export before uninstalling to keep your transcripts.",
            13,
            Ui.muted(this)));
    Ui.gap(storage, 12);
    storage.addView(Ui.button(this, "Export transcripts", false, this::exportAll));
    body.addView(storage);
    Ui.gap(body, 20);
    body.addView(Ui.text(this, "Relay 1.1.0", 12, Ui.muted(this)));
  }

  private void chooseProvider() {
    new AlertDialog.Builder(this)
        .setTitle("Transcription provider")
        .setItems(
            new String[] {
              "Android on-device", "Android system speech", "Groq", "Custom transcription API"
            },
            (d, i) -> {
              if (i < 2) {
                Prefs.get(this).edit().putString("provider", i == 0 ? "device" : "system").apply();
                render();
              } else CloudConfigDialog.show(this, i == 2 ? "groq" : "custom", this::render);
            })
        .show();
  }

  private void checkConnection() {
    String endpoint = Prefs.endpoint(this), model = Prefs.model(this);
    String key;
    try {
      key = CredentialStore.get(this, endpoint);
      if (endpoint.equals(Prefs.GROQ_URL) && key.isEmpty()) {
        Toast.makeText(this, "Add a Groq API key first", Toast.LENGTH_LONG).show();
        return;
      }
    } catch (Exception e) {
      Toast.makeText(this, "Re-enter your API key", Toast.LENGTH_LONG).show();
      return;
    }
    Toast.makeText(this, "Checking connection…", Toast.LENGTH_SHORT).show();
    java.lang.ref.WeakReference<MainActivity> target = new java.lang.ref.WeakReference<>(this);
    CloudJobs.workers.execute(
        () -> {
          String result;
          try {
            result = new CloudClient().check(endpoint, key, model);
          } catch (IOException e) {
            result = e.getMessage();
          }
          String message = result;
          new Handler(Looper.getMainLooper())
              .post(
                  () -> {
                    MainActivity a = target.get();
                    if (a != null && !a.isFinishing())
                      Toast.makeText(a, message, Toast.LENGTH_LONG).show();
                  });
        });
  }

  static boolean isIdleFailure(NoteStore.Pending p) {
    return (p.state.equals("failed") || p.state.equals("ready")) && !CloudJobs.busy(p.id);
  }

  private void updateFailedSummary(TextView summary, String label) {
    summary.setText(label + (failedExpanded ? " · Hide" : " · Show"));
    summary.setStateDescription(failedExpanded ? "Expanded" : "Collapsed");
  }

  private void pendingRecordings() {
    List<NoteStore.Pending> pending = store.pending();
    pending.removeIf(p -> !isIdleFailure(p));
    if (pending.isEmpty()) return;
    LinearLayout details = Ui.column(this);
    String summaryLabel =
        pending.size()
            + (pending.size() == 1 ? " recording didn't upload" : " recordings didn't upload");
    TextView summary = Ui.button(this, "", false, () -> {});
    updateFailedSummary(summary, summaryLabel);
    summary.setOnClickListener(
        v -> {
          v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
          failedExpanded = !failedExpanded;
          details.setVisibility(failedExpanded ? View.VISIBLE : View.GONE);
          updateFailedSummary(summary, summaryLabel);
        });
    body.addView(summary);
    Ui.gap(body, 10);
    details.setVisibility(failedExpanded ? View.VISIBLE : View.GONE);
    body.addView(details);
    for (NoteStore.Pending p : pending) {
      LinearLayout item = card();
      item.addView(
          Ui.text(
              this,
              (CloudJobs.busy(p.id) ? "Transcribing" : "Needs transcription")
                  + " · "
                  + p.seconds
                  + "s",
              14,
              Ui.onSurface(this)));
      Ui.gap(item, 4);
      item.addView(Ui.text(this, p.model, 12, Ui.muted(this)));
      Ui.gap(item, 10);
      LinearLayout actions = Ui.row(this);
      TextView retry = Ui.button(this, "Retry with current model", false, () -> retry(p));
      retry.setEnabled(!CloudJobs.busy(p.id) && !p.state.equals("recording"));
      actions.addView(retry, new LinearLayout.LayoutParams(0, -2, 1));
      TextView delete =
          Ui.button(
              this,
              "Delete",
              false,
              () -> {
                if (CloudJobs.busy(p.id)) return;
                showOwnedDialog(
                    new AlertDialog.Builder(this)
                        .setTitle("Delete this recording?")
                        .setMessage(
                            "This permanently deletes the audio. It cannot be retried afterward.")
                        .setNegativeButton("Keep", null)
                        .setPositiveButton(
                            "Delete",
                            (d, w) -> {
                              if (!isIdleFailure(p)) return;
                              new File(CloudJobs.directory(this), p.file).delete();
                              store.removePending(p.id);
                              render();
                            })
                        .create());
              });
      delete.setEnabled(!CloudJobs.busy(p.id) && !p.state.equals("recording"));
      actions.addView(delete, new LinearLayout.LayoutParams(0, -2, 1));
      item.addView(actions);
      details.addView(item);
      Ui.gap(details, 10);
    }
    Ui.gap(body, 16);
  }

  private void retry(NoteStore.Pending old) {
    if (!Prefs.cloud(this)) {
      Toast.makeText(this, "Select Groq or Custom API in Settings to retry", Toast.LENGTH_LONG)
          .show();
      return;
    }
    NoteStore.Pending p =
        new NoteStore.Pending(
            old.id,
            old.created,
            old.file,
            Prefs.endpoint(this),
            Prefs.model(this),
            Prefs.language(this),
            old.seconds,
            "ready",
            old.retain,
            Prefs.provider(this));
    store.configurePending(p.id, p.endpoint, p.model, p.language, p.provider);
    java.lang.ref.WeakReference<MainActivity> target = new java.lang.ref.WeakReference<>(this);
    CloudJobs.submit(
        this,
        p,
        new CloudClient(),
        new CloudJobs.Result() {
          private MainActivity target() {
            MainActivity a = target.get();
            return a != null && !a.isFinishing() ? a : null;
          }

          public void complete(String t, long id) {
            MainActivity a = target();
            if (a != null) a.render();
          }

          public void failed(String m) {
            MainActivity a = target();
            if (a != null) {
              Toast.makeText(a, m, Toast.LENGTH_LONG).show();
              a.render();
            }
          }
        });
    render();
  }

  static String settingsLanguageLabel(String tag) {
    return switch (tag) {
      case "auto" -> "Mixed Korean/English (cloud) / device language (Android)";
      case "en-US" -> "English (US)";
      case "ko-KR" -> "한국어";
      case "ja-JP" -> "日本語";
      case "es-ES" -> "Español";
      case "fr-FR" -> "Français";
      case "de-DE" -> "Deutsch";
      case "zh-CN" -> "中文 (简体)";
      default -> Locale.forLanguageTag(tag).getDisplayName(Locale.getDefault());
    };
  }

  private void language() {
    String[] tags = {
      "auto",
      Locale.getDefault().toLanguageTag(),
      "en-US",
      "ko-KR",
      "ja-JP",
      "es-ES",
      "fr-FR",
      "de-DE",
      "zh-CN"
    };
    String[] names = new String[tags.length];
    for (int i = 0; i < tags.length; i++) names[i] = settingsLanguageLabel(tags[i]);
    names[1] = "Device language (" + settingsLanguageLabel(tags[1]) + ")";
    new AlertDialog.Builder(this)
        .setTitle("Dictation language")
        .setItems(
            names,
            (d, i) -> {
              Prefs.get(this).edit().putString("language", tags[i]).apply();
              render();
            })
        .show();
  }

  private void downloadModel() {
    if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(this)) {
      Toast.makeText(this, "Enable or update Speech Services by Google first", Toast.LENGTH_LONG)
          .show();
      openSettings(new Intent(Settings.ACTION_VOICE_INPUT_SETTINGS));
      return;
    }
    SpeechRecognizer r = SpeechRecognizer.createOnDeviceSpeechRecognizer(this);
    Intent request =
        new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, Prefs.language(this));
    if (Build.VERSION.SDK_INT >= 34) {
      r.triggerModelDownload(
          request,
          getMainExecutor(),
          new ModelDownloadListener() {
            public void onProgress(int p) {}

            public void onSuccess() {
              Toast.makeText(MainActivity.this, "Language model ready", Toast.LENGTH_LONG).show();
              r.destroy();
            }

            public void onScheduled() {
              Toast.makeText(MainActivity.this, "Download scheduled by Android", Toast.LENGTH_LONG)
                  .show();
              r.destroy();
            }

            public void onError(int e) {
              Toast.makeText(
                      MainActivity.this,
                      "Provider couldn't download this model (" + e + ")",
                      Toast.LENGTH_LONG)
                  .show();
              r.destroy();
            }
          });
    } else if (Build.VERSION.SDK_INT >= 33) {
      r.triggerModelDownload(request);
      new Handler(Looper.getMainLooper()).postDelayed(r::destroy, 2000);
      Toast.makeText(this, "Requested language model from Android", Toast.LENGTH_LONG).show();
    } else {
      r.destroy();
      openSettings(new Intent(Settings.ACTION_VOICE_INPUT_SETTINGS));
    }
  }

  @Override
  public void onRequestPermissionsResult(int req, String[] permissions, int[] result) {
    super.onRequestPermissionsResult(req, permissions, result);
    render();
    if (req != 10 || result.length == 0) return;
    if (result[0] == PackageManager.PERMISSION_GRANTED)
      Toast.makeText(
              this,
              "Microphone allowed. Start Relay with the assistant shortcut.",
              Toast.LENGTH_LONG)
          .show();
    else microphoneDenied();
  }

  private void microphoneDenied() {
    showOwnedDialog(
        new AlertDialog.Builder(this)
            .setTitle("Microphone needed")
            .setMessage("Allow microphone access in app settings to record with Relay.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton(
                "Open app settings",
                (d, w) ->
                    openSettings(
                        new Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            android.net.Uri.parse("package:" + getPackageName()))))
            .create());
  }

  private void note(NoteStore.Note n) {
    LinearLayout content = Ui.column(this);
    Ui.pad(content, 24, 8, 8);
    EditText edit = new EditText(this);
    edit.setText(n.text);
    edit.setTextColor(Ui.onSurface(this));
    edit.setTextSize(19);
    edit.setGravity(Gravity.TOP);
    edit.setMinLines(5);
    edit.setMaxLines(12);
    edit.setContentDescription("Edit transcript");
    content.addView(edit);
    Ui.gap(content, 12);
    LinearLayout tools = Ui.row(this);
    tools.addView(
        Ui.button(
            this,
            "Copy",
            false,
            () -> {
              Prefs.copy(this, edit.getText().toString());
              if (Build.VERSION.SDK_INT < 33)
                Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show();
            }),
        new LinearLayout.LayoutParams(0, -2, 1));
    tools.addView(
        Ui.button(this, "Share", false, () -> share(edit.getText().toString())),
        new LinearLayout.LayoutParams(0, -2, 1));
    tools.addView(
        Ui.button(this, "Export", false, () -> export(edit.getText().toString())),
        new LinearLayout.LayoutParams(0, -2, 1));
    content.addView(tools);
    AlertDialog dialog =
        new AlertDialog.Builder(this)
            .setTitle("Transcript")
            .setView(content)
            .setNegativeButton("Close", null)
            .setNeutralButton("Delete", (d, w) -> deleteNote(n))
            .setPositiveButton("Save changes", null)
            .create();
    dialog.setOnShowListener(
        d ->
            dialog
                .getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(
                    v -> {
                      String t = edit.getText().toString().trim();
                      if (t.isEmpty()) {
                        edit.setError("A note needs some text");
                        return;
                      }
                      store.update(n.id, t);
                      dialog.dismiss();
                      render();
                    }));
    dialog.show();
  }

  private void share(String text) {
    startActivity(
        Intent.createChooser(
            new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text),
            "Share transcript"));
  }

  private void exportAll() {
    List<NoteStore.Note> notes = store.list("");
    if (notes.isEmpty()) {
      Toast.makeText(this, "No notes to export yet", Toast.LENGTH_SHORT).show();
      return;
    }
    StringBuilder out = new StringBuilder("Relay · local transcripts\n\n");
    for (NoteStore.Note n : notes) {
      out.append(new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(new Date(n.created)))
          .append(" · ")
          .append(n.language)
          .append("\n")
          .append(n.text)
          .append("\n\n———\n\n");
    }
    export(out.toString());
  }

  private void export(String text) {
    exportText = text;
    startActivityForResult(
        new Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("text/plain")
            .putExtra(
                Intent.EXTRA_TITLE,
                "Relay-"
                    + new SimpleDateFormat("yyyyMMdd-HHmm", Locale.ROOT).format(new Date())
                    + ".txt"),
        33);
  }

  private void exportEvaluation() {
    if (store.evaluationCount() == 0) {
      Toast.makeText(
              this,
              "No evaluation recordings yet. Enable retention and record with a cloud provider.",
              Toast.LENGTH_LONG)
          .show();
      return;
    }
    startActivityForResult(
        new Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("application/zip")
            .putExtra(
                Intent.EXTRA_TITLE,
                "Relay-evaluation-"
                    + new SimpleDateFormat("yyyyMMdd-HHmm", Locale.ROOT).format(new Date())
                    + ".zip"),
        34);
  }

  @Override
  protected void onActivityResult(int request, int result, Intent data) {
    super.onActivityResult(request, result, data);
    if (request == 34 && result == RESULT_OK && data != null && data.getData() != null) {
      android.net.Uri uri = data.getData();
      Context app = getApplicationContext();
      Toast.makeText(this, "Exporting evaluation data…", Toast.LENGTH_SHORT).show();
      exports.execute(
          () -> {
            String message;
            try (OutputStream out = app.getContentResolver().openOutputStream(uri, "wt")) {
              if (out == null) throw new IOException();
              int count = EvaluationArchive.write(app, out);
              message = "Exported " + count + (count == 1 ? " recording" : " recordings");
            } catch (Exception e) {
              try {
                android.provider.DocumentsContract.deleteDocument(app.getContentResolver(), uri);
              } catch (Exception ignored) {
                // Some document providers cannot remove a partial export. Local originals stay
                // intact.
              }
              message = "Couldn't export. Local recordings are kept; try another folder.";
            }
            String status = message;
            new Handler(Looper.getMainLooper())
                .post(() -> Toast.makeText(app, status, Toast.LENGTH_LONG).show());
          });
    } else if (request == 33 && result == RESULT_OK && data != null && data.getData() != null) {
      try (OutputStream out = getContentResolver().openOutputStream(data.getData())) {
        if (out == null) throw new IOException();
        out.write(exportText.getBytes(StandardCharsets.UTF_8));
        Toast.makeText(this, "Notes exported", Toast.LENGTH_SHORT).show();
      } catch (IOException e) {
        Toast.makeText(this, "Couldn't export. Try another folder.", Toast.LENGTH_LONG).show();
      }
    } else if (request == 22) {
      render();
    }
  }

  @Override
  protected void onResume() {
    super.onResume();
    RelayAccessibilityService.addListener(accessibilityChanges);
    getContentResolver()
        .registerContentObserver(
            Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES),
            false,
            accessibilitySettings);
    getContentResolver()
        .registerContentObserver(
            Settings.Secure.getUriFor(Settings.Secure.ACCESSIBILITY_ENABLED),
            false,
            accessibilitySettings);
    if (root != null) {
      CloudJobs.recover(this);
      render();
    }
  }

  @Override
  protected void onPause() {
    RelayAccessibilityService.removeListener(accessibilityChanges);
    getContentResolver().unregisterContentObserver(accessibilitySettings);
    super.onPause();
  }

  @Override
  protected void onDestroy() {
    if (updatesRegistered) {
      unregisterReceiver(updates);
      updatesRegistered = false;
    }
    for (AlertDialog dialog : new ArrayList<>(ownedDialogs)) dialog.dismiss();
    ownedDialogs.clear();
    store.close();
    super.onDestroy();
  }
}
