package ua.nika.holos;

import android.content.Context;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Версія 8: пам'ять фраз. Звук кожної частини (голос, модель, швидкість, текст) зберігається в пам'яті телефона
 * (до 60 МБ) і у файлах (до 300 МБ). Наступного разу така фраза звучить одразу, без підготовки.
 */
final class PhraseCache {
    private static final long MEM_MAX = 150L * 1024 * 1024;
    /** Версія 9: розмір пам'яті фраз у файлах вибирається (МБ), за замовчуванням 2 ГБ (понад 10 годин звуку). */
    static final int[] SIZES_MB = {300, 1024, 2048, 4096};
    private static long diskBytes = -1;

    /** Ніка TTS: пам'ять фраз можна вимкнути. */
    static boolean on(Context c) {
        return c.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE).getBoolean("cache_on", true);
    }

    static int limitMb(Context c) {
        return c.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE).getInt("cache_mb", 2048);
    }
    private static final LinkedHashMap<String, float[]> mem = new LinkedHashMap<>(256, 0.75f, true);
    private static long memBytes = 0;

    private PhraseCache() { }

    static String key(String voice, String variant, float speed, boolean shortPauses, String text) {
        String norm = TextFront.prepare(text);
        String raw = voice + "|" + variant + "|" + Math.round(speed * 100) + "|" + (shortPauses ? 1 : 0) + "|"
                + BuildConfig.VERSION_CODE / 1000 + "|" + norm;
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] d = md.digest(raw.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(raw.hashCode());
        }
    }

    private static File dir(Context c) {
        File d = new File(c.getFilesDir(), "phrases");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    static synchronized boolean has(Context c, String key) {
        return mem.containsKey(key) || new File(dir(c), key + ".pcm").exists();
    }

    static float[] get(Context c, String key) {
        synchronized (PhraseCache.class) {
            float[] w = mem.get(key);
            if (w != null) return w;
        }
        File f = new File(dir(c), key + ".pcm");
        if (!f.exists()) return null;
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] b = new byte[(int) f.length()];
            int got = 0;
            while (got < b.length) {
                int r = in.read(b, got, b.length - got);
                if (r <= 0) break;
                got += r;
            }
            ByteBuffer bb = ByteBuffer.wrap(b, 0, got).order(ByteOrder.LITTLE_ENDIAN);
            float[] w = new float[got / 2];
            for (int i = 0; i < w.length; i++) w[i] = bb.getShort() / 32768f;
            f.setLastModified(System.currentTimeMillis());
            putMem(key, w);
            return w;
        } catch (Exception e) {
            return null;
        }
    }

    static void put(Context c, String key, float[] w) {
        if (w == null || w.length == 0) return;
        putMem(key, w);
        File f = new File(dir(c), key + ".pcm");
        try (FileOutputStream o = new FileOutputStream(f)) {
            ByteBuffer bb = ByteBuffer.allocate(w.length * 2).order(ByteOrder.LITTLE_ENDIAN);
            for (float v : w) {
                int s = Math.round(v * 32767f);
                bb.putShort((short) Math.max(-32768, Math.min(32767, s)));
            }
            o.write(bb.array());
        } catch (Exception ignored) { }
        synchronized (PhraseCache.class) {
            if (diskBytes < 0) diskBytes = sizeOnDisk(c);
            diskBytes += w.length * 2L;
            if (diskBytes > limitMb(c) * 1048576L) prune(c);
        }
    }

    private static synchronized void putMem(String key, float[] w) {
        float[] old = mem.put(key, w);
        if (old != null) memBytes -= old.length * 4L;
        memBytes += w.length * 4L;
        Iterator<Map.Entry<String, float[]>> it = mem.entrySet().iterator();
        while (memBytes > MEM_MAX && it.hasNext()) {
            Map.Entry<String, float[]> e = it.next();
            memBytes -= e.getValue().length * 4L;
            it.remove();
        }
    }

    private static long sizeOnDisk(Context c) {
        File[] fs = dir(c).listFiles();
        long total = 0;
        if (fs != null) for (File f : fs) total += f.length();
        return total;
    }

    static synchronized void prune(Context c) {
        File[] fs = dir(c).listFiles();
        if (fs == null) return;
        long total = 0;
        for (File f : fs) total += f.length();
        long max = limitMb(c) * 1048576L;
        if (total > max) {
            Arrays.sort(fs, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
            for (File f : fs) {
                if (total <= max * 8 / 10) break;
                total -= f.length();
                f.delete();
            }
        }
        diskBytes = total;
    }

    static synchronized String stats(Context c) {
        File[] fs = dir(c).listFiles();
        long total = 0;
        int n = 0;
        if (fs != null) for (File f : fs) { total += f.length(); n++; }
        return n + " фраз, " + (total / 1048576) + " МБ";
    }

    static synchronized void clear(Context c) {
        mem.clear();
        memBytes = 0;
        File[] fs = dir(c).listFiles();
        if (fs != null) for (File f : fs) f.delete();
        diskBytes = 0;
    }
}
