package ua.nika.holos;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Версія 4: діагностика в один файл: телефон, налаштування, усі заміри й журнал.
 * Файл: Завантаження (Download) / NikaTTS / holos-diagnostika.txt. Зберігається сам після кожного «Прослухати»
 * і «Перевірки вимови», а також кнопкою.
 */
final class Diag {
    static final String NAME = "holos-diagnostika.txt";
    private static final String DIR = "NikaTTS";

    private Diag() { }

    static String text(Context c) {
        android.app.ActivityManager am = (android.app.ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
        android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
        if (am != null) am.getMemoryInfo(mi);
        Voices.V v = Voices.chosen(c);
        return "Ніка TTS, діагностика\n"
                + "Збірка: " + BuildConfig.VERSION_CODE + "\n"
                + "Телефон: " + Build.MANUFACTURER + " " + Build.MODEL + ", процесор " + Build.HARDWARE
                + ", Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")\n"
                + "Ядер: " + Runtime.getRuntime().availableProcessors()
                + ", пам'яті: " + (mi.totalMem / 1048576) + " МБ, вільно " + (mi.availMem / 1048576) + " МБ\n"
                + "Налаштування: " + Engine.describe(c) + "\n"
                + "Голос: " + (v == null ? "-" : v.name + ", швидкість " + Voices.speed(c, v.id) + " %") + "\n"
                + "Пам'ять фраз: " + PhraseCache.stats(c) + ", приготовано наперед: " + Prefetch.done + ", екранів прочитано: " + ScreenWatcher.screens + "\n"
                + "Модель: " + (Engine.haveModel(c) ? Engine.variant(c) + ", " + Engine.model(c).length() + " байтів" : "не завантажено")
                + (Engine.split(c) ? ", " + SplitEngine.info : "") + "\n"
                + "Словники: українська " + Lexicon.UK.count() + ", російська " + Lexicon.RU.count() + " слів" + "\n"
                + "Рушій: " + (PiperVoices.on(c) ? "легкі голоси (Piper), потоків " + PiperEngine.threads(c) : "живий (StyleTTS2)") + "\n"
                + "Голоси «Ніка»: " + piperInfo(c) + "\n"
                + "Змішування: " + Mix.describe(c) + ", смайли й знаки: " + Symbols.on(c) + ", профіль: " + Profiles.active(c) + "\n"
                + "Пам'ять фраз увімкнена: " + PhraseCache.on(c) + ", мій словник: " + UserDict.count(c)
                + ", скорочення по буквах: " + UserDict.abbr(c) + "\n"
                + "Вимова легких голосів: українська " + Lexicon.PUK.count() + ", російська " + Lexicon.PRU.count()
                + ", англійська " + Lexicon.PEN.count() + " слів" + "\n"
                + "\n----- журнал -----\n" + Journal.read(c);
    }

    private static String piperInfo(Context c) {
        StringBuilder sb = new StringBuilder();
        for (String l : PiperVoices.LANGS) {
            PiperVoices.PV v = PiperVoices.chosen(c, l);
            if (sb.length() > 0) sb.append("; ");
            sb.append(l).append(": ").append(v.id).append(PiperVoices.have(c, v) ? "" : " (не завантажено)")
                    .append(", швидкість ").append(Voices.speed(c, v.id)).append(" %")
                    .append(", тон ").append(Voices.tone(c, v.id)).append(" %")
                    .append(", гучність ").append(Voices.volume(c, v.id)).append(" %");
        }
        return sb.toString();
    }

    /** Зберегти у файл. Повертає, де файл лежить. */
    static String save(Context c) {
        byte[] data = text(c).getBytes(StandardCharsets.UTF_8);
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                ContentResolver cr = c.getContentResolver();
                Uri coll = MediaStore.Downloads.EXTERNAL_CONTENT_URI;
                String rel = Environment.DIRECTORY_DOWNLOADS + "/" + DIR + "/";
                Uri uri = null;
                try (Cursor cur = cr.query(coll, new String[]{MediaStore.MediaColumns._ID},
                        MediaStore.MediaColumns.DISPLAY_NAME + "=? AND " + MediaStore.MediaColumns.RELATIVE_PATH + "=?",
                        new String[]{NAME, rel}, null)) {
                    if (cur != null && cur.moveToFirst()) {
                        uri = Uri.withAppendedPath(coll, String.valueOf(cur.getLong(0)));
                    }
                }
                if (uri == null) {
                    ContentValues cv = new ContentValues();
                    cv.put(MediaStore.MediaColumns.DISPLAY_NAME, NAME);
                    cv.put(MediaStore.MediaColumns.MIME_TYPE, "text/plain");
                    cv.put(MediaStore.MediaColumns.RELATIVE_PATH, rel);
                    uri = cr.insert(coll, cv);
                }
                if (uri == null) throw new IllegalStateException("MediaStore");
                try (OutputStream o = cr.openOutputStream(uri, "wt")) {
                    if (o == null) throw new IllegalStateException("stream");
                    o.write(data);
                }
                return "Завантаження/" + DIR + "/" + NAME;
            }
            File dir = c.getExternalFilesDir(null);
            if (dir == null) dir = c.getFilesDir();
            File f = new File(dir, NAME);
            try (FileOutputStream o = new FileOutputStream(f)) {
                o.write(data);
            }
            return f.getAbsolutePath();
        } catch (Exception e) {
            Journal.add(c, "діагностику не збережено: " + e);
            return "помилка: " + e.getMessage();
        }
    }

    /** Надіслати діагностику (Telegram, пошта тощо) як текст. */
    static void share(Context c) {
        save(c);
        String t = text(c);
        if (t.length() > 90000) t = t.substring(t.length() - 90000);
        Intent i = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, t)
                .putExtra(Intent.EXTRA_SUBJECT, "Ніка TTS, діагностика");
        c.startActivity(Intent.createChooser(i, "Надіслати діагностику").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }
}
