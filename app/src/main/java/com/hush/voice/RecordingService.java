package com.hush.voice;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.IBinder;
import android.service.voice.VoiceInteractionService;

/** Owns the single capture invocation, independently of the assistant window. */
public final class RecordingService extends Service {
  static RecordingOverlay.EngineFactory engineFactory =
      (context, listener) ->
          Prefs.cloud(context)
              ? new CloudDictationEngine(context, listener)
              : new DictationEngine(context, listener);
  static RecordingOverlay current;
  private RecordingOverlay overlay;
  private long generation;
  private int latestStartId;

  static boolean ready(Context context) {
    return RelayAccessibilityService.connected() != null
        && VoiceInteractionService.isActiveService(
            context, new ComponentName(context, HushAssistant.class))
        && context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
            == PackageManager.PERMISSION_GRANTED;
  }

  static void invoke(Context context) {
    if (!ready(context)) {
      setup(context);
      return;
    }
    try {
      context.startForegroundService(new Intent(context, RecordingService.class));
    } catch (RuntimeException unavailable) {
      setup(context);
    }
  }

  private static void setup(Context context) {
    context.startActivity(
        new Intent(context, MainActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra("setup", true));
  }

  @Override
  public int onStartCommand(Intent intent, int flags, int startId) {
    latestStartId = startId;
    NotificationManager notifications = getSystemService(NotificationManager.class);
    notifications.createNotificationChannel(
        new NotificationChannel("capture", "Recording", NotificationManager.IMPORTANCE_LOW));
    Notification notification =
        new Notification.Builder(this, "capture")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Relay recording")
            .setOngoing(true)
            .build();
    try {
      startForeground(10, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
      if (overlay != null) {
        if (!overlay.finished()) return START_NOT_STICKY;
        generation++;
        overlay.close();
        overlay = null;
      }
      if (!ready(this)) {
        setup(this);
        stopSelfResult(latestStartId);
        return START_NOT_STICKY;
      }
      RelayAccessibilityService accessibility = RelayAccessibilityService.connected();
      long invocation = ++generation;
      overlay =
          new RecordingOverlay(
              this,
              accessibility,
              accessibility.captureTarget(),
              engineFactory,
              () -> {
                if (generation == invocation) {
                  overlay = null;
                  current = null;
                  stopSelfResult(latestStartId);
                }
              });
      current = overlay;
      overlay.start();
    } catch (RuntimeException unavailable) {
      if (overlay != null) overlay.close();
      setup(this);
      stopSelfResult(latestStartId);
    }
    return START_NOT_STICKY;
  }

  @Override
  public void onDestroy() {
    generation++;
    current = null;
    if (overlay != null) {
      overlay.close();
      overlay = null;
    }
    stopForeground(STOP_FOREGROUND_REMOVE);
    super.onDestroy();
  }

  @Override
  public IBinder onBind(Intent intent) {
    return null;
  }
}
