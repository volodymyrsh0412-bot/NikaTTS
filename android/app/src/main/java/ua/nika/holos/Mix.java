package ua.nika.holos;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Ніка TTS 4: змішування голосів. Для кожної мови — голос «Ніка» або голос іншого синтезатора телефона; запасний
 * голос, окремий голос для чисел, паузи між реченнями і при зміні мови.
 * Джерело голосу записується рядком: "nika" — голос «Ніка» цієї мови; "nika|uk" — голос «Ніка» вказаної мови;
 * "sys|пакет|голос|назва" — голос іншого синтезатора.
 */
final class Mix {
    static final String NIKA = "nika";
    static final String AUTO = "auto";
    static final String OFF = "";
    static final String KIND_SYS = "sys";
    /** Ніка TTS 7: мультиголос. */
    static final String MULTI = "multi";

    static final int[] PAUSES = {0, 100, 200, 300, 400, 500, 700, 1000};

    private Mix() { }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE);
    }

    // ------------------------------------------------------------------ джерела

    static String src(Context c, String lang) {
        return prefs(c).getString("mix_" + lang, NIKA);
    }

    static void setSrc(Context c, String lang, String s) {
        prefs(c).edit().putString("mix_" + lang, s).apply();
        SysTts.reset();
    }

    static boolean isSys(String s) {
        return s != null && s.startsWith("sys|");
    }

    private static String part(String s, int k) {
        String[] p = s.split("\\|", -1);
        return k < p.length ? p[k] : "";
    }

    static String pkg(String s) { return part(s, 1); }
    static String voiceName(String s) { return part(s, 2); }
    static String label(String s) { return part(s, 3); }

    static String sys(String pkg, String voice, String label) {
        return "sys|" + pkg + "|" + (voice == null ? "" : voice) + "|" + label.replace("|", "/");
    }

    /** Несправжній «голос» для синтезатора: id — для швидкості, тону й гучності; file — саме джерело. */
    static PiperVoices.PV sysPv(String id, String lang, String s) {
        return new PiperVoices.PV(id, lang, label(s), KIND_SYS, s, -1, 0);
    }

    static boolean isSysPv(PiperVoices.PV v) {
        return v != null && KIND_SYS.equals(v.kind);
    }

    /** Голос, яким зараз читати мову: голос іншого синтезатора, або завантажений «Ніка», або null. */
    static PiperVoices.PV voiceFor(Context c, String lang) {
        String s = src(c, lang);
        if (isSys(s)) return sysPv("mix_" + lang, lang, s);
        if (MULTI.equals(s) && PiperVoices.have(c, PiperVoices.MULTI)) return PiperVoices.multiFor(lang);
        return PiperVoices.usable(c, lang);
    }

    /** Ніка TTS 7: чи вибрано мультиголос десь (мова, запасний, числа, писемність). */
    static boolean multiUsed(Context c) {
        for (String l : PiperVoices.LANGS) if (MULTI.equals(src(c, l))) return true;
        if (MULTI.equals(fallback(c)) || MULTI.equals(numbers(c))) return true;
        for (String[] sc : SCRIPTS) if (MULTI.equals(script(c, sc[0]))) return true;
        return false;
    }

    /** Голос для налаштувань швидкості, тону й гучності (навіть ще не завантажений). */
    static PiperVoices.PV settingsVoice(Context c, String lang) {
        String s = src(c, lang);
        if (isSys(s)) return sysPv("mix_" + lang, lang, s);
        if (MULTI.equals(s)) return PiperVoices.multiFor(lang);
        return PiperVoices.chosen(c, lang);
    }

    /** Назва джерела для кнопок. */
    static String srcLabel(Context c, String s) {
        if (isSys(s)) return label(s);
        if (s != null && s.startsWith("nika|")) {
            String l = part(s, 1);
            return c.getString(R.string.mix_nika_lang, PiperVoices.langLabel(c, l));
        }
        if (MULTI.equals(s)) return c.getString(R.string.mix_multi);
        if (AUTO.equals(s)) return c.getString(R.string.mix_auto);
        if (s == null || s.isEmpty()) return c.getString(R.string.mix_off);
        return c.getString(R.string.mix_nika);
    }

    /** Голос за рядком джерела ("nika|uk" або "sys|…"); id — для налаштувань. */
    private static PiperVoices.PV byString(Context c, String s, String id) {
        if (isSys(s)) return sysPv(id, PiperVoices.UK, s);
        if (s != null && s.startsWith("nika|")) return PiperVoices.usable(c, part(s, 1));
        if (MULTI.equals(s) && PiperVoices.have(c, PiperVoices.MULTI)) return PiperVoices.multiFor(PiperVoices.UK);
        return null;
    }

    // ------------------------------------------------------------------ запасний голос

    static String fallback(Context c) {
        return prefs(c).getString("mix_fallback", AUTO);
    }

    static void setFallback(Context c, String s) {
        prefs(c).edit().putString("mix_fallback", s).apply();
    }

    /** Голос, яким читати шматок, якщо голос мови не спрацював. null — немає іншого. */
    static PiperVoices.PV fallbackVoice(Context c, PiperVoices.PV failed) {
        String s = fallback(c);
        if (!AUTO.equals(s)) {
            PiperVoices.PV v = byString(c, s, "mix_fallback");
            if (v != null && !same(v, failed)) return v;
        }
        for (String l : PiperVoices.LANGS) {
            PiperVoices.PV v = PiperVoices.usable(c, l);
            if (v != null && !same(v, failed)) return v;
        }
        return null;
    }

    private static boolean same(PiperVoices.PV a, PiperVoices.PV b) {
        if (a == null || b == null) return false;
        if (isSysPv(a) || isSysPv(b)) return a.file.equals(b.file);
        return a.id.equals(b.id);
    }

    // ------------------------------------------------------------------ голос чисел

    static String numbers(Context c) {
        return prefs(c).getString("mix_numbers", OFF);
    }

    static void setNumbers(Context c, String s) {
        prefs(c).edit().putString("mix_numbers", s).apply();
    }

    private static final Pattern NUM = Pattern.compile("\\d+(?:[.,:/\\- ]\\d+)*");

    // ------------------------------------------------------------------ писемності (Ніка TTS 5)

    /** Писемності за Юнікодом, для яких можна вибрати голос: ключ і назва. */
    static final String[][] SCRIPTS = {
            {"GREEK", "Грецька"}, {"ARMENIAN", "Вірменська"}, {"GEORGIAN", "Грузинська"}, {"HEBREW", "Іврит"},
            {"ARABIC", "Арабська"}, {"DEVANAGARI", "Деванаґарі, гінді"}, {"THAI", "Тайська"}, {"HAN", "Китайські ієрогліфи"},
            {"JAPANESE", "Японська кана"}, {"HANGUL", "Корейська"}, {"BE", "Білоруська (кирилиця з ў)"},
            {"SR", "Сербська, македонська (кирилиця з ђ, ј, љ, њ, ћ, џ)"},
            {"CYRILLIC", "Кирилиця (весь кириличний текст)"}, {"LATIN", "Латиниця (весь латинський текст)"}};

    static String script(Context c, String key) {
        return prefs(c).getString("script_" + key, OFF);
    }

    static void setScript(Context c, String key, String s) {
        prefs(c).edit().putString("script_" + key, s).apply();
    }

    /** Ключ писемності знака, або null для кирилиці, латиниці, цифр, пробілів і розділових знаків. */
    private static String scriptOf(int cp) {
        Character.UnicodeScript sc;
        try {
            sc = Character.UnicodeScript.of(cp);
        } catch (IllegalArgumentException e) {
            return null;
        }
        switch (sc) {
            case GREEK: return "GREEK";
            case ARMENIAN: return "ARMENIAN";
            case GEORGIAN: return "GEORGIAN";
            case HEBREW: return "HEBREW";
            case ARABIC: return "ARABIC";
            case DEVANAGARI: return "DEVANAGARI";
            case THAI: return "THAI";
            case HAN: return "HAN";
            case HIRAGANA:
            case KATAKANA: return "JAPANESE";
            case HANGUL: return "HANGUL";
            case CYRILLIC: return "CYRILLIC";
            case LATIN: return "LATIN";
            default: return null;
        }
    }

    /** Поділ на шматки за писемністю: шматки писемностей з вибраним голосом — окремо, решта — як завжди. */
    static List<PiperText.Run> runs(Context c, String text) {
        List<PiperText.Run> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        String curKey = null;
        int i = 0;
        while (i < text.length()) {
            int cp = text.codePointAt(i);
            String k = scriptOf(cp);
            if (k != null && script(c, k).isEmpty()) k = null;
            boolean neutral = !Character.isLetter(cp);
            if (neutral || (k == null ? curKey == null : k.equals(curKey))) {
                cur.appendCodePoint(cp);
            } else {
                flush(c, out, cur.toString(), curKey);
                cur.setLength(0);
                cur.appendCodePoint(cp);
                curKey = k;
            }
            i += Character.charCount(cp);
        }
        flush(c, out, cur.toString(), curKey);
        return out;
    }

    private static void flush(Context c, List<PiperText.Run> out, String part, String key) {
        if (part.trim().isEmpty()) return;
        if ("CYRILLIC".equals(key) || "LATIN".equals(key)) {
            // Ніка TTS 7: білоруська й сербська з власним голосом — важливіші за всю кирилицю.
            String low = part.toLowerCase(java.util.Locale.ROOT);
            boolean be = low.indexOf('ў') >= 0 && !script(c, "BE").isEmpty();
            boolean sr = low.matches("(?s).*[ђјљњћџѓќѕ].*") && !script(c, "SR").isEmpty();
            if ("CYRILLIC".equals(key) && (be || sr)) {
                key = null;
            } else if (MULTI.equals(script(c, key))) {
                // Мультиголос: мова кожного шматка визначається як завжди, вимова — за мовою.
                if (PiperVoices.have(c, PiperVoices.MULTI)) {
                    for (PiperText.Run r : runsNumbers(c, part)) {
                        out.add(Mix.isSysPv(r.voice) ? r : new PiperText.Run(r.lang, PiperVoices.multiFor(r.lang), r.text));
                    }
                    return;
                }
                key = null;
            }
        }
        if (key != null) {
            PiperVoices.PV v = byString(c, script(c, key), "script_" + key);
            if (v != null) {
                out.add(new PiperText.Run(v.lang, v, part));
                return;
            }
        }
        // Білоруська і сербська — за своїми літерами в кирилиці.
        String lower = part.toLowerCase(java.util.Locale.ROOT);
        if (lower.indexOf('ў') >= 0 && !script(c, "BE").isEmpty()) {
            PiperVoices.PV v = byString(c, script(c, "BE"), "script_BE");
            if (v != null) { out.add(new PiperText.Run(v.lang, v, part)); return; }
        }
        if (lower.matches("(?s).*[ђјљњћџѓќѕ].*") && !script(c, "SR").isEmpty()) {
            PiperVoices.PV v = byString(c, script(c, "SR"), "script_SR");
            if (v != null) { out.add(new PiperText.Run(v.lang, v, part)); return; }
        }
        out.addAll(runsNumbers(c, part));
    }

    /** Шматки тексту з голосами; числа — окремим голосом, якщо його вибрано. */
    private static List<PiperText.Run> runsNumbers(Context c, String text) {
        PiperVoices.PV nv = byString(c, numbers(c), "mix_numbers");
        if (nv == null) return PiperText.runs(c, text);
        List<PiperText.Run> out = new ArrayList<>();
        Matcher m = NUM.matcher(text);
        int at = 0;
        while (m.find()) {
            String before = text.substring(at, m.start());
            if (!before.trim().isEmpty()) out.addAll(PiperText.runs(c, before));
            out.add(new PiperText.Run(nv.lang, nv, m.group()));
            at = m.end();
        }
        String rest = text.substring(at);
        if (!rest.trim().isEmpty()) out.addAll(PiperText.runs(c, rest));
        return out;
    }

    // ------------------------------------------------------------------ паузи

    static int pauseSentence(Context c) {
        return prefs(c).getInt("mix_pause_sent", 0);
    }

    static int pauseLang(Context c) {
        return prefs(c).getInt("mix_pause_lang", 0);
    }

    static void setPauseSentence(Context c, int ms) {
        prefs(c).edit().putInt("mix_pause_sent", ms).apply();
    }

    static void setPauseLang(Context c, int ms) {
        prefs(c).edit().putInt("mix_pause_lang", ms).apply();
    }

    /** Для щоденника: звідки голос кожної мови. */
    static String describe(Context c) {
        StringBuilder sb = new StringBuilder();
        for (String l : PiperVoices.LANGS) sb.append(l).append('=').append(srcLabel(c, src(c, l))).append("; ");
        sb.append("запасний=").append(srcLabel(c, fallback(c))).append("; числа=").append(srcLabel(c, numbers(c)));
        sb.append("; паузи ").append(pauseSentence(c)).append('/').append(pauseLang(c)).append(" мс");
        sb.append("; основна мова=").append(Lang.mainPref(c)).append(" (зараз ").append(Lang.main(c)).append(")");
        sb.append("; клавіатура=").append(Lang.on(c, Lang.PREF_KEYBOARD, true)).append(", ML Kit=").append(Lang.on(c, Lang.PREF_MLKIT, true));
        sb.append(", ігнорувати цифри=").append(Lang.on(c, Lang.PREF_IGNORE_DIGITS, true)).append(", числа кирилицею=").append(Lang.on(c, Lang.PREF_NUMBERS_CYR, false));
        for (String[] sc : SCRIPTS) if (!script(c, sc[0]).isEmpty()) sb.append("; ").append(sc[0]).append('=').append(srcLabel(c, script(c, sc[0])));
        return sb.toString();
    }
}
