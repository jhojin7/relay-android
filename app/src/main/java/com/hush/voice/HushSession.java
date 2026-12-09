package com.hush.voice;

import android.content.Context;
import android.os.Bundle;
import android.service.voice.VoiceInteractionSession;

/** The assistant is only an entry point; capture belongs to the microphone service. */
public final class HushSession extends VoiceInteractionSession {
  public HushSession(Context context) {
    super(context);
    setUiEnabled(false);
  }

  @Override
  public void onShow(Bundle args, int flags) {
    super.onShow(args, flags);
    RecordingService.invoke(getContext());
    finish();
  }
}
