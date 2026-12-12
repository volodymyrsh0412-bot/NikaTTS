package ua.nika.holos;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.FloatBuffer;
import java.nio.LongBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;

/**
 * Версія 16: легка нейромережа Piper (VITS) через ONNX Runtime. Одна модель на файл; у пам'яті тримаються не більше
 * двох (наприклад, українська й російська). Звук моделі (22 050 або 16 000 Гц) переводиться в 24 000 Гц, як у решти
 * програми, щоб пам'ять фраз і швидкість працювали однаково.
 */
final class PiperEngine {
    static final class Model {
        String file;
        OrtSession session;
        final Map<String, Integer> ids = new HashMap<>();
        boolean text;
        /** Версія 17: голос «Ніка» українська читає знаки вимови IPA нашого словника (як учитель), а не букви. */
        boolean ipa;
        boolean hasSid;
        /** Ніка TTS 7: мультиголос — вимова за мовою шматка (uk — IPA словника, ru і en — espeak). */
        boolean multi;
        int rate = 22050;
        float noise = 0.667f, length = 1f, noiseW = 0.8f;
        String espeak = "";
    }

    private static OrtEnvironment env;
    private static final LinkedHashMap<String, Model> models = new LinkedHashMap<>(4, 0.75f, true);
    static volatile String lastError = "";

    private PiperEngine() { }

    static synchronized Model get(Context c, PiperVoices.PV v) throws Exception {
        Model m = models.get(v.file);
        if (m != null) return m;
        if (!PiperVoices.have(c, v)) throw new IllegalStateException(c.getString(R.string.err_no_piper, v.name));
        while (models.size() >= 2) {
            String eldest = models.keySet().iterator().next();
            Model old = models.remove(eldest);
            try { if (old != null && old.session != null) old.session.close(); } catch (Exception ignored) { }
        }
        long t0 = System.currentTimeMillis();
        m = new Model();
        m.file = v.file;
        File cf = PiperVoices.cfg(c, v);
        JSONObject cfg = new JSONObject(new String(Files.readAllBytes(cf.toPath()), StandardCharsets.UTF_8));
        m.text = "text".equals(cfg.optString("phoneme_type", "espeak"));
        JSONObject audio = cfg.optJSONObject("audio");
        if (audio != null) m.rate = audio.optInt("sample_rate", 22050);
        JSONObject inf = cfg.optJSONObject("inference");
        if (inf != null) {
            m.noise = (float) inf.optDouble("noise_scale", 0.667);
            m.length = (float) inf.optDouble("length_scale", 1.0);
            m.noiseW = (float) inf.optDouble("noise_w", 0.8);
        }
        JSONObject es = cfg.optJSONObject("espeak");
        if (es != null) m.espeak = es.optString("voice", "");
        JSONObject map = cfg.getJSONObject("phoneme_id_map");
        for (Iterator<String> it = map.keys(); it.hasNext(); ) {
            String k = it.next();
            Object val = map.get(k);
            int id = val instanceof JSONArray ? ((JSONArray) val).getInt(0) : map.getInt(k);
            m.ids.put(k, id);
        }
        JSONObject nk = cfg.optJSONObject("nika");
        m.multi = nk != null && nk.optBoolean("multi", false);
        m.ipa = !m.multi && m.text && !m.ids.containsKey("а") && m.ids.containsKey("ɪ");
        if (env == null) env = OrtEnvironment.getEnvironment();
        OrtSession.SessionOptions o = new OrtSession.SessionOptions();
        o.setIntraOpNumThreads(threads(c));
        o.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);
        m.session = env.createSession(PiperVoices.model(c, v).getAbsolutePath(), o);
        m.hasSid = m.session.getInputNames().contains("sid");
        models.put(v.file, m);
        Journal.add(c, "легкий голос " + v.file + " завантажено за " + (System.currentTimeMillis() - t0) + " мс, "
                + (m.multi ? "мультиголос (uk IPA, ru і en espeak)" : m.ipa ? "вимова словника (IPA)" : m.text ? "букви" : "вимова espeak " + m.espeak) + ", " + m.rate + " Гц, знаків " + m.ids.size()
                + ", потоків " + threads(c));
        lastError = "";
        return m;
    }

    /** Версія 16: легкій моделі вистачає менше потоків; більше — лише гріє телефон. */
    static int threads(Context c) {
        return c.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE).getInt("piper_threads", 2);
    }

    static synchronized void forget(String file) {
        Model m = models.remove(file);
        try { if (m != null && m.session != null) m.session.close(); } catch (Exception ignored) { }
    }

    static synchronized void reset() {
        for (Model m : models.values()) {
            try { if (m.session != null) m.session.close(); } catch (Exception ignored) { }
        }
        models.clear();
    }

    /** Знаки вимови -> номери для моделі: ^ _ (знак _)* $, як у самого Piper. Незнайомі знаки пропускаються. */
    static long[] ids(Model m, List<String> phonemes) {
        int pad = m.ids.containsKey("_") ? m.ids.get("_") : 0;
        int bos = m.ids.containsKey("^") ? m.ids.get("^") : 1;
        int eos = m.ids.containsKey("$") ? m.ids.get("$") : 2;
        long[] out = new long[phonemes.size() * 2 + 3];
        int n = 0;
        out[n++] = bos;
        out[n++] = pad;
        for (String p : phonemes) {
            Integer id = m.ids.get(p);
            if (id == null) continue;
            out[n++] = id;
            out[n++] = pad;
        }
        out[n++] = eos;
        long[] r = new long[n];
        System.arraycopy(out, 0, r, 0, n);
        return r;
    }

    /** Звук (24 000 Гц). speed — швидкість самої моделі (1 = звичайна). */
    static float[] run(Model m, long[] ids, float speed, int speaker) throws Exception {
        if (ids.length < 4) return new float[0];
        float ls = m.length / Math.max(0.3f, speed);
        Map<String, OnnxTensor> in = new HashMap<>();
        float[] y;
        try {
            in.put("input", OnnxTensor.createTensor(env, LongBuffer.wrap(ids), new long[]{1, ids.length}));
            in.put("input_lengths", OnnxTensor.createTensor(env, LongBuffer.wrap(new long[]{ids.length}), new long[]{1}));
            in.put("scales", OnnxTensor.createTensor(env, FloatBuffer.wrap(new float[]{m.noise, ls, m.noiseW}), new long[]{3}));
            if (m.hasSid) {
                in.put("sid", OnnxTensor.createTensor(env, LongBuffer.wrap(new long[]{Math.max(0, speaker)}), new long[]{1}));
            }
            try (OrtSession.Result r = m.session.run(in)) {
                FloatBuffer fb = ((OnnxTensor) r.get(0)).getFloatBuffer();
                y = new float[fb.remaining()];
                fb.get(y);
            }
        } finally {
            for (OnnxTensor t : in.values()) t.close();
        }
        return resample(y, m.rate, Engine.RATE);
    }

    static float[] resample(float[] x, int from, int to) {
        if (from == to || x.length == 0) return x;
        int n = (int) ((long) x.length * to / from);
        float[] y = new float[n];
        double step = (double) from / to;
        for (int i = 0; i < n; i++) {
            double p = i * step;
            int a = (int) p;
            double f = p - a;
            float va = x[Math.min(a, x.length - 1)], vb = x[Math.min(a + 1, x.length - 1)];
            y[i] = (float) (va + (vb - va) * f);
        }
        return y;
    }
}
