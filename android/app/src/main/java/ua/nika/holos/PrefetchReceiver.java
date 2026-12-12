package ua.nika.holos;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import java.util.ArrayList;

/** Версія 8: Ніка надсилає сюди тексти, які варто приготувати наперед (дія ua.nika.holos.PREFETCH). */
public class PrefetchReceiver extends BroadcastReceiver {
    static final String ACTION = "ua.nika.holos.PREFETCH";

    @Override
    public void onReceive(Context c, Intent intent) {
        if (intent == null || !ACTION.equals(intent.getAction())) return;
        ArrayList<String> texts = intent.getStringArrayListExtra("texts");
        if (texts == null || texts.isEmpty()) return;
        if (!PiperVoices.on(c) && !Engine.haveModel(c)) return;
        Prefetch.submit(c, texts, true);
    }
}
