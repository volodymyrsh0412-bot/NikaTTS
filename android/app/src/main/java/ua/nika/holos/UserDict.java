package ua.nika.holos;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Версія 17: «Мій словник» (рядки «слово = як читати») і читання скорочень з великих букв по буквах.
 * Працює перед поділом тексту на шматки, тому однаково для всіх голосів «Ніка».
 */
final class UserDict {
    static final String PREF_DICT = "user_dict", PREF_ABBR = "abbr_letters";

    private static String cachedSrc = null;
    private static final List<Pattern> pats = new ArrayList<>();
    private static final List<String> reps = new ArrayList<>();

    private UserDict() { }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE);
    }

    static String text(Context c) {
        return prefs(c).getString(PREF_DICT, "");
    }

    static void setText(Context c, String t) {
        prefs(c).edit().putString(PREF_DICT, t == null ? "" : t).apply();
    }

    static boolean abbr(Context c) {
        return prefs(c).getBoolean(PREF_ABBR, false);
    }

    static void setAbbr(Context c, boolean on) {
        prefs(c).edit().putBoolean(PREF_ABBR, on).apply();
    }

    /** Ніка TTS 4: додати правила з іншого словника (однакові слова замінюються новими). Повертає кількість нових. */
    static int merge(Context c, String other) {
        java.util.LinkedHashMap<String, String> map = new java.util.LinkedHashMap<>();
        for (String line : text(c).split("\n")) {
            int eq = line.indexOf('=');
            if (eq > 0) map.put(line.substring(0, eq).trim().toLowerCase(java.util.Locale.ROOT), line.trim());
        }
        int added = 0;
        for (String line : other.replace("\r", "").split("\n")) {
            int eq = line.indexOf('=');
            if (eq <= 0) continue;
            String k = line.substring(0, eq).trim().toLowerCase(java.util.Locale.ROOT);
            if (k.isEmpty()) continue;
            if (!map.containsKey(k)) added++;
            map.put(k, line.trim());
        }
        StringBuilder sb = new StringBuilder();
        for (String v : map.values()) sb.append(v).append('\n');
        setText(c, sb.toString().trim());
        return added;
    }

    /** Кількість правил у словнику. */
    static int count(Context c) {
        build(text(c));
        return pats.size();
    }

    private static synchronized void build(String src) {
        if (src.equals(cachedSrc)) return;
        cachedSrc = src;
        pats.clear();
        reps.clear();
        for (String line : src.split("\n")) {
            int eq = line.indexOf('=');
            if (eq <= 0) continue;
            String from = line.substring(0, eq).trim();
            String to = line.substring(eq + 1).trim();
            if (from.isEmpty()) continue;
            String q = Pattern.quote(from);
            // Ціле слово: з обох боків не буква і не цифра.
            pats.add(Pattern.compile("(?<![\\p{L}\\p{N}])" + q + "(?![\\p{L}\\p{N}])",
                    Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE));
            reps.add(to);
        }
    }

    static String apply(Context c, String text) {
        // Ніка TTS 5: спершу назви смайлів і знаків.
        String t = Symbols.apply(c, text);
        String src = text(c);
        if (!src.trim().isEmpty()) {
            synchronized (UserDict.class) {
                build(src);
                for (int i = 0; i < pats.size(); i++) {
                    t = pats.get(i).matcher(t).replaceAll(Matcher.quoteReplacement(reps.get(i)));
                }
            }
        }
        if (abbr(c)) t = letters(t);
        return t;
    }

    // ------------------------------------------------------------------ скорочення по буквах

    private static final Pattern CAPS = Pattern.compile("(?<![\\p{L}\\p{N}])(\\p{Lu}{2,6})(?![\\p{L}\\p{N}])");
    private static final Pattern WORDS = Pattern.compile("\\p{L}{2,}");

    private static final String UK_L = "абвгґдеєжзиіїйклмнопрстуфхцчшщьюя";
    private static final String[] UK_N = {"а", "бе", "ве", "ге", "ґе", "де", "е", "є", "же", "зе", "и", "і", "ї", "йот",
            "ка", "ел", "ем", "ен", "о", "пе", "ер", "ес", "те", "у", "еф", "ха", "це", "че", "ша", "ща", "м'який знак",
            "ю", "я"};
    private static final String RU_L = "абвгдеёжзийклмнопрстуфхцчшщъыьэюя";
    private static final String[] RU_N = {"а", "бэ", "вэ", "гэ", "дэ", "е", "ё", "жэ", "зэ", "и", "и краткое", "ка", "эль",
            "эм", "эн", "о", "пэ", "эр", "эс", "тэ", "у", "эф", "ха", "цэ", "че", "ша", "ща", "твёрдый знак", "ы",
            "мягкий знак", "э", "ю", "я"};
    private static final String[] EN_N = {"ay", "bee", "see", "dee", "ee", "ef", "jee", "aitch", "eye", "jay", "kay", "el",
            "em", "en", "oh", "pee", "cue", "ar", "ess", "tee", "you", "vee", "double you", "ex", "why", "zee"};

    /** Чи весь текст написано великими (тоді це не скорочення, а просто великі букви). */
    private static boolean shouting(String t) {
        Matcher m = WORDS.matcher(t);
        int words = 0, caps = 0;
        while (m.find()) {
            words++;
            String w = m.group();
            if (w.equals(w.toUpperCase(Locale.ROOT))) caps++;
        }
        return words >= 3 && caps * 10 >= words * 7;
    }

    static String letters(String t) {
        if (shouting(t)) return t;
        boolean ru = TextFront.detect(t) == TextFront.RU;
        Matcher m = CAPS.matcher(t);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String w = m.group(1);
            StringBuilder r = new StringBuilder();
            boolean ok = true;
            for (int i = 0; i < w.length(); i++) {
                char ch = Character.toLowerCase(w.charAt(i));
                String name = null;
                if (ch >= 'a' && ch <= 'z') {
                    name = EN_N[ch - 'a'];
                } else {
                    int k = ru ? RU_L.indexOf(ch) : UK_L.indexOf(ch);
                    if (k >= 0) name = ru ? RU_N[k] : UK_N[k];
                    else {
                        k = ru ? UK_L.indexOf(ch) : RU_L.indexOf(ch);
                        if (k >= 0) name = ru ? UK_N[k] : RU_N[k];
                    }
                }
                if (name == null) { ok = false; break; }
                if (r.length() > 0) r.append(' ');
                r.append(name);
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(ok ? r.toString() : w));
        }
        m.appendTail(sb);
        return sb.toString();
    }
}
