package ua.nika.holos;

import android.content.Context;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Ніка TTS 4: голоси інших синтезаторів телефона (Google, RHVoice, Vocalizer тощо). Шматок тексту озвучується
 * вибраним синтезатором у файл, звук читається і йде далі так само, як від голосу «Ніка».
 */
final class SysTts {
    private static final Map<String, TextToSpeech> engines = new HashMap<>();
    private static final Map<String, String> curVoice = new HashMap<>();
    private static final Map<String, CountDownLatch> waits = new ConcurrentHashMap<>();
    private static final Set<String> failed = ConcurrentHashMap.newKeySet();
    private static int seq = 0;

    private SysTts() { }

    /** Синтезатор, готовий до роботи. Не можна викликати з головного потоку (чекає на запуск). */
    private static TextToSpeech get(Context c, String pkg) throws Exception {
        synchronized (engines) {
            TextToSpeech t = engines.get(pkg);
            if (t != null) return t;
        }
        final CountDownLatch l = new CountDownLatch(1);
        final int[] st = {TextToSpeech.ERROR};
        TextToSpeech tts = new TextToSpeech(c.getApplicationContext(), s -> {
            st[0] = s;
            l.countDown();
        }, pkg);
        if (!l.await(10, TimeUnit.SECONDS) || st[0] != TextToSpeech.SUCCESS) {
            try {
                tts.shutdown();
            } catch (Exception ignored) { }
            throw new IOException("синтезатор " + pkg + " не запустився");
        }
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override
            public void onStart(String id) { }

            @Override
            public void onDone(String id) {
                CountDownLatch w = waits.remove(id);
                if (w != null) w.countDown();
            }

            @Override
            public void onError(String id) {
                failed.add(id);
                CountDownLatch w = waits.remove(id);
                if (w != null) w.countDown();
            }

            @Override
            public void onError(String id, int code) {
                onError(id);
            }
        });
        synchronized (engines) {
            TextToSpeech old = engines.get(pkg);
            if (old != null) {
                tts.shutdown();
                return old;
            }
            engines.put(pkg, tts);
        }
        return tts;
    }

    /** Забути синтезатор (наприклад, після вибору іншого голосу). */
    static void reset() {
        synchronized (engines) {
            for (TextToSpeech t : engines.values()) {
                try {
                    t.shutdown();
                } catch (Exception ignored) { }
            }
            engines.clear();
            curVoice.clear();
        }
    }

    /** Звук тексту з частотою Engine.RATE. rate і pitch — як у Android (1 — звичайно). */
    static float[] render(Context c, String pkg, String voiceName, String text, float rate, float pitch) throws Exception {
        TextToSpeech t = get(c, pkg);
        synchronized (t) {
            if (voiceName != null && !voiceName.isEmpty() && !voiceName.equals(curVoice.get(pkg))) {
                Set<Voice> vs = t.getVoices();
                if (vs != null) {
                    for (Voice v : vs) {
                        if (voiceName.equals(v.getName())) {
                            t.setVoice(v);
                            curVoice.put(pkg, voiceName);
                            break;
                        }
                    }
                }
            }
            t.setSpeechRate(Math.max(0.1f, rate));
            t.setPitch(Math.max(0.1f, pitch));
            File f = File.createTempFile("mix", ".wav", c.getCacheDir());
            String id = "mix" + (++seq);
            CountDownLatch l = new CountDownLatch(1);
            waits.put(id, l);
            try {
                int r = t.synthesizeToFile(text, new Bundle(), f, id);
                if (r != TextToSpeech.SUCCESS) throw new IOException("синтезатор " + pkg + " не прийняв текст");
                if (!l.await(30, TimeUnit.SECONDS)) throw new IOException("синтезатор " + pkg + " не відповів за 30 с");
                if (failed.remove(id)) throw new IOException("синтезатор " + pkg + " повідомив про помилку");
                return readWav(f);
            } finally {
                waits.remove(id);
                f.delete();
            }
        }
    }

    /** WAV (PCM 8/16/24/32 біти або float) у моно з частотою Engine.RATE. */
    static float[] readWav(File f) throws IOException {
        byte[] all;
        try (InputStream in = new FileInputStream(f)) {
            all = new byte[(int) f.length()];
            int got = 0;
            while (got < all.length) {
                int n = in.read(all, got, all.length - got);
                if (n < 0) break;
                got += n;
            }
        }
        ByteBuffer b = ByteBuffer.wrap(all).order(ByteOrder.LITTLE_ENDIAN);
        if (all.length < 12 || b.getInt(0) != 0x46464952 /* RIFF */) throw new IOException("синтезатор дав не WAV");
        int pos = 12, fmt = 1, ch = 1, rate = 22050, bits = 16, dataAt = -1, dataLen = 0;
        while (pos + 8 <= all.length) {
            int id = b.getInt(pos), len = b.getInt(pos + 4);
            if (id == 0x20746d66 /* fmt  */) {
                fmt = b.getShort(pos + 8) & 0xffff;
                ch = b.getShort(pos + 10) & 0xffff;
                rate = b.getInt(pos + 12);
                bits = b.getShort(pos + 22) & 0xffff;
                if (fmt == 0xFFFE && len >= 26) fmt = b.getShort(pos + 32) & 0xffff;
            } else if (id == 0x61746164 /* data */) {
                dataAt = pos + 8;
                dataLen = len < 0 || dataAt + len > all.length ? all.length - dataAt : len;
                break;
            }
            pos += 8 + Math.max(0, len) + (len & 1);
        }
        if (dataAt < 0 || ch < 1 || rate < 4000) return new float[0];
        int bps = Math.max(1, bits / 8);
        int frames = dataLen / (bps * ch);
        float[] w = new float[frames];
        for (int i = 0; i < frames; i++) {
            float s = 0;
            for (int k = 0; k < ch; k++) {
                int p = dataAt + (i * ch + k) * bps;
                float v;
                if (fmt == 3 && bits == 32) v = b.getFloat(p);
                else if (bits == 8) v = ((all[p] & 0xff) - 128) / 128f;
                else if (bits == 16) v = b.getShort(p) / 32768f;
                else if (bits == 24) v = (((all[p] & 0xff) | ((all[p + 1] & 0xff) << 8) | (all[p + 2] << 16))) / 8388608f;
                else v = b.getInt(p) / 2147483648f;
                s += v;
            }
            w[i] = s / ch;
        }
        return PiperEngine.resample(w, rate, Engine.RATE);
    }
}
