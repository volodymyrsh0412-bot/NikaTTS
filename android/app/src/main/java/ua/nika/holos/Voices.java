package ua.nika.holos;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Голоси (стилі моделі), вибраний голос і окрема швидкість для кожного голосу. */
final class Voices {
    static final class V {
        final String id, name, kind;
        final int main;
        V(String id, String name, String kind, int main) {
            this.id = id; this.name = name; this.kind = kind; this.main = main;
        }
    }

    static final String PREFIX = "holos-";
    static final int[] SPEEDS = {50, 60, 70, 80, 90, 100, 110, 120, 130, 140, 150, 175, 200, 250, 300, 350, 400};
    private static final String PREF_VOICE = "voice";

    private static List<V> all;
    private static final Map<String, float[]> styles = new HashMap<>();

    private Voices() { }

    static synchronized List<V> all(Context c) {
        if (all != null) return all;
        List<V> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(new String(read(c, "voices/voices.json"), "UTF-8"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                out.add(new V(o.getString("id"), o.getString("name"), o.optString("kind", "male"), o.optInt("main", 0)));
            }
        } catch (Exception e) {
            Journal.add(c, "голоси не прочитано: " + e);
        }
        all = out;
        return out;
    }

    static V byId(Context c, String id) {
        for (V v : all(c)) if (v.id.equals(id)) return v;
        return null;
    }

    static V chosen(Context c) {
        V v = byId(c, prefs(c).getString(PREF_VOICE, ""));
        if (v != null) return v;
        for (V x : all(c)) if (x.main == 1) return x;
        List<V> a = all(c);
        return a.isEmpty() ? null : a.get(0);
    }

    static void choose(Context c, String id) {
        prefs(c).edit().putString(PREF_VOICE, id).apply();
    }

    /** Голос для запиту: якщо Ніка вибрала голос у своєму списку, він; інакше вибраний у програмі. */
    static V forRequest(Context c, String voiceName) {
        if (voiceName != null && voiceName.startsWith(PREFIX)) {
            V v = byId(c, voiceName.substring(PREFIX.length()));
            if (v != null) return v;
        }
        return chosen(c);
    }

    /** Швидкість цього голосу у відсотках (100 = звичайна). */
    static int speed(Context c, String id) {
        return prefs(c).getInt("speed_" + id, 100);
    }

    static void setSpeed(Context c, String id, int pct) {
        prefs(c).edit().putInt("speed_" + id, pct).apply();
    }

    /** Версія 17: тон і гучність голосу у відсотках (100 = як є). */
    static final int[] TONES = {70, 80, 85, 90, 95, 100, 105, 110, 115, 120, 130, 150};
    static final int[] VOLUMES = {50, 75, 100, 125, 150, 175, 200, 250, 300};

    static int tone(Context c, String id) {
        return prefs(c).getInt("tone_" + id, 100);
    }

    static void setTone(Context c, String id, int pct) {
        prefs(c).edit().putInt("tone_" + id, pct).apply();
    }

    static int volume(Context c, String id) {
        return prefs(c).getInt("volume_" + id, 100);
    }

    static void setVolume(Context c, String id, int pct) {
        prefs(c).edit().putInt("volume_" + id, pct).apply();
    }

    static String kindLabel(Context c, V v) {
        if ("female".equals(v.kind)) return c.getString(R.string.kind_female);
        if ("child".equals(v.kind)) return c.getString(R.string.kind_child);
        return c.getString(R.string.kind_male);
    }

    static synchronized float[] style(Context c, String id) {
        float[] s = styles.get(id);
        if (s != null) return s;
        try {
            byte[] b = read(c, "voices/" + id + ".bin");
            ByteBuffer bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
            s = new float[b.length / 4];
            bb.asFloatBuffer().get(s);
            styles.put(id, s);
        } catch (Exception e) {
            Journal.add(c, "стиль голосу не прочитано: " + id + " " + e);
        }
        return s;
    }

    static byte[] read(Context c, String asset) throws Exception {
        try (InputStream in = c.getAssets().open(asset)) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int r;
            while ((r = in.read(buf)) > 0) o.write(buf, 0, r);
            return o.toByteArray();
        }
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE);
    }
}
