package ua.nika.holos;

import android.content.Context;

import java.io.File;
import java.nio.FloatBuffer;
import java.nio.LongBuffer;
import java.util.HashMap;
import java.util.Map;

import ai.onnxruntime.NodeInfo;
import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OnnxValue;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;
import ai.onnxruntime.TensorInfo;

/** Нейромережа голосу (StyleTTS2, українська) через ONNX Runtime. Звук: 24 000 Гц, моно. */
final class Engine {
    static final int RATE = 24000;
    /** Межі швидкості самої моделі; решту дає Stretch, бо модель поза цими межами говорить гірше. */
    static final float MODEL_MIN = 0.8f, MODEL_MAX = 1.25f;
    /** Версія 7: найбільша швидкість самої моделі (вибирається). Чим швидше говорить сама модель, тим менше звуку їй
     *  треба «намалювати», тож на великій швидкості вона працює помітно швидше. Решту дає Stretch. */
    static final float[] MAX_CHOICES = {1.25f, 1.5f, 1.75f, 2.0f};

    static float modelMax(Context c) {
        return prefs(c).getFloat("model_max", 1.75f);
    }

    private static volatile float curMax = 1.75f;

    private static OrtEnvironment env;
    private static OrtSession session;
    private static String inTokens, inSpeed, inStyle;
    private static int rankTokens = 1, rankSpeed = 0, rankStyle = 2;
    private static boolean speedInverted = false;
    static volatile String lastError = "";

    private Engine() { }

    /** Версія 2: дві моделі на вибір: якісна (повна) і швидка (стиснута int8). */
    static final String FULL = "full", INT8 = "int8", SPLIT = "split";

    /** Версія 10: за замовчуванням потокова модель (швидкий старт), якщо ця збірка її має. */
    static String variant(Context c) {
        String v = prefs(c).getString("variant", null);
        if (v == null || (SPLIT.equals(v) && !SplitEngine.supported(c))) {
            return SplitEngine.supported(c) ? SPLIT : FULL;
        }
        return v;
    }

    static boolean split(Context c) {
        return SPLIT.equals(variant(c));
    }

    /** Чи завантажено файли вибраної моделі. */
    static boolean haveModel(Context c) {
        if (split(c)) return SplitEngine.frontFile(c).exists() && SplitEngine.decFile(c).exists();
        return model(c).exists();
    }

    static File model(Context c) {
        return model(c, variant(c));
    }

    static File model(Context c, String variant) {
        if (SPLIT.equals(variant)) return SplitEngine.decFile(c);
        return new File(c.getFilesDir(), INT8.equals(variant) ? "model-int8.onnx" : "model.onnx");
    }

    static boolean xnnpack(Context c) {
        return prefs(c).getBoolean("xnnpack", true);
    }

    /** Версія 4: скільки фраз готувати одночасно. */
    static int parallel(Context c) {
        return prefs(c).getInt("parallel", 1);
    }

    static boolean npu(Context c) {
        return false; // Версія 6: заміри показали, що нейропроцесор не прискорює цю модель; пункт прибрано.
    }

    static boolean shortPauses(Context c) {
        return prefs(c).getBoolean("short_pauses", true);
    }

    static int threads(Context c) {
        return prefs(c).getInt("threads", Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors())));
    }

    static String describe(Context c) {
        return variant(c) + (npu(c) ? ", нейропроцесор" : "") + ", xnnpack=" + xnnpack(c) + ", потоків=" + threads(c) + ", одночасно=" + parallel(c)
                + ", паузи=" + (shortPauses(c) ? "коротші" : "як є") + ", модель до " + modelMax(c);
    }

    private static android.content.SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE);
    }

    /** Закрити модель (після зміни налаштувань наступна фраза завантажить її наново). */
    static void setModelMax(Context c, float v) {
        prefs(c).edit().putFloat("model_max", v).apply();
        curMax = v;
    }

    static synchronized void reset() {
        SplitEngine.reset();
        try { if (session != null) session.close(); } catch (Exception ignored) { }
        session = null;
        inTokens = inSpeed = inStyle = null;
    }

    static synchronized boolean ready() {
        return session != null || SplitEngine.ready();
    }

    static synchronized boolean load(Context c) {
        if (session != null || SplitEngine.ready()) return true;
        if (!haveModel(c)) {
            lastError = c.getString(R.string.err_no_model);
            return false;
        }
        if (split(c)) {
            try {
                if (!TextFront.load(c)) throw new IllegalStateException("meta.json");
                Lexicon.open(c);
                SplitEngine.load(c, threads(c), xnnpack(c));
                curMax = modelMax(c);
                lastError = "";
                final Context app = c.getApplicationContext();
                new Thread(() -> Prefetch.submit(app, java.util.Arrays.asList(Prefetch.COMMON), false)).start();
                return true;
            } catch (Throwable e) {
                lastError = String.valueOf(e);
                Journal.add(c, "потокова модель не завантажилась: " + e);
                SplitEngine.reset();
                return false;
            }
        }
        File m = model(c);
        long t0 = System.currentTimeMillis();
        try {
            if (!TextFront.load(c)) throw new IllegalStateException("meta.json");
            Lexicon.open(c);
            env = OrtEnvironment.getEnvironment();
            OrtSession.SessionOptions o = new OrtSession.SessionOptions();
            int th = threads(c);
            o.setIntraOpNumThreads(th);
            o.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);
            String accel = "звичайний процесор";
            boolean wantNpu = npu(c);
            if (wantNpu) {
                // Версія 5: нейропроцесор Snapdragon (Qualcomm QNN, HTP). Частини моделі, які він не вміє, лишаються процесору.
                try {
                    String libDir = c.getApplicationInfo().nativeLibraryDir;
                    android.system.Os.setenv("ADSP_LIBRARY_PATH", libDir, true);
                    Map<String, String> q = new HashMap<>();
                    q.put("backend_path", "libQnnHtp.so");
                    q.put("htp_performance_mode", "burst");
                    q.put("enable_htp_fp16_precision", "1");
                    o.addQnn(q);
                    accel = "нейропроцесор (QNN)";
                } catch (Throwable e) {
                    accel = "нейропроцесор недоступний: " + e;
                    wantNpu = false;
                }
            }
            if (!wantNpu && xnnpack(c)) {
                try {
                    Map<String, String> xo = new HashMap<>();
                    xo.put("intra_op_num_threads", String.valueOf(th));
                    o.addXnnpack(xo);
                    accel = "XNNPACK";
                } catch (Throwable e) {
                    accel = "XNNPACK недоступний: " + e;
                }
            }
            long tc = System.currentTimeMillis();
            try {
                session = env.createSession(m.getAbsolutePath(), o);
            } catch (Throwable e) {
                if (!accel.equals("XNNPACK") && !accel.startsWith("нейропроцесор (QNN)")) throw e;
                Journal.add(c, accel + " не запустився, пробую звичайний процесор: " + e);
                OrtSession.SessionOptions o2 = new OrtSession.SessionOptions();
                o2.setIntraOpNumThreads(th);
                o2.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);
                session = env.createSession(m.getAbsolutePath(), o2);
                accel = "звичайний процесор (" + accel + " не підійшов)";
            }
            accel += ", сесія створена за " + (System.currentTimeMillis() - tc) + " мс";
            Journal.add(c, "режим: " + describe(c) + ", " + accel);
            StringBuilder info = new StringBuilder();
            for (Map.Entry<String, NodeInfo> e : session.getInputInfo().entrySet()) {
                String name = e.getKey();
                int rank = 1;
                if (e.getValue().getInfo() instanceof TensorInfo) {
                    rank = ((TensorInfo) e.getValue().getInfo()).getShape().length;
                }
                info.append(name).append(" ранг ").append(rank).append("; ");
                String low = name.toLowerCase();
                if (low.contains("token") || low.contains("text") || low.contains("input_ids")) { inTokens = name; rankTokens = rank; }
                else if (low.contains("speed")) { inSpeed = name; rankSpeed = rank; }
                else { inStyle = name; rankStyle = rank; }
            }
            Journal.add(c, "модель завантажено за " + (System.currentTimeMillis() - t0) + " мс, входи: " + info);
            if (inTokens == null || inStyle == null) throw new IllegalStateException("входи моделі: " + info);
            speedInverted = c.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE).getBoolean("speed_inv_" + variant(c) + BuildConfig.VERSION_CODE, false);
            if (!c.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE).contains("speed_inv_" + variant(c) + BuildConfig.VERSION_CODE)) {
                detectSpeed(c);
            }
            curMax = modelMax(c);
            lastError = "";
            // Версія 8: одразу тихо приготувати часті слова Ніки.
            final Context app = c.getApplicationContext();
            new Thread(() -> Prefetch.submit(app, java.util.Arrays.asList(Prefetch.COMMON), false)).start();
            return true;
        } catch (Throwable e) {
            lastError = String.valueOf(e);
            Journal.add(c, "модель не завантажено: " + e);
            try { if (session != null) session.close(); } catch (Exception ignored) { }
            session = null;
            return false;
        }
    }

    /** Перевірити, чи «швидкість» моделі більша = швидше (довжина звуку менша). */
    private static void detectSpeed(Context c) throws Exception {
        Voices.V v = Voices.chosen(c);
        if (v == null) return;
        float[] st = Voices.style(c, v.id);
        long[] t = TextFront.tokens("Перевірка швидкості мовлення.");
        int slow = runRaw(t, 0.8f, st).length;
        int fast = runRaw(t, 1.25f, st).length;
        speedInverted = fast > slow;
        c.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean("speed_inv_" + variant(c) + BuildConfig.VERSION_CODE, speedInverted).apply();
        Journal.add(c, "напрям швидкості: 0.8 -> " + slow + ", 1.25 -> " + fast + (speedInverted ? " (обернено)" : ""));
    }

    /** Озвучити шматок: номери знаків, швидкість моделі, стиль голосу. */
    /** Версія 4: без блокування, щоб кілька фраз могли готуватися одночасно (ONNX Runtime це дозволяє). */
    static float[] run(long[] tokens, float speed, float[] style) throws Exception {
        float s = Math.max(MODEL_MIN, Math.min(curMax, speed));
        if (speedInverted) s = 1f / s;
        return runRaw(tokens, s, style);
    }

    private static float[] runRaw(long[] tokens, float speed, float[] style) throws Exception {
        OrtSession sess = session;
        if (sess == null) throw new IllegalStateException("model not loaded");
        Map<String, OnnxTensor> in = new HashMap<>();
        try {
            long[] tShape = rankTokens >= 2 ? new long[]{1, tokens.length} : new long[]{tokens.length};
            in.put(inTokens, OnnxTensor.createTensor(env, LongBuffer.wrap(tokens), tShape));
            if (inSpeed != null) {
                long[] sShape = rankSpeed == 0 ? new long[0] : (rankSpeed == 1 ? new long[]{1} : new long[]{1, 1});
                in.put(inSpeed, OnnxTensor.createTensor(env, FloatBuffer.wrap(new float[]{speed}), sShape));
            }
            long[] stShape = rankStyle >= 2 ? new long[]{1, style.length} : new long[]{style.length};
            in.put(inStyle, OnnxTensor.createTensor(env, FloatBuffer.wrap(style), stShape));
            try (OrtSession.Result r = sess.run(in)) {
                OnnxValue v = r.get(0);
                FloatBuffer fb = ((OnnxTensor) v).getFloatBuffer();
                float[] out = new float[fb.remaining()];
                fb.get(out);
                return out;
            }
        } finally {
            for (OnnxTensor t : in.values()) t.close();
        }
    }
}
