package ua.nika.holos;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Версія 16: легкі голоси (VITS). Кожна мова має свій вибраний голос: українська, російська, англійська.
 * Версія 17: лише власні голоси «Ніка», навчені для Ніки. Файли (модель .onnx і налаштування .onnx.json) bat кладе в
 * репозиторій оновлень (реліз voices), телефон завантажує вибраний голос один раз. Старі голоси видаляються самі.
 */
final class PiperVoices {
    static final String UK = "uk", RU = "ru", EN = "en";
    static final String[] LANGS = {UK, RU, EN};
    static final String TAG = "voices";

    static final class PV {
        final String id, lang, name, kind, file;
        final int speaker, sizeMb;

        PV(String id, String lang, String name, String kind, String file, int speaker, int sizeMb) {
            this.id = id; this.lang = lang; this.name = name; this.kind = kind; this.file = file;
            this.speaker = speaker; this.sizeMb = sizeMb;
        }

        String url() { return Store.rel(TAG, file + ".onnx"); }
        String cfgUrl() { return Store.rel(TAG, file + ".onnx.json"); }
    }

    static final PV[] ALL = {
            new PV("n-uk", UK, "Ніка", "female", "nika-uk", -1, 61),
            new PV("n-ru", RU, "Ника", "female", "nika-ru", -1, 61),
            new PV("n-en", EN, "Nika", "female", "nika-en", -1, 61),
    };

    /**
     * Ніка TTS 7: мультиголос — один голос на три мови (тембр англійського «Ніка»). Один файл для всіх мов; для кожної
     * мови свій «голос» (id), щоб швидкість, тон і гучність можна було ставити окремо.
     */
    static final String MULTI_FILE = "nika-multi";
    static final PV MULTI = new PV("n-multi", UK, "Ніка мульти", "female", MULTI_FILE, -1, 61);

    static PV multiFor(String lang) {
        return new PV("n-multi-" + lang, lang, "Ніка мульти", "female", MULTI_FILE, -1, 61);
    }

    static boolean isMulti(PV v) {
        return v != null && MULTI_FILE.equals(v.file);
    }

    private PiperVoices() { }

    static PV byId(String id) {
        if (id == null) return null;
        for (PV v : ALL) if (v.id.equals(id)) return v;
        return null;
    }

    static List<PV> of(String lang) {
        List<PV> out = new ArrayList<>();
        for (PV v : ALL) if (v.lang.equals(lang)) out.add(v);
        return out;
    }

    static File dir(Context c) {
        File d = new File(c.getFilesDir(), "piper");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    static File model(Context c, PV v) { return new File(dir(c), v.file + ".onnx"); }
    static File cfg(Context c, PV v) { return new File(dir(c), v.file + ".onnx.json"); }

    static boolean have(Context c, PV v) {
        return v != null && model(c, v).exists() && cfg(c, v).exists();
    }

    /** Вибраний голос мови (навіть якщо ще не завантажений); за замовчуванням перший у списку. */
    static PV chosen(Context c, String lang) {
        PV v = byId(prefs(c).getString("piper_" + lang, null));
        if (v != null && v.lang.equals(lang)) return v;
        return of(lang).get(0);
    }

    /** Голос мови, який можна вже говорити: вибраний, а якщо його нема — будь-який завантажений цієї мови. */
    static PV usable(Context c, String lang) {
        PV v = chosen(c, lang);
        if (have(c, v)) return v;
        for (PV x : of(lang)) if (have(c, x)) return x;
        return null;
    }

    static void choose(Context c, PV v) {
        prefs(c).edit().putString("piper_" + v.lang, v.id).apply();
    }

    /** Рушій: легкі голоси (Piper) чи живий важкий (StyleTTS2). За замовчуванням легкі. */
    static boolean on(Context c) {
        return true; // Ніка TTS: лише голоси «Ніка», важкий StyleTTS2 прибрано
    }

    static void setOn(Context c, boolean piper) {
        prefs(c).edit().putString("engine", piper ? "piper" : "styletts").apply();
    }

    static String kindLabel(Context c, PV v) {
        return "female".equals(v.kind) ? c.getString(R.string.kind_female) : c.getString(R.string.kind_male);
    }

    static String langLabel(Context c, String lang) {
        if (RU.equals(lang)) return c.getString(R.string.lang_ru);
        if (EN.equals(lang)) return c.getString(R.string.lang_en);
        return c.getString(R.string.lang_uk);
    }

    private static volatile boolean running = false;

    static boolean running() { return running; }

    /** Завантажити файли голосу (якщо файл спільний для кількох голосів і вже є — нічого не качати). */
    static void download(Context ctx, PV v, Store.Progress p) {
        final Context c = ctx.getApplicationContext();
        final Handler main = new Handler(Looper.getMainLooper());
        if (have(c, v)) {
            main.post(() -> p.onDone(true, null));
            return;
        }
        if (running) return;
        running = true;
        new Thread(() -> {
            String err = null;
            try {
                Store.fetch(c, v.cfgUrl(), cfg(c, v), (pct, d, t) -> { });
                Store.fetch(c, v.url(), model(c, v), (pct, d, t) -> main.post(() -> p.onProgress(pct, d, t)));
                Journal.add(c, "голос " + v.id + " завантажено");
            } catch (Exception e) {
                cfg(c, v).delete();
                err = String.valueOf(e.getMessage());
                if (err.contains("404")) err = c.getString(R.string.err_voice_not_added, v.name);
                Journal.add(c, "голос " + v.id + " не завантажено: " + e);
            }
            running = false;
            final String fe = err;
            main.post(() -> p.onDone(fe == null, fe));
        }).start();
    }

    /** Версія 17: видалити файли старих голосів (не «Ніка»). Повертає звільнені байти. */
    static long deleteOld(Context c) {
        if (running) return 0;
        List<String> keep = new ArrayList<>();
        for (PV v : ALL) keep.add(v.file);
        keep.add(MULTI_FILE);
        long freed = 0;
        File[] fs = dir(c).listFiles();
        if (fs == null) return 0;
        for (File f : fs) {
            String n = f.getName();
            String base = n.endsWith(".onnx.json") ? n.substring(0, n.length() - 10)
                    : n.endsWith(".onnx") ? n.substring(0, n.length() - 5)
                    : n.endsWith(".part") ? "" : null;
            if (base != null && !keep.contains(base)) {
                freed += f.length();
                f.delete();
                PiperEngine.forget(base);
            }
        }
        if (freed > 0) Journal.add(c, "старі голоси видалено, звільнено " + (freed / 1048576) + " МБ");
        return freed;
    }

    /** Видалити файли голосів, яких зараз не вибрано в жодній мові. Повертає звільнені байти. */
    static long deleteUnused(Context c) {
        List<String> keep = new ArrayList<>();
        for (String l : LANGS) keep.add(chosen(c, l).file);
        if (Mix.multiUsed(c)) keep.add(MULTI_FILE);
        long freed = 0;
        File[] fs = dir(c).listFiles();
        if (fs == null) return 0;
        for (File f : fs) {
            String n = f.getName();
            String base = n.endsWith(".onnx.json") ? n.substring(0, n.length() - 10) : n.endsWith(".onnx") ? n.substring(0, n.length() - 5) : null;
            if (base != null && !keep.contains(base)) {
                freed += f.length();
                f.delete();
                PiperEngine.forget(base);
            }
        }
        return freed;
    }

    /** Ніка TTS 7: видалити файли мультиголосу. Повертає звільнені байти. */
    static long deleteMulti(Context c) {
        if (running) return 0;
        long freed = model(c, MULTI).length() + cfg(c, MULTI).length();
        model(c, MULTI).delete();
        cfg(c, MULTI).delete();
        PiperEngine.forget(MULTI_FILE);
        if (freed > 0) Journal.add(c, "мультиголос видалено, звільнено " + (freed / 1048576) + " МБ");
        return freed;
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE);
    }
}
