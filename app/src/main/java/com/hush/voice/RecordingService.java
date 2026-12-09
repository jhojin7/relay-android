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
  private static long requestGeneration;
  private static RelayAccessibilityService.Field requestedTarget;
  private static final String INVOCATION = "invocation";
  private RecordingOverlay overlay;
  private long generation;
  private int latestStartId;
  private static final String STOP = "com.hush.voice.STOP_CAPTURE";
  private final BroadcastReceiver screenOff =
      new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
          if (overlay != null) overlay.stop();
        }
      };

  @Override
  public void onCreate() {
    super.onCreate();
    registerReceiver(screenOff, new IntentFilter(Intent.ACTION_SCREEN_OFF), RECEIVER_NOT_EXPORTED);
  }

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
      // Capture synchronously at invocation, before starting a service can yield to another app.
      RelayAccessibilityService accessibility = RelayAccessibilityService.connected();
      requestedTarget = accessibility == null ? null : accessibility.captureTarget();
      long request = ++requestGeneration;
      context.startForegroundService(
          new Intent(context, RecordingService.class).putExtra(INVOCATION, request));
    } catch (RuntimeException unavailable) {
      requestedTarget = null;
      setup(context);
    }
  }

  private static void setup(Context context) {
    // Without microphone access, open the permission flow; otherwise show setup status.
    boolean microphone =
        context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
            == PackageManager.PERMISSION_GRANTED;
    context.startActivity(
        new Intent(context, MainActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(microphone ? "setup" : "dictate", true));
  }

  @Override
  public int onStartCommand(Intent intent, int flags, int startId) {
    latestStartId = startId;
    RelayAccessibilityService.Field target =
        intent != null && intent.getLongExtra(INVOCATION, -1) == requestGeneration
            ? requestedTarget
            : null;
    requestedTarget = null;
    NotificationManager notifications = getSystemService(NotificationManager.class);
    notifications.createNotificationChannel(
        new NotificationChannel("capture", "Recording", NotificationManager.IMPORTANCE_LOW));
    Notification notification =
        new Notification.Builder(this, "capture")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Relay recording")
            .addAction(
                new Notification.Action.Builder(
                        null,
                        "Stop",
                        PendingIntent.getService(
                            this,
                            1,
                            new Intent(this, RecordingService.class).setAction(STOP),
                            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT))
                    .build())
            .setOngoing(true)
            .build();
    try {
      startForeground(10, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
      if (intent != null && STOP.equals(intent.getAction())) {
        if (overlay != null) overlay.stop();
        else stopSelfResult(latestStartId);
        return START_NOT_STICKY;
      }
      if (overlay != null) {
        if (!overlay.finished()) {
          // A second press while recording finishes the capture, like the notification Stop.
          overlay.stop();
          return START_NOT_STICKY;
        }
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
              target,
              engineFactory,
              () -> {
                if (generation == invocation) {
                  overlay = null;
                  current = null;
                  RelayAccessibilityService.notifyListeners();
                  stopSelfResult(latestStartId);
                }
              });
      current = overlay;
      RelayAccessibilityService.notifyListeners();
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
    unregisterReceiver(screenOff);
    generation++;
    current = null;
    RelayAccessibilityService.notifyListeners();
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
