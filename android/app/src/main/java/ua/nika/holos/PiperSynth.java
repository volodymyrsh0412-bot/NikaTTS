package ua.nika.holos;

import android.content.Context;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Версія 16: озвучення легкими голосами Piper. Текст ділиться на частини, як і раніше (по комах і крапках), кожна
 * частина — на шматки за мовою; кожен шматок береться з пам'яті фраз або готується (це швидко) і одразу звучить.
 */
final class PiperSynth {
    /** Найбільша швидкість самої моделі; швидше — підганяє Stretch. */
    static final float MODEL_MAX = 2.0f;

    private PiperSynth() { }

    static boolean ready(Context c) {
        PiperText.load(c);
        for (String l : PiperVoices.LANGS) if (Mix.voiceFor(c, l) != null) return true;
        return false;
    }

    /** Після запуску: відкрити словники й тихо приготувати часті слова Ніки. */
    static void warm(Context c) {
        final Context app = c.getApplicationContext();
        new Thread(() -> {
            if (!ready(app)) return;
            Prefetch.submit(app, java.util.Arrays.asList(Prefetch.COMMON), false);
        }).start();
    }

    private static float modelSpeed(float eff) {
        float s = Math.max(0.5f, Math.min(MODEL_MAX, eff));
        return Math.round(s * 20f) / 20f;
    }

    /** Ефективна швидкість шматка: швидкість Ніки × власна швидкість голосу. */
    static float eff(Context c, PiperVoices.PV v, float rate) {
        return Math.max(0.3f, rate) * Voices.speed(c, v.id) / 100f;
    }

    /** Звук одного шматка (з пам'яті або наново). hit[0] = чи з пам'яті. null — зупинено. */
    static float[] render(Context c, PiperText.Run r, float rate, boolean shorten, boolean[] hit) throws Exception {
        if (Mix.isSysPv(r.voice)) return renderSys(c, r, rate, shorten, hit);
        float eff = eff(c, r.voice, rate);
        float ms = modelSpeed(eff);
        String key = PhraseCache.key(r.voice.id + "|" + r.lang, "piper", ms, shorten, r.text);
        boolean mem = PhraseCache.on(c);
        float[] w = mem ? PhraseCache.get(c, key) : null;
        if (w != null) {
            if (hit != null) hit[0] = true;
        } else {
            PiperEngine.Model m = PiperEngine.get(c, r.voice);
            List<String> ph = PiperText.phonemes(m, r.lang, r.text);
            w = PiperEngine.run(m, PiperEngine.ids(m, ph), ms, r.voice.speaker);
            w = Stretch.trim(w, Engine.RATE);
            if (shorten) w = Stretch.shortenPauses(w, Engine.RATE, 150);
            w = normalize(w);
            if (mem) PhraseCache.put(c, key, w);
        }
        float rest = eff / ms;
        // Версія 17: тон голосу (висота) і гучність (до 300 %), після пам'яті фраз, щоб пам'ять лишалась дійсною.
        float tone = Voices.tone(c, r.voice.id) / 100f;
        if (Math.abs(tone - 1f) > 0.02f) {
            w = PiperEngine.resample(w, Engine.RATE, Math.round(Engine.RATE / tone));
            rest = rest / tone;
        }
        if (Math.abs(rest - 1f) > 0.06f) w = Stretch.apply(w, rest, Engine.RATE);
        return gain(w, Voices.volume(c, r.voice.id) / 100f);
    }

    /**
     * Ніка TTS 4: шматок голосом іншого синтезатора. Швидкість і тон задає сам синтезатор, гучність — як для «Ніки».
     */
    private static float[] renderSys(Context c, PiperText.Run r, float rate, boolean shorten, boolean[] hit) throws Exception {
        String s = r.voice.file;
        float eff = Math.round(eff(c, r.voice, rate) * 20f) / 20f;
        float tone = Voices.tone(c, r.voice.id) / 100f;
        String key = PhraseCache.key("mix|" + s + "|" + tone, "sys", eff, shorten, r.text);
        boolean mem = PhraseCache.on(c);
        float[] w = mem ? PhraseCache.get(c, key) : null;
        if (w != null) {
            if (hit != null) hit[0] = true;
        } else {
            w = SysTts.render(c, Mix.pkg(s), Mix.voiceName(s), r.text, eff, tone);
            if (w.length == 0) throw new java.io.IOException("синтезатор " + Mix.pkg(s) + " не дав звуку");
            w = Stretch.trim(w, Engine.RATE);
            if (shorten) w = Stretch.shortenPauses(w, Engine.RATE, 150);
            w = normalize(w);
            if (mem) PhraseCache.put(c, key, w);
        }
        return gain(w, Voices.volume(c, r.voice.id) / 100f);
    }

    /** Підсилення звуку; гучні місця м'яко притискаються, щоб не хрипіло. */
    static float[] gain(float[] w, float g) {
        if (Math.abs(g - 1f) < 0.02f) return w;
        float[] r = new float[w.length];
        for (int i = 0; i < w.length; i++) {
            float v = w[i] * g;
            float a = Math.abs(v);
            if (a > 0.6f) {
                float sh = 0.6f + 0.4f * (float) Math.tanh((a - 0.6f) / 0.4f);
                v = v < 0 ? -sh : sh;
            }
            r[i] = v;
        }
        return r;
    }

    /** Версія 17: якщо голос мови не спрацював, той самий шматок читає головний голос (українська, далі будь-який). */
    private static float[] renderSafe(Context c, PiperText.Run r, float rate, boolean shorten, boolean[] hit) throws Exception {
        try {
            return render(c, r, rate, shorten, hit);
        } catch (Exception e) {
            // Ніка TTS 4: запасний голос — вибраний у налаштуваннях, а якщо його немає — інший голос «Ніка».
            PiperVoices.PV alt = Mix.fallbackVoice(c, r.voice);
            if (alt == null) throw e;
            Journal.add(c, "голос " + r.voice.id + " " + r.voice.name + " не спрацював (" + e + "), читає " + alt.id + " " + alt.name);
            return render(c, new PiperText.Run(alt.lang, alt, r.text), rate, shorten, hit);
        }
    }

    /** Гучність фрази: найгучніше місце до 0,9 (як робить сам Piper), але не більш ніж утричі. */
    private static float[] normalize(float[] w) {
        float peak = 0f;
        for (float v : w) peak = Math.max(peak, Math.abs(v));
        if (peak < 1e-4f) return w;
        float g = Math.max(0.5f, Math.min(3f, 0.9f / peak));
        if (Math.abs(g - 1f) < 0.02f) return w;
        float[] r = new float[w.length];
        for (int i = 0; i < w.length; i++) r[i] = w[i] * g;
        return r;
    }

    /** Приготувати текст наперед (для підготовки екрана). false — немає голосу. */
    static boolean prepare(Context c, String text, float rate, Synth.Stop stop) throws Exception {
        if (!ready(c)) return false;
        if (!PhraseCache.on(c)) return true; // без пам'яті фраз готувати наперед нема куди
        boolean shorten = Engine.shortPauses(c);
        String t = UserDict.apply(c, text);
        Lang.HINT.set(Lang.whole(c, t));
        try {
            for (PiperText.Run r : Mix.runs(c, t)) {
                if (stop != null && stop.stopped()) return true;
                if (Mix.isSysPv(r.voice)) continue; // інші синтезатори наперед не займаємо
                renderSafe(c, r, rate, shorten, null);
            }
        } finally {
            Lang.HINT.remove();
        }
        return true;
    }

    static String speak(Context c, String text, float rate, String who, Synth.Sink sink, Synth.Stop stop) throws Exception {
        Synth.active.incrementAndGet();
        String t = UserDict.apply(c, text);
        // Ніка TTS 5: мова всього тексту — для шматків без явних ознак.
        Lang.HINT.set(Lang.whole(c, t));
        try {
            return speakInner(c, text, rate, who, sink, stop);
        } finally {
            Lang.HINT.remove();
            Synth.active.decrementAndGet();
        }
    }

    private static String speakInner(Context c, String text, float rate, String who, Synth.Sink sink, Synth.Stop stop)
            throws Exception {
        if (!ready(c)) throw new IllegalStateException(c.getString(R.string.err_no_piper_any));
        final boolean shorten = Engine.shortPauses(c);
        final long t0 = System.currentTimeMillis();
        List<Synth.Item> items = Synth.items(UserDict.apply(c, text));
        long firstMs = -1, audioMs = 0, waitMs = 0, playEndAt = 0;
        int parts = 0, hits = 0, waits = 0;
        List<String> used = new ArrayList<>();
        // Ніка TTS 4: паузи між реченнями і при зміні мови.
        final int pauseSent = Mix.pauseSentence(c), pauseLang = Mix.pauseLang(c);
        String prevLang = null;
        for (int i = 0; i < items.size(); i++) {
            if (stop.stopped()) break;
            Synth.Item it = items.get(i);
            boolean ok = true;
            for (PiperText.Run r : Mix.runs(c, it.text)) {
                if (stop.stopped()) { ok = false; break; }
                String runLang = Mix.isSysPv(r.voice) ? r.voice.file : r.lang;
                if (pauseLang > 0 && prevLang != null && !prevLang.equals(runLang) && firstMs >= 0) {
                    if (!sink.onAudio(new byte[pauseLang * Engine.RATE / 1000 * 2])) { ok = false; break; }
                    playEndAt += pauseLang;
                    audioMs += pauseLang;
                }
                prevLang = runLang;
                boolean[] hit = {false};
                float[] w = renderSafe(c, r, rate, shorten, hit);
                parts++;
                if (hit[0]) hits++;
                if (!used.contains(r.voice.id)) used.add(r.voice.id);
                if (w.length == 0) continue;
                long now = System.currentTimeMillis();
                long len = w.length * 1000L / Engine.RATE;
                if (firstMs < 0) {
                    firstMs = now - t0;
                    playEndAt = now;
                } else if (now > playEndAt + 30) {
                    waits++;
                    waitMs += now - playEndAt;
                    playEndAt = now;
                }
                playEndAt += len;
                audioMs += len;
                if (!sink.onAudio(Stretch.pcm16(w, 1f))) { ok = false; break; }
            }
            if (!ok) break;
            float eff = Math.max(0.3f, rate);
            int pause = i < items.size() - 1 ? Math.round(it.pauseMs / Math.max(1f, eff)) : 0;
            if (pauseSent > 0 && i < items.size() - 1 && (it.pauseMs >= 180 || it.text.trim().matches("(?s).*[.!?…]$"))) pause += pauseSent;
            if (pause > 0) {
                if (!sink.onAudio(new byte[pause * Engine.RATE / 1000 * 2])) break;
                playEndAt += pause;
                audioMs += pause;
            }
        }
        long total = System.currentTimeMillis() - t0;
        String sum = String.format(Locale.US,
                "%s [легкі %s, потоків=%d]: частин %d, з пам'яті %d, перший звук за %d мс, усе за %d мс, звучить %d мс, пауз через очікування %d (%d мс)",
                who, used, PiperEngine.threads(c), parts, hits, firstMs, total, audioMs, waits, waitMs);
        String shortText = text.replace('\n', ' ');
        if (shortText.length() > 70) shortText = shortText.substring(0, 70) + "…";
        Journal.add(c, sum + " | " + shortText);
        return c.getString(R.string.synth_stats3, firstMs, total, audioMs, waits, waitMs, hits, parts);
    }
}
