package ua.nika.holos;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.ByteOrder;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;

/**
 * Словники «слово -> номери знаків для моделі» (наголос і вимова вже готові). Версія 10: два словники —
 * український (lex.bin) і російський (lex_ru.bin). З програми копіюються один раз у пам'ять телефона.
 */
final class Lexicon {
    static final Lexicon UK = new Lexicon("lex.bin", "lex_ver");
    static final Lexicon RU = new Lexicon("lex_ru.bin", "lexru_ver");
    /** Версія 16: вимова espeak для легких голосів Piper (номери в таблиці знаків piper_lex.json). */
    static final Lexicon PUK = new Lexicon("piper_uk.bin", "plexuk_ver");
    static final Lexicon PRU = new Lexicon("piper_ru.bin", "plexru_ver");
    static final Lexicon PEN = new Lexicon("piper_en.bin", "plexen_ver");

    private final String name, verKey;
    private MappedByteBuffer buf;
    private int n, idBytes, koffAt, voffAt, keysAt, valsAt;
    private boolean tried = false;

    private Lexicon(String name, String verKey) {
        this.name = name;
        this.verKey = verKey;
    }

    /** Відкрити обидва словники. */
    static void open(Context c) {
        UK.openOne(c);
        RU.openOne(c);
    }

    static int[] get(String word) {
        return UK.lookup(word);
    }

    static int size() {
        return UK.n;
    }

    int count() {
        return buf == null ? 0 : n;
    }

    boolean loaded() {
        return buf != null && n > 0;
    }

    private synchronized void ensure(Context c) throws Exception {
        File f = new File(c.getFilesDir(), name);
        int ver = c.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE).getInt(verKey, -1);
        if (f.exists() && ver == BuildConfig.VERSION_CODE) return;
        buf = null;
        File tmp = new File(c.getFilesDir(), name + ".part");
        try (InputStream in = c.getAssets().open(name); FileOutputStream out = new FileOutputStream(tmp)) {
            byte[] b = new byte[1 << 16];
            int r;
            while ((r = in.read(b)) > 0) out.write(b, 0, r);
        }
        if (!tmp.renameTo(f)) throw new IllegalStateException("rename " + name);
        c.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE).edit().putInt(verKey, BuildConfig.VERSION_CODE).apply();
    }

    synchronized boolean openOne(Context c) {
        if (buf != null) return true;
        if (tried) return false;
        tried = true;
        try {
            ensure(c);
            try (RandomAccessFile raf = new RandomAccessFile(new File(c.getFilesDir(), name), "r");
                 FileChannel ch = raf.getChannel()) {
                MappedByteBuffer m = ch.map(FileChannel.MapMode.READ_ONLY, 0, ch.size());
                m.order(ByteOrder.LITTLE_ENDIAN);
                if (m.get(0) != 'H' || m.get(1) != 'L' || m.get(2) != 'X' || m.get(3) != '1') throw new IllegalStateException("bad lex");
                n = m.getInt(4);
                int keysLen = m.getInt(8);
                idBytes = m.getInt(16);
                koffAt = 20;
                voffAt = koffAt + (n + 1) * 4;
                keysAt = voffAt + (n + 1) * 4;
                valsAt = keysAt + keysLen;
                buf = m;
            }
            Journal.add(c, "словник " + name + ": слів " + n);
            return true;
        } catch (Exception e) {
            Journal.add(c, "словник " + name + " не відкрито: " + e);
            return false;
        }
    }

    synchronized int[] lookup(String word) {
        if (buf == null || n == 0) return null;
        byte[] key = word.getBytes(StandardCharsets.UTF_8);
        int lo = 0, hi = n - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            int a = buf.getInt(koffAt + mid * 4), b = buf.getInt(koffAt + mid * 4 + 4);
            int cmp = compare(key, keysAt + a, b - a);
            if (cmp == 0) {
                int va = buf.getInt(voffAt + mid * 4), vb = buf.getInt(voffAt + mid * 4 + 4);
                int cnt = (vb - va) / idBytes;
                int[] out = new int[cnt];
                for (int i = 0; i < cnt; i++) {
                    int p = valsAt + va + i * idBytes;
                    out[i] = idBytes == 1 ? (buf.get(p) & 0xff) : (buf.getShort(p) & 0xffff);
                }
                return out;
            }
            if (cmp < 0) hi = mid - 1; else lo = mid + 1;
        }
        return null;
    }

    private int compare(byte[] key, int at, int len) {
        int m = Math.min(key.length, len);
        for (int i = 0; i < m; i++) {
            int x = key[i] & 0xff, y = buf.get(at + i) & 0xff;
            if (x != y) return x - y;
        }
        return key.length - len;
    }
}
