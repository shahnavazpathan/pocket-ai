package com.pocketai.assistant;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

/** Invisible screen used by the tile to switch the assistant on. */
public class ToggleActivity extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        // may run over the lock screen (restart after Android stopped Nova): the mic is only allowed while we are on top
        setShowWhenLocked(true);
        boolean on = getIntent().getBooleanExtra("on", !Power.isOn());
        if (on) getSystemService(android.app.NotificationManager.class).cancel(7);
        String err = Power.set(this, on);
        if (err != null) startActivity(new Intent(this, MainActivity.class).putExtra("tab", "voice").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        finish();
    }
}
