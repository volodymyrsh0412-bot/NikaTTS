package ua.nika.holos;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Ніка TTS 5: профілі налаштувань (наприклад, «Вдома», «Книжки») і повна резервна копія в файл.
 * Профіль — усі налаштування голосів, словник і паузи; службові записи (завантаження, пам'ять) не беруться.
 */
final class Profiles {
    private static final String PROFILE_PREFIX = "profile_";
    static final String ACTIVE = "active_profile";

    private Profiles() { }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE);
    }

    /** Чи входить запис у профіль і копію. */
    private static boolean keep(String key) {
        return !key.startsWith(PROFILE_PREFIX) && !key.equals(ACTIVE) && !key.startsWith("upd_") && !key.startsWith("update_")
                && !key.startsWith("dl_") && !key.startsWith("lex") && !key.startsWith("plex") && !key.startsWith("speed_inv_") && !key.equals("journal_text");
    }

    static JSONObject snapshot(Context c) throws Exception {
        JSONObject o = new JSONObject();
        for (Map.Entry<String, ?> e : prefs(c).getAll().entrySet()) {
            if (!keep(e.getKey())) continue;
            Object v = e.getValue();
            JSONObject x = new JSONObject();
            if (v instanceof Boolean) x.put("b", v);
            else if (v instanceof Integer) x.put("i", v);
            else if (v instanceof Long) x.put("l", v);
            else if (v instanceof Float) x.put("f", ((Float) v).doubleValue());
            else if (v instanceof String) x.put("s", v);
            else continue;
            o.put(e.getKey(), x);
        }
        return o;
    }

    static void restore(Context c, JSONObject o) {
        SharedPreferences.Editor ed = prefs(c).edit();
        // Спершу прибрати поточні налаштування (крім профілів), потім записати збережені.
        for (String k : prefs(c).getAll().keySet()) if (keep(k)) ed.remove(k);
        Iterator<String> it = o.keys();
        while (it.hasNext()) {
            String k = it.next();
            if (!keep(k)) continue;
            JSONObject x = o.optJSONObject(k);
            if (x == null) continue;
            if (x.has("b")) ed.putBoolean(k, x.optBoolean("b"));
            else if (x.has("i")) ed.putInt(k, x.optInt("i"));
            else if (x.has("l")) ed.putLong(k, x.optLong("l"));
            else if (x.has("f")) ed.putFloat(k, (float) x.optDouble("f"));
            else if (x.has("s")) ed.putString(k, x.optString("s"));
        }
        ed.apply();
        SysTts.reset();
    }

    static List<String> names(Context c) {
        List<String> out = new ArrayList<>();
        Set<String> keys = prefs(c).getAll().keySet();
        for (String k : keys) if (k.startsWith(PROFILE_PREFIX)) out.add(k.substring(PROFILE_PREFIX.length()));
        java.util.Collections.sort(out);
        return out;
    }

    static String active(Context c) {
        return prefs(c).getString(ACTIVE, "");
    }

    static void save(Context c, String name) throws Exception {
        prefs(c).edit().putString(PROFILE_PREFIX + name, snapshot(c).toString()).putString(ACTIVE, name).apply();
    }

    static boolean load(Context c, String name) {
        String s = prefs(c).getString(PROFILE_PREFIX + name, null);
        if (s == null) return false;
        try {
            restore(c, new JSONObject(s));
            prefs(c).edit().putString(ACTIVE, name).apply();
            return true;
        } catch (Exception e) {
            Journal.add(c, "профіль " + name + " не прочитано: " + e);
            return false;
        }
    }

    static void delete(Context c, String name) {
        SharedPreferences.Editor ed = prefs(c).edit().remove(PROFILE_PREFIX + name);
        if (name.equals(active(c))) ed.remove(ACTIVE);
        ed.apply();
    }

    /** Повна копія: налаштування і профілі. */
    static String backup(Context c) throws Exception {
        JSONObject o = new JSONObject();
        o.put("app", "Nika TTS");
        o.put("version", 1);
        o.put("settings", snapshot(c));
        JSONObject p = new JSONObject();
        for (String n : names(c)) p.put(n, prefs(c).getString(PROFILE_PREFIX + n, "{}"));
        o.put("profiles", p);
        return o.toString(2);
    }

    /** Відновити повну копію. Повертає кількість профілів. */
    static int restoreBackup(Context c, String text) throws Exception {
        JSONObject o = new JSONObject(text);
        if (!o.has("settings")) throw new IllegalArgumentException("це не копія Ніка TTS");
        restore(c, o.getJSONObject("settings"));
        JSONObject p = o.optJSONObject("profiles");
        int n = 0;
        if (p != null) {
            SharedPreferences.Editor ed = prefs(c).edit();
            Iterator<String> it = p.keys();
            while (it.hasNext()) {
                String k = it.next();
                ed.putString(PROFILE_PREFIX + k, p.optString(k, "{}"));
                n++;
            }
            ed.apply();
        }
        return n;
    }
}
