package com.pocketai.assistant;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.service.voice.VoiceInteractionSession;
import android.service.voice.VoiceInteractionSessionService;

/** Long-press power / home (assistant gesture) opens Pocket AI listening. */
public class AssistSessionService extends VoiceInteractionSessionService {
    @Override public VoiceInteractionSession onNewSession(Bundle args) { return new Session(this); }

    static class Session extends VoiceInteractionSession {
        Session(Context c) { super(c); }
        @Override public void onShow(Bundle args, int flags) {
            super.onShow(args, flags);
            Intent i = new Intent(getContext(), MainActivity.class).putExtra("listen", true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            try {
                if (android.os.Build.VERSION.SDK_INT >= 29) startAssistantActivity(i);
                else getContext().startActivity(i);
            } catch (Exception e) {
                try { getContext().startActivity(i); } catch (Exception ignored) {}
            }
            hide();
        }
    }
}
