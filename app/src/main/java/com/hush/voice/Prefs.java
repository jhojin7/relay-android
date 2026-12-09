package com.hush.voice;

import android.content.*;
import java.util.Locale;

final class Prefs {
  static final String GROQ_URL = "https://api.groq.com/openai/v1/audio/transcriptions";

  static android.content.SharedPreferences get(Context c) {
    return c.getSharedPreferences("settings", Context.MODE_PRIVATE);
  }

  static String language(Context c) {
    // Preserve explicit choices; only cloud providers change the implicit default.
    return get(c).getString("language", cloud(c) ? "auto" : Locale.getDefault().toLanguageTag());
  }

  /** Short label for a stored language tag; cloud "auto" means the mixed Korean/English prompt. */
  static String languageLabel(String tag) {
    return "auto".equals(tag) ? "MIXED" : tag.toUpperCase(Locale.ROOT);
  }

  static String provider(Context c) {
    return get(c).getString("provider", get(c).getBoolean("offline", true) ? "device" : "system");
  }

  static boolean offline(Context c) {
    return provider(c).equals("device");
  }

  static boolean cloud(Context c) {
    String p = provider(c);
    return p.equals("groq") || p.equals("custom");
  }

  static String endpoint(Context c) {
    return provider(c).equals("groq") ? GROQ_URL : get(c).getString("custom_endpoint", GROQ_URL);
  }

  static String model(Context c) {
    return get(c).getString(provider(c) + "_model", "whisper-large-v3-turbo");
  }

  static String providerName(Context c) {
    return switch (provider(c)) {
      case "groq" -> "Groq";
      case "custom" -> "Custom API";
      case "system" -> "Android system";
      default -> "On-device";
    };
  }

  static String description(Context c) {
    return providerName(c) + (cloud(c) ? " · " + model(c) : "");
  }

  static void clearLegacyAutoCopy(Context c) {
    if (get(c).contains("copy")) get(c).edit().remove("copy").apply();
  }

  static boolean keepRecordings(Context c) {
    return get(c).getBoolean("keep_recordings", false);
  }

  static int countdownMillis(Context c) {
    int value = get(c).getInt("countdown_ms", 1500);
    return value == 0 || value == 1000 || value == 2000 || value == 3000 ? value : 1500;
  }

  static void copy(Context c, String text) {
    ((ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE))
        .setPrimaryClip(ClipData.newPlainText("Relay transcript", text));
  }
}
