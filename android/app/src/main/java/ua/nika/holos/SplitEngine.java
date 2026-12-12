package ua.nika.holos;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.FloatBuffer;
import java.nio.LongBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OnnxValue;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;

/**
 * Версія 10: модель у двох частинах (потокова). front.onnx швидко перетворює текст на дані для вокодера,
 * decoder.onnx малює звук вікнами (спершу коротке вікно, далі довші), і кожне вікно одразу віддається.
 * Між вікнами — плавне перекриття, щоб не було клацань. Налаштування вікон — у assets/split.json (з GitHub).
 */
final class SplitEngine {
    interface Chunk {
        /** Готовий шматок звуку (last: останній). Повернути false, щоб зупинитися. */
        boolean on(float[] audio, boolean last);
    }

    interface Abort {
        boolean abort();
    }

    private static OrtEnvironment env;
    private static OrtSession front, dec;
    private static JSONObject cfg;
    private static int[] axes, ratios;
    private static float spf;
    private static int ctx, ov, firstW, W, tokRank;
    private static String[] decIn;
    static volatile String info = "";

    private SplitEngine() { }

    static File frontFile(Context c) {
        return new File(c.getFilesDir(), "front.onnx");
    }

    static File decFile(Context c) {
        return new File(c.getFilesDir(), "decoder.onnx");
    }

    static boolean supported(Context c) {
        try {
            c.getAssets().open("split.json").close();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    static synchronized boolean ready() {
        return front != null && dec != null;
    }

    static synchronized void reset() {
        try { if (front != null) front.close(); } catch (Exception ignored) { }
        try { if (dec != null) dec.close(); } catch (Exception ignored) { }
        front = dec = null;
    }

    static synchronized void load(Context c, int threads, boolean xnnpack) throws Exception {
        if (ready()) return;
        cfg = new JSONObject(new String(Voices.read(c, "split.json"), "UTF-8"));
        JSONArray roles = cfg.getJSONArray("roles");
        axes = new int[roles.length()];
        ratios = new int[roles.length()];
        for (int i = 0; i < axes.length; i++) {
            axes[i] = roles.getJSONObject(i).getInt("axis");
            ratios[i] = roles.getJSONObject(i).getInt("ratio");
        }
        JSONArray di = cfg.getJSONArray("decInputs");
        decIn = new String[di.length()];
        for (int i = 0; i < decIn.length; i++) decIn[i] = di.getString(i);
        spf = (float) cfg.getDouble("samplesPerFrame");
        ctx = cfg.optInt("ctx", 8);
        ov = Math.min(ctx, cfg.optInt("overlap", 2));
        firstW = cfg.optInt("firstWindow", 12);
        W = cfg.optInt("window", 32);
        tokRank = cfg.optInt("tokRank", 1);
        env = OrtEnvironment.getEnvironment();
        long t0 = System.currentTimeMillis();
        front = env.createSession(frontFile(c).getAbsolutePath(), opts(threads, xnnpack));
        dec = env.createSession(decFile(c).getAbsolutePath(), opts(threads, xnnpack));
        info = "потокова: кадр " + spf + " відліків, вікна " + firstW + "/" + W + ", запас " + ctx + ", перекриття " + ov
                + ", завантажено за " + (System.currentTimeMillis() - t0) + " мс";
        Journal.add(c, info);
    }

    private static OrtSession.SessionOptions opts(int threads, boolean xnnpack) throws Exception {
        OrtSession.SessionOptions o = new OrtSession.SessionOptions();
        o.setIntraOpNumThreads(threads);
        o.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);
        if (xnnpack) {
            try {
                Map<String, String> xo = new HashMap<>();
                xo.put("intra_op_num_threads", String.valueOf(threads));
                o.addXnnpack(xo);
            } catch (Throwable ignored) { }
        }
        return o;
    }

    /** Звук фрази вікнами. speed — швидкість самої моделі. Повертає false, якщо зупинено. */
    static boolean stream(long[] tokens, float speed, float[] style, Chunk out, Abort abort) throws Exception {
        OrtSession f = front, d = dec;
        if (f == null || d == null) throw new IllegalStateException("split not loaded");
        List<float[]> data = new ArrayList<>();
        List<long[]> shapes = new ArrayList<>();
        Map<String, OnnxTensor> in = new HashMap<>();
        try {
            long[] ts = tokRank >= 2 ? new long[]{1, tokens.length} : new long[]{tokens.length};
            in.put("tokens", OnnxTensor.createTensor(env, LongBuffer.wrap(tokens), ts));
            in.put("speed", OnnxTensor.createTensor(env, FloatBuffer.wrap(new float[]{speed}), new long[0]));
            in.put("s_prev", OnnxTensor.createTensor(env, FloatBuffer.wrap(style), new long[]{1, style.length}));
            try (OrtSession.Result r = f.run(in)) {
                for (int i = 0; i < r.size(); i++) {
                    OnnxValue v = r.get(i);
                    OnnxTensor t = (OnnxTensor) v;
                    long[] sh = t.getInfo().getShape();
                    FloatBuffer fb = t.getFloatBuffer();
                    float[] a = new float[fb.remaining()];
                    fb.get(a);
                    data.add(a);
                    shapes.add(sh);
                }
            }
        } finally {
            for (OnnxTensor t : in.values()) t.close();
        }
        int asrI = -1;
        for (int i = 0; i < axes.length; i++) if (axes[i] == 2) { asrI = i; break; }
        if (asrI < 0) throw new IllegalStateException("no asr");
        int T = (int) shapes.get(asrI)[2];
        int fade = Math.round(ov * spf);
        float[] tail = null;
        int start = 0;
        boolean first = true;
        while (start < T) {
            if (abort != null && abort.abort()) return false;
            int end = Math.min(T, start + (first ? firstW : W));
            if (T - end < W / 3) end = T; // не лишати крихітного останнього вікна
            int a = Math.max(0, start - ctx), b = Math.min(T, end + ctx);
            Map<String, OnnxTensor> din = new HashMap<>();
            float[] y;
            try {
                for (int i = 0; i < decIn.length; i++) {
                    float[] src = data.get(i);
                    long[] sh = shapes.get(i);
                    float[] part;
                    long[] psh;
                    if (axes[i] == 2) {
                        int C = (int) sh[1], len = b - a;
                        part = new float[C * len];
                        for (int ch = 0; ch < C; ch++) System.arraycopy(src, ch * T + a, part, ch * len, len);
                        psh = new long[]{sh[0], C, len};
                    } else if (axes[i] == 1) {
                        int L = (int) sh[1], r = ratios[i];
                        int from = Math.min(L, a * r), to = Math.min(L, b * r);
                        part = new float[to - from];
                        System.arraycopy(src, from, part, 0, to - from);
                        psh = new long[]{sh[0], to - from};
                    } else {
                        part = src;
                        psh = sh;
                    }
                    din.put(decIn[i], OnnxTensor.createTensor(env, FloatBuffer.wrap(part), psh));
                }
                try (OrtSession.Result r = d.run(din)) {
                    FloatBuffer fb = ((OnnxTensor) r.get(0)).getFloatBuffer();
                    y = new float[fb.remaining()];
                    fb.get(y);
                }
            } finally {
                for (OnnxTensor t : din.values()) t.close();
            }
            int g0 = start > 0 ? Math.max(0, start - ov) : 0;
            int s0 = Math.round((g0 - a) * spf), s1 = Math.min(y.length, Math.round((end - a) * spf));
            if (s1 <= s0) { start = end; first = false; continue; }
            float[] seg = new float[s1 - s0];
            System.arraycopy(y, s0, seg, 0, seg.length);
            if (tail != null) {
                int n = Math.min(tail.length, seg.length);
                for (int k = 0; k < n; k++) {
                    float w = (k + 1f) / (n + 1f);
                    seg[k] = tail[k] * (1 - w) + seg[k] * w;
                }
            }
            float[] emit;
            if (end < T && seg.length > fade * 2) {
                emit = new float[seg.length - fade];
                System.arraycopy(seg, 0, emit, 0, emit.length);
                tail = new float[fade];
                System.arraycopy(seg, seg.length - fade, tail, 0, fade);
            } else {
                emit = seg;
                tail = null;
            }
            if (!out.on(emit, end >= T)) return false;
            start = end;
            first = false;
        }
        return true;
    }
}
