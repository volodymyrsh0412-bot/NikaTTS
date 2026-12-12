package ua.nika.holos;

/** Прискорення або сповільнення звуку без зміни висоти голосу (WSOLA), і обрізання тиші на краях. */
final class Stretch {
    private Stretch() { }

    /** factor > 1: швидше (коротше). */
    static float[] apply(float[] x, float factor, int rate) {
        if (x.length == 0 || Math.abs(factor - 1f) < 0.02f) return x;
        int n = rate * 24 / 1000;          // кадр 24 мс
        if ((n & 1) == 1) n++;
        int h = n / 2;                      // крок виходу
        int search = rate * 6 / 1000;       // пошук збігу ±6 мс
        if (x.length < n + 2 * search + h) return x;
        float[] w = new float[n];
        for (int i = 0; i < n; i++) w[i] = (float) (0.5 - 0.5 * Math.cos(2 * Math.PI * i / n));
        int frames = (int) ((x.length - n - search) / (h * factor));
        if (frames < 2) return x;
        float[] out = new float[frames * h + n];
        float[] wsum = new float[out.length];
        int prev = 0;
        for (int k = 0; k < frames; k++) {
            int nom = Math.round(k * h * factor);
            int best = Math.min(nom, x.length - n);
            if (k > 0) {
                int target = prev + h;
                if (target + h <= x.length) {
                    double bestC = -Double.MAX_VALUE;
                    for (int d = -search; d <= search; d += 2) {
                        int p = nom + d;
                        if (p < 0 || p + n > x.length) continue;
                        double c = 0;
                        for (int i = 0; i < h; i += 2) c += x[p + i] * x[target + i];
                        if (c > bestC) { bestC = c; best = p; }
                    }
                }
            }
            int o = k * h;
            for (int i = 0; i < n; i++) {
                out[o + i] += x[best + i] * w[i];
                wsum[o + i] += w[i];
            }
            prev = best;
        }
        for (int i = 0; i < out.length; i++) if (wsum[i] > 1e-3f) out[i] /= wsum[i];
        return out;
    }

    /** Прибрати тишу на початку й у кінці, лишивши трохи (щоб Ніка відповідала швидше). */
    static float[] trim(float[] x, int rate) {
        float thr = 0.01f;
        int keep = rate * 30 / 1000;
        int a = 0, b = x.length - 1;
        while (a < x.length && Math.abs(x[a]) < thr) a++;
        while (b > a && Math.abs(x[b]) < thr) b--;
        if (a >= b) return new float[0];
        a = Math.max(0, a - keep);
        b = Math.min(x.length - 1, b + keep * 2);
        float[] r = new float[b - a + 1];
        System.arraycopy(x, a, r, 0, r.length);
        return r;
    }

    /**
     * Версія 4: скоротити довгу тишу всередині звуку до maxMs (модель ставить довгі паузи на комах і крапках).
     * Тиша = відрізок, де гучність нижча за 2 % від найгучнішого місця.
     */
    static float[] shortenPauses(float[] x, int rate, int maxMs) {
        if (x.length == 0) return x;
        float peak = 0;
        for (float v : x) peak = Math.max(peak, Math.abs(v));
        if (peak <= 0) return x;
        float thr = peak * 0.02f;
        int win = rate / 100; // 10 мс
        int max = rate * maxMs / 1000;
        float[] out = new float[x.length];
        int o = 0, i = 0;
        while (i < x.length) {
            int end = Math.min(x.length, i + win);
            float m = 0;
            for (int k = i; k < end; k++) m = Math.max(m, Math.abs(x[k]));
            if (m >= thr) {
                System.arraycopy(x, i, out, o, end - i);
                o += end - i;
                i = end;
                continue;
            }
            int j = end;
            while (j < x.length) {
                int e2 = Math.min(x.length, j + win);
                float m2 = 0;
                for (int k = j; k < e2; k++) m2 = Math.max(m2, Math.abs(x[k]));
                if (m2 >= thr) break;
                j = e2;
            }
            int len = j - i;
            if (len <= max) {
                System.arraycopy(x, i, out, o, len);
                o += len;
            } else {
                int half = max / 2;
                System.arraycopy(x, i, out, o, half);
                o += half;
                System.arraycopy(x, j - (max - half), out, o, max - half);
                o += max - half;
            }
            i = j;
        }
        float[] r = new float[o];
        System.arraycopy(out, 0, r, 0, o);
        return r;
    }

    /** Версія 10: тиша лише на початку (перший шматок) або лише в кінці (останній шматок). */
    static float[] trimLead(float[] x, int rate) {
        int keep = rate * 30 / 1000, a = 0;
        while (a < x.length && Math.abs(x[a]) < 0.01f) a++;
        a = Math.max(0, a - keep);
        if (a == 0) return x;
        float[] r = new float[x.length - a];
        System.arraycopy(x, a, r, 0, r.length);
        return r;
    }

    static float[] trimTail(float[] x, int rate) {
        int keep = rate * 60 / 1000, b = x.length - 1;
        while (b > 0 && Math.abs(x[b]) < 0.01f) b--;
        b = Math.min(x.length - 1, b + keep);
        if (b >= x.length - 1) return x;
        float[] r = new float[b + 1];
        System.arraycopy(x, 0, r, 0, r.length);
        return r;
    }

    static byte[] pcm16(float[] x, float gain) {
        byte[] b = new byte[x.length * 2];
        for (int i = 0; i < x.length; i++) {
            int v = Math.round(x[i] * gain * 32767f);
            if (v > 32767) v = 32767;
            if (v < -32768) v = -32768;
            b[2 * i] = (byte) v;
            b[2 * i + 1] = (byte) (v >> 8);
        }
        return b;
    }
}
