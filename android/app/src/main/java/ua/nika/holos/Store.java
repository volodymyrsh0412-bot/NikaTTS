package ua.nika.holos;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

/**
 * Завантаження моделі один раз. Якісна — з Hugging Face; стиснута й потокова (версія 10, два файли) —
 * з репозиторію оновлень.
 */
final class Store {
    static final String MODEL_URL = "https://huggingface.co/vasyadeva/StyleTTS2-UA-Denys/resolve/main/model.onnx";

    interface Progress {
        void onProgress(int percent, long done, long total);
        void onDone(boolean ok, String error);
    }

    private static volatile boolean running = false;

    private Store() { }

    static boolean running() {
        return running;
    }

    static String rel(String tag, String file) {
        return "https://github.com/" + BuildConfig.UPDATE_REPO + "/releases/download/" + tag + "/" + file;
    }

    /** Пари «адреса — файл» для варіанта моделі. */
    static List<String[]> files(Context c, String variant) {
        List<String[]> out = new ArrayList<>();
        if (Engine.SPLIT.equals(variant)) {
            out.add(new String[]{rel("model-split", "front.onnx"), SplitEngine.frontFile(c).getAbsolutePath()});
            out.add(new String[]{rel("model-split", "decoder.onnx"), SplitEngine.decFile(c).getAbsolutePath()});
        } else if (Engine.INT8.equals(variant)) {
            out.add(new String[]{rel("model-int8", "model-int8.onnx"), Engine.model(c, variant).getAbsolutePath()});
        } else {
            out.add(new String[]{MODEL_URL, Engine.model(c, variant).getAbsolutePath()});
        }
        return out;
    }

    static void downloadModel(Context ctx, String variant, Progress p) {
        if (running) return;
        running = true;
        final Context c = ctx.getApplicationContext();
        final Handler main = new Handler(Looper.getMainLooper());
        final List<String[]> list = files(c, variant);
        new Thread(() -> {
            String err = null;
            try {
                for (int i = 0; i < list.size(); i++) {
                    final int idx = i;
                    fetch(c, list.get(i)[0], new File(list.get(i)[1]), (pct, d, t) -> main.post(() ->
                            p.onProgress(pct < 0 ? -1 : (idx * 100 + pct) / list.size(), d, t)));
                }
                Journal.add(c, "модель " + variant + " завантажено");
            } catch (Exception e) {
                err = String.valueOf(e.getMessage());
                Journal.add(c, "модель не завантажено: " + e);
            }
            running = false;
            final String fe = err;
            main.post(() -> p.onDone(fe == null, fe));
        }).start();
    }

    interface Tick {
        void tick(int pct, long done, long total);
    }

    static void fetch(Context c, String url, File dest, Tick tick) throws Exception {
        File part = new File(dest.getAbsolutePath() + ".part");
        String u = url;
        HttpURLConnection conn = null;
        for (int hop = 0; hop < 6; hop++) {
            conn = (HttpURLConnection) new URL(u).openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(20000);
            conn.setReadTimeout(60000);
            int code = conn.getResponseCode();
            if (code >= 300 && code < 400) {
                String loc = conn.getHeaderField("Location");
                conn.disconnect();
                if (loc == null) throw new IllegalStateException("redirect");
                u = new URL(new URL(u), loc).toString();
                conn = null;
                continue;
            }
            if (code < 200 || code > 299) throw new IllegalStateException("HTTP " + code + " " + url);
            break;
        }
        if (conn == null) throw new IllegalStateException("too many redirects");
        long total = conn.getContentLengthLong();
        long done = 0;
        int last = -2;
        try (InputStream in = conn.getInputStream(); OutputStream out = new FileOutputStream(part)) {
            byte[] buf = new byte[1 << 16];
            int r;
            while ((r = in.read(buf)) > 0) {
                out.write(buf, 0, r);
                done += r;
                int pct = total > 0 ? (int) (done * 100 / total) : -1;
                if (pct != last) {
                    last = pct;
                    tick.tick(pct, done, total);
                }
            }
        } finally {
            conn.disconnect();
        }
        if (total > 0 && done != total) {
            part.delete();
            throw new IllegalStateException("неповний файл " + done + "/" + total);
        }
        dest.delete();
        if (!part.renameTo(dest)) throw new IllegalStateException("rename");
    }
}
