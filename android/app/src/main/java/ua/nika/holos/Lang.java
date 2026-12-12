package ua.nika.holos;

import android.content.Context;
import android.content.SharedPreferences;
import android.view.inputmethod.InputMethodManager;
import android.view.inputmethod.InputMethodSubtype;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Ніка TTS 5: визначення мови кириличного тексту.
 * 1) явні літери (і, ї, є, ґ — українська; ы, э, ъ, ё — російська);
 * 2) наші словники українських і російських слів;
 * 3) для довгих речень без ознак — ML Kit (без інтернету);
 * 4) для набраних букв — мова розкладки клавіатури;
 * 5) інакше — основна мова: як у телефоні (або мова, яку передала Ніка), чи вибрана.
 * Мова визначається для всього тексту; шматок перемикається на іншу мову лише за явними ознаками.
 */
final class Lang {
    static final String PREF_MAIN = "main_lang";
    static final String PREF_KEYBOARD = "lang_keyboard";
    static final String PREF_MLKIT = "lang_mlkit";
    static final String PREF_IGNORE_DIGITS = "lang_ignore_digits";
    static final String PREF_NUMBERS_CYR = "lang_numbers_cyr";
    static final String AUTO = "auto";
    /** Ніка TTS 6: які мови читати своїм голосом (вимкнена мова читається голосом основної мови). */
    static final String PREF_ON = "lang_on_";
    static final String[] LANGS = {PiperVoices.UK, PiperVoices.RU, PiperVoices.EN};

    /** Мова, яку передала Ніка разом з текстом (uk, ru, en…), або null. */
    static volatile String requestLang = null;

    /** Мова всього тексту, що зараз озвучується (для шматків без явних ознак). */
    static final ThreadLocal<String> HINT = new ThreadLocal<>();

    private static final Pattern WORD = Pattern.compile("[\\p{IsCyrillic}'’ʼ]+");

    private Lang() { }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE);
    }

    static boolean on(Context c, String key, boolean def) {
        return prefs(c).getBoolean(key, def);
    }

    static String mainPref(Context c) {
        return prefs(c).getString(PREF_MAIN, AUTO);
    }

    static void setMain(Context c, String v) {
        prefs(c).edit().putString(PREF_MAIN, v).apply();
    }

    private static String cyr(String lang) {
        if (lang == null) return null;
        String l = lang.toLowerCase(Locale.ROOT);
        if (l.startsWith("uk") || l.startsWith("ukr")) return PiperVoices.UK;
        if (l.startsWith("ru") || l.startsWith("rus") || l.startsWith("be")) return PiperVoices.RU;
        return null;
    }

    /** Основна кирилична мова: вибрана, або мова з запиту Ніки, або мова телефона; інакше українська. */
    static String main(Context c) {
        String p = mainPref(c);
        if (PiperVoices.UK.equals(p) || PiperVoices.RU.equals(p)) return p;
        String r = cyr(requestLang);
        if (r != null) return r;
        String phone = cyr(Locale.getDefault().getLanguage());
        return phone != null ? phone : PiperVoices.UK;
    }

    /** Ніка TTS 6: чи увімкнена мова. Якщо вимкнено всі, вважаються увімкненими всі. */
    static boolean enabled(Context c, String lang) {
        boolean any = false;
        for (String l : LANGS) any |= prefs(c).getBoolean(PREF_ON + l, true);
        return !any || prefs(c).getBoolean(PREF_ON + lang, true);
    }

    static int enabledCount(Context c) {
        int n = 0;
        for (String l : LANGS) if (prefs(c).getBoolean(PREF_ON + l, true)) n++;
        return n;
    }

    /** Кирилиця латиницею — для англійського голосу, коли українська й російська вимкнені. */
    static String latin(String t) {
        String[] from = {"щ", "ж", "ч", "ш", "ю", "я", "є", "ї", "х", "ц", "й", "ё", "ы", "э", "ґ",
                "а", "б", "в", "г", "д", "е", "з", "и", "і", "к", "л", "м", "н", "о", "п", "р", "с", "т", "у", "ф", "ь", "ъ", "'", "’", "ʼ"};
        String[] to = {"shch", "zh", "ch", "sh", "yu", "ya", "ye", "yi", "kh", "ts", "y", "yo", "y", "e", "g",
                "a", "b", "v", "h", "d", "e", "z", "y", "i", "k", "l", "m", "n", "o", "p", "r", "s", "t", "u", "f", "", "", "", "", ""};
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < t.length(); i++) {
            char ch = t.charAt(i);
            char lo = Character.toLowerCase(ch);
            String rep = null;
            for (int k = 0; k < from.length; k++) if (from[k].charAt(0) == lo) { rep = to[k]; break; }
            if (rep == null) sb.append(ch);
            else if (lo != ch && !rep.isEmpty()) sb.append(Character.toUpperCase(rep.charAt(0))).append(rep.substring(1));
            else sb.append(rep);
        }
        return sb.toString();
    }

    /** Мова розкладки клавіатури (uk/ru) або null. */
    static String keyboard(Context c) {
        try {
            InputMethodManager imm = (InputMethodManager) c.getSystemService(Context.INPUT_METHOD_SERVICE);
            InputMethodSubtype st = imm == null ? null : imm.getCurrentInputMethodSubtype();
            if (st == null) return null;
            String tag = st.getLanguageTag();
            if (tag == null || tag.isEmpty()) tag = st.getLocale();
            return cyr(tag);
        } catch (Exception e) {
            return null;
        }
    }

    /** Явні ознаки: UK, RU або null. */
    static String letters(String t) {
        int uk = 0, ru = 0;
        for (int i = 0; i < t.length(); i++) {
            char ch = Character.toLowerCase(t.charAt(i));
            if ("іїєґ".indexOf(ch) >= 0) uk++;
            else if ("ыэъё".indexOf(ch) >= 0) ru++;
        }
        if (uk > ru) return PiperVoices.UK;
        if (ru > uk) return PiperVoices.RU;
        return null;
    }

    /** За словниками: різниця щонайменше minGap слів; UK, RU або null. */
    static String words(String t, int minGap) {
        if (!Lexicon.RU.loaded()) return null;
        int uk = 0, ru = 0, n = 0;
        Matcher m = WORD.matcher(t.toLowerCase(new Locale("uk")).replaceAll("[’ʼ`´]", "'"));
        while (m.find() && n++ < 40) {
            String w = m.group();
            boolean a = Lexicon.UK.lookup(w) != null, b = Lexicon.RU.lookup(w) != null;
            if (a && !b) uk++;
            if (b && !a) ru++;
        }
        if (uk - ru >= minGap) return PiperVoices.UK;
        if (ru - uk >= minGap) return PiperVoices.RU;
        return null;
    }

    private static int letterCount(String t) {
        int n = 0;
        for (int i = 0; i < t.length(); i++) if (Character.isLetter(t.charAt(i))) n++;
        return n;
    }

    /** Мова всього тексту (UK або RU). */
    static String whole(Context c, String text) {
        String l = letters(text);
        if (l != null) return l;
        l = words(text, 1);
        if (l != null) return l;
        int n = letterCount(text);
        if (n >= 20 && on(c, PREF_MLKIT, true)) {
            l = cyr(MlLang.identify(text));
            if (l != null) return l;
        }
        if (n > 0 && n <= 3 && on(c, PREF_KEYBOARD, true)) {
            l = keyboard(c);
            if (l != null) return l;
        }
        return main(c);
    }

    /** Мова шматка: свої явні ознаки, або чітка перевага слів, або мова всього тексту. */
    static String fragment(Context c, String text) {
        String l = letters(text);
        if (l != null) return l;
        l = words(text, 2);
        if (l != null) return l;
        String h = HINT.get();
        return h != null ? h : whole(c, text);
    }
}
