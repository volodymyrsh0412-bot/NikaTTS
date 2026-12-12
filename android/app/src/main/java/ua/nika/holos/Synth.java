package ua.nika.holos;

import android.content.Context;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Озвучення тексту.
 * Версія 8:
 * - короткий текст (як у Ніки: «Налаштування, кнопка, двічі торкніться, щоб активувати») ділиться на частини по
 *   комах і крапках; кожна частина береться з пам'яті фраз, якщо вже звучала або приготована наперед, тоді звучить
 *   миттєво; паузи між частинами короткі;
 * - довгий текст ділиться на шматки, що поступово ростуть (як у версії 6), і теж запам'ятовується;
 * - зайві пробіли й порожні рядки не дають пауз.
 */
final class Synth {
    interface Sink {
        boolean onAudio(byte[] pcm);
    }

    interface Stop {
        boolean stopped();
    }

    static final class Item {
        final String text;
        final int pauseMs;
        Item(String text, int pauseMs) { this.text = text; this.pauseMs = pauseMs; }
    }

    /** Скільки озвучень іде зараз (підготовка наперед чекає, поки вони закінчаться). */
    static final AtomicInteger active = new AtomicInteger();

    private static final int SHORT = 160;
    private static final Pattern UNIT = Pattern.compile("(?:\\d[.,:]\\d|[^,;:.!?…])+[,;:.!?…]*");

    private Synth() { }

    static List<Item> items(String text) {
        String t = TextFront.cleanSpaces(text);
        List<Item> out = new ArrayList<>();
        if (t.isEmpty()) return out;
        if (t.length() <= SHORT) {
            Matcher m = UNIT.matcher(t);
            while (m.find()) {
                String u = m.group().trim();
                if (u.isEmpty()) continue;
                char last = u.charAt(u.length() - 1);
                String core = u.replaceAll("[,;:.…]+$", "").trim();
                if (!hasLetters(core)) continue;
                // Версія 9: «Telegram Кнопка» -> «Telegram» + «Кнопка», щоб обидві частини бралися з пам'яті.
                String role = trailingRole(core);
                if (role != null) {
                    out.add(new Item(core.substring(0, core.length() - role.length()).trim(), 90));
                    core = role;
                }
                int pause = last == ',' ? 90 : (last == ';' || last == ':') ? 130 : (".!?…".indexOf(last) >= 0 ? 180 : 90);
                out.add(new Item(core, pause));
            }
        } else {
            for (String c : TextFront.chunks(t)) out.add(new Item(c, 0));
        }
        return out;
    }

    private static final String[] ROLES = {
            "Кнопка", "Переключатель", "Флажок", "Ссылка", "Заголовок", "Изображение", "Поле редактирования",
            "Вкладка", "Список", "Ползунок", "Окно", "Перемикач", "Прапорець", "Посилання", "Зображення",
            "Поле редагування", "Повзунок", "Вікно"};

    private static String trailingRole(String core) {
        for (String r : ROLES) {
            if (core.length() > r.length() + 1 && core.endsWith(" " + r)) return r;
        }
        return null;
    }

    private static boolean hasLetters(String s) {
        for (int i = 0; i < s.length(); i++) if (Character.isLetterOrDigit(s.charAt(i))) return true;
        return false;
    }

    /**
     * Версія 9: швидкість, з якою модель готує фразу для пам'яті. Звичайно це «Найбільша швидкість самої моделі», а під
     * швидкість Ніки звук підганяється вже готовим. Тому зміна швидкості в Ніці не очищає пам'ять фраз.
     * Лише якщо Ніка говорить набагато повільніше, модель готує саме на тій швидкості.
     */
    static float modelSpeed(Context c, float eff) {
        float canon = Engine.modelMax(c);
        if (eff >= canon * 0.8f) return canon;
        float s = Math.max(Engine.MODEL_MIN, Math.min(canon, eff));
        return Math.round(s * 20f) / 20f;
    }

    /** Звук однієї частини: з пам'яті фраз або наново (і тоді запам'ятати). Повертає [звук, з пам'яті?]. */
    static float[] render(Context c, String text, String voiceId, float[] style, float modelSpeed, boolean shorten,
                          boolean[] hit) throws Exception {
        return render(c, text, voiceId, style, modelSpeed, shorten, hit, null);
    }

    /** Версія 10: abort — для підготовки наперед (зупинитися, щойно Ніці треба говорити). null, якщо зупинено. */
    static float[] render(Context c, String text, String voiceId, float[] style, float modelSpeed, boolean shorten,
                          boolean[] hit, SplitEngine.Abort abort) throws Exception {
        String key = PhraseCache.key(voiceId, Engine.variant(c), modelSpeed, shorten, text);
        float[] w = PhraseCache.get(c, key);
        if (w != null) {
            if (hit != null) hit[0] = true;
            return w;
        }
        long[] tok = TextFront.tokens(text);
        if (tok.length < 3) return new float[0];
        if (Engine.split(c) && SplitEngine.ready()) {
            final List<float[]> parts = new ArrayList<>();
            boolean ok = SplitEngine.stream(tok, modelSpeed, style, (x, last) -> { parts.add(x); return true; }, abort);
            if (!ok) return null;
            w = join(parts);
        } else {
            w = Engine.run(tok, modelSpeed, style);
        }
        w = Stretch.trim(w, Engine.RATE);
        if (shorten) w = Stretch.shortenPauses(w, Engine.RATE, 150);
        PhraseCache.put(c, key, w);
        return w;
    }

    static float[] join(List<float[]> parts) {
        int n = 0;
        for (float[] p : parts) n += p.length;
        float[] w = new float[n];
        int o = 0;
        for (float[] p : parts) { System.arraycopy(p, 0, w, o, p.length); o += p.length; }
        return w;
    }

    /**
     * Версія 10: сусідні частини, яких немає в пам'яті, зливаються в одну (одна підготовка замість кількох —
     * менше чекання між ними). Частини з пам'яті лишаються окремими.
     */
    static List<Item> mergeUncached(Context c, List<Item> items, String voiceId, float ms, boolean shorten) {
        List<Item> out = new ArrayList<>();
        StringBuilder cur = null;
        int curPause = 0;
        for (Item it : items) {
            boolean cached = PhraseCache.has(c, PhraseCache.key(voiceId, Engine.variant(c), ms, shorten, it.text));
            if (cached) {
                if (cur != null) { out.add(new Item(cur.toString(), curPause)); cur = null; }
                out.add(it);
                continue;
            }
            if (cur != null && cur.length() + it.text.length() + 2 <= SHORT) {
                cur.append(curPause >= 180 ? ". " : curPause >= 130 ? "; " : ", ").append(it.text);
                curPause = it.pauseMs;
            } else {
                if (cur != null) out.add(new Item(cur.toString(), curPause));
                cur = new StringBuilder(it.text);
                curPause = it.pauseMs;
            }
        }
        if (cur != null) out.add(new Item(cur.toString(), curPause));
        return out;
    }

    /** Озвучити текст. eff: загальна швидкість (1 = звичайна). Повертає підсумок для показу. */
    static String speak(Context c, String text, String voiceId, float[] style, float eff, String who, Sink sink, Stop stop)
            throws Exception {
        active.incrementAndGet();
        try {
            return speakInner(c, text, voiceId, style, eff, who, sink, stop);
        } finally {
            active.decrementAndGet();
        }
    }

    private static String speakInner(Context c, String text, String voiceId, float[] style, float eff, String who, Sink sink,
                                     Stop stop) throws Exception {
        final float ms = modelSpeed(c, eff);
        final float rest = eff / ms;
        final boolean shorten = Engine.shortPauses(c);
        final List<Item> items = mergeUncached(c, items(text), voiceId, ms, shorten);
        if (Engine.split(c) && SplitEngine.ready()) return speakSplit(c, text, items, voiceId, style, eff, ms, rest, shorten, who, sink, stop);
        int par = Math.max(1, Math.min(3, Engine.parallel(c)));
        ExecutorService pool = Executors.newFixedThreadPool(par);
        List<Future<float[]>> futures = new ArrayList<>();
        final long t0 = System.currentTimeMillis();
        final long[] workMs = new long[items.size()];
        final boolean[] hits = new boolean[items.size()];
        StringBuilder detail = new StringBuilder();
        long firstMs = -1, audioMs = 0, waitMs = 0, waits = 0, playEndAt = 0;
        int next = 0, hitCount = 0;
        try {
            for (int i = 0; i < items.size(); i++) {
                while (next < items.size() && next <= i + par) {
                    final int idx = next++;
                    futures.add(pool.submit(() -> {
                        long s = System.currentTimeMillis();
                        boolean[] h = {false};
                        float[] w = render(c, items.get(idx).text, voiceId, style, ms, shorten, h);
                        hits[idx] = h[0];
                        w = Stretch.apply(w, rest, Engine.RATE);
                        workMs[idx] = System.currentTimeMillis() - s;
                        return w;
                    }));
                }
                if (stop.stopped()) break;
                float[] w = futures.get(i).get();
                if (stop.stopped()) break;
                if (hits[i]) hitCount++;
                int pause = i < items.size() - 1 ? Math.round(items.get(i).pauseMs / Math.max(1f, eff)) : 0;
                if (w.length == 0 && pause == 0) continue;
                long now = System.currentTimeMillis();
                long len = (w.length + pause * (long) Engine.RATE / 1000) * 1000L / Engine.RATE;
                if (firstMs < 0) {
                    firstMs = now - t0;
                    playEndAt = now;
                } else if (now > playEndAt) {
                    waits++;
                    waitMs += now - playEndAt;
                    playEndAt = now;
                }
                playEndAt += len;
                audioMs += len;
                detail.append(String.format(Locale.US, "\n   %d (%d знаків)%s: %d мс, звучить %d мс",
                        i + 1, items.get(i).text.length(), hits[i] ? " з пам'яті" : "", workMs[i], len));
                byte[] pcm = Stretch.pcm16(w, 1f);
                if (pause > 0) {
                    byte[] withPause = new byte[pcm.length + pause * Engine.RATE / 1000 * 2];
                    System.arraycopy(pcm, 0, withPause, 0, pcm.length);
                    pcm = withPause;
                }
                if (!sink.onAudio(pcm)) break;
            }
        } finally {
            pool.shutdownNow();
        }
        long total = System.currentTimeMillis() - t0;
        String sum = String.format(Locale.US,
                "%s [%s]: частин %d, з пам'яті %d, перший звук за %d мс, усе за %d мс, звучить %d мс, пауз через очікування %d (%d мс)",
                who, Engine.describe(c), items.size(), hitCount, firstMs, total, audioMs, waits, waitMs);
        boolean brief = who.startsWith("Ніка") && items.size() <= 6;
        Journal.add(c, brief ? sum + " | " + shorten(text) : sum + detail);
        return c.getString(R.string.synth_stats3, firstMs, total, audioMs, waits, waitMs, hitCount, items.size());
    }

    /** Версія 10: потокова модель — звук іде вікнами одразу, як готовий. */
    private static String speakSplit(Context c, String text, List<Item> items, String voiceId, float[] style, float eff,
                                     float ms, float rest, boolean shorten, String who, Sink sink, Stop stop) throws Exception {
        final long t0 = System.currentTimeMillis();
        final long[] firstMs = {-1};
        final long[] audio = {0};
        int hitCount = 0;
        StringBuilder detail = new StringBuilder();
        final boolean doStretch = Math.abs(rest - 1f) > 0.06f;
        for (int i = 0; i < items.size(); i++) {
            if (stop.stopped()) break;
            Item it = items.get(i);
            long s = System.currentTimeMillis();
            String key = PhraseCache.key(voiceId, Engine.variant(c), ms, shorten, it.text);
            float[] cached = PhraseCache.get(c, key);
            boolean ok = true;
            if (cached != null) {
                hitCount++;
                float[] y = doStretch ? Stretch.apply(cached, rest, Engine.RATE) : cached;
                if (firstMs[0] < 0) firstMs[0] = System.currentTimeMillis() - t0;
                audio[0] += y.length * 1000L / Engine.RATE;
                ok = sink.onAudio(Stretch.pcm16(y, 1f));
            } else {
                long[] tok = TextFront.tokens(it.text);
                if (tok.length < 3) continue;
                final List<float[]> parts = new ArrayList<>();
                final boolean[] firstPart = {true};
                ok = SplitEngine.stream(tok, ms, style, (x, last) -> {
                    if (firstPart[0]) { x = Stretch.trimLead(x, Engine.RATE); firstPart[0] = false; }
                    if (last) x = Stretch.trimTail(x, Engine.RATE);
                    if (shorten) x = Stretch.shortenPauses(x, Engine.RATE, 150);
                    parts.add(x);
                    float[] y = doStretch ? Stretch.apply(x, rest, Engine.RATE) : x;
                    if (y.length == 0) return !stop.stopped();
                    if (firstMs[0] < 0) firstMs[0] = System.currentTimeMillis() - t0;
                    audio[0] += y.length * 1000L / Engine.RATE;
                    return sink.onAudio(Stretch.pcm16(y, 1f)) && !stop.stopped();
                }, stop::stopped);
                if (ok) PhraseCache.put(c, key, join(parts));
            }
            detail.append(String.format(Locale.US, "\n   %d (%d знаків)%s: %d мс", i + 1, it.text.length(),
                    cached != null ? " з пам'яті" : "", System.currentTimeMillis() - s));
            if (!ok) break;
            int pause = i < items.size() - 1 ? Math.round(it.pauseMs / Math.max(1f, eff)) : 0;
            if (pause > 0 && !sink.onAudio(new byte[pause * Engine.RATE / 1000 * 2])) break;
            audio[0] += pause;
        }
        long total = System.currentTimeMillis() - t0;
        String sum = String.format(Locale.US, "%s [%s, потокова]: частин %d, з пам'яті %d, перший звук за %d мс, усе за %d мс, звучить %d мс",
                who, Engine.describe(c), items.size(), hitCount, firstMs[0], total, audio[0]);
        boolean brief = who.startsWith("Ніка") && items.size() <= 6;
        Journal.add(c, brief ? sum + " | " + shorten(text) : sum + detail);
        return c.getString(R.string.synth_stats3, firstMs[0], total, audio[0], 0, 0, hitCount, items.size());
    }

    private static String shorten(String s) {
        s = s.replace('\n', ' ');
        return s.length() > 70 ? s.substring(0, 70) + "…" : s;
    }
}
