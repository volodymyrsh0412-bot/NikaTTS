package ua.nika.holos;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Текст -> номери знаків для моделі. Слова беруться зі словника (наголос і вимова готові); незнайомі слова
 * перетворюються простими правилами. Числа читаються словами, латиниця і російські букви переводяться в українські.
 * Складання таке саме, як assemble() у tools/prep.py.
 */
final class TextFront {
    private static int[] prefix = new int[0], suffix = new int[0];
    private static final Map<String, Integer> charmap = new HashMap<>();
    private static String seen = "";
    private static boolean loaded = false;

    private TextFront() { }

    static synchronized boolean load(Context c) {
        if (loaded) return true;
        try {
            JSONObject m = new JSONObject(new String(Voices.read(c, "meta.json"), "UTF-8"));
            prefix = ints(m.getJSONArray("prefix"));
            suffix = ints(m.getJSONArray("suffix"));
            JSONObject cm = m.getJSONObject("charmap");
            for (Iterator<String> it = cm.keys(); it.hasNext(); ) {
                String k = it.next();
                charmap.put(k, cm.getInt(k));
            }
            seen = m.optString("seen", "");
            loaded = true;
            Journal.add(c, "знаків моделі: " + charmap.size() + ", у словнику слів: " + m.optInt("words"));
        } catch (Exception e) {
            Journal.add(c, "meta.json не прочитано: " + e);
        }
        return loaded;
    }

    /** Версія 16: знак моделі StyleTTS за його номером (щоб узяти наголос зі словника lex.bin). */
    private static Map<Integer, String> rev;

    static synchronized String charOf(int id) {
        if (rev == null || rev.isEmpty()) {
            rev = new HashMap<>();
            for (Map.Entry<String, Integer> e : charmap.entrySet()) rev.put(e.getValue(), e.getKey());
        }
        return rev.get(id);
    }

    private static int[] ints(JSONArray a) throws Exception {
        int[] r = new int[a.length()];
        for (int i = 0; i < r.length; i++) r[i] = a.getInt(i);
        return r;
    }

    // ------------------------------------------------------------------ шматки тексту

    private static final Pattern SENT = Pattern.compile("(?<=[.!?…])\\s+|\\n+");

    /** Поділ на речення, довгі ще й по комах і пробілах (модель краще працює з короткими шматками). */
    /**
     * Версія 6: шматки ростуть поступово. Перший короткий (до 30 знаків, версія 7), щоб голос почав одразу; кожен наступний
     * трохи довший за попередній, щоб встигав приготуватися, поки звучить попередній (тоді немає пауз), і так до
     * 220 знаків, бо довгі шматки модель готує ефективніше. Ріжеться по реченнях, комах, а якщо треба, по словах.
     */
    static List<String> chunks(String text) {
        List<String> units = new ArrayList<>();
        for (String sent : SENT.split(text)) {
            sent = sent.trim();
            if (sent.isEmpty()) continue;
            int from = 0;
            while (true) {
                int k = sent.indexOf(", ", from);
                if (k < 0) { units.add(sent.substring(from).trim()); break; }
                units.add(sent.substring(from, k + 1).trim());
                from = k + 2;
            }
        }
        List<String> out = new ArrayList<>();
        int limit = 30;
        StringBuilder cur = new StringBuilder();
        for (String u : units) {
            if (u.isEmpty()) continue;
            int would = cur.length() + 1 + u.length();
            if (cur.length() > 0 && would > limit && (cur.length() >= limit * 0.6f || would > limit * 1.5f)) {
                limit = emit(out, cur, limit);
            }
            if (cur.length() == 0 && u.length() > limit) {
                // Задовгий шматок: по словах.
                for (String w : u.split(" ")) {
                    if (cur.length() > 0 && cur.length() + 1 + w.length() > limit) limit = emit(out, cur, limit);
                    if (cur.length() > 0) cur.append(' ');
                    cur.append(w);
                }
                continue;
            }
            if (cur.length() > 0) cur.append(' ');
            cur.append(u);
        }
        if (cur.length() > 0) out.add(cur.toString().trim());
        return out;
    }

    private static int emit(List<String> out, StringBuilder cur, int limit) {
        String c = cur.toString().trim();
        cur.setLength(0);
        if (!c.isEmpty()) out.add(c);
        return Math.min(220, Math.max(limit, (int) (c.length() * 1.2f) + 15));
    }

    // ------------------------------------------------------------------ підготовка тексту

    private static final Pattern NUM = Pattern.compile("\\d+(?:[.,]\\d+)?");
    private static final Pattern ITEM = Pattern.compile("[а-яёіїєґ']+|[,.!?:;]");
    private static final Pattern WORD = Pattern.compile("[а-яёіїєґ']+");
    static final int UK = 0, RU = 1;

    /** Версія 10: мова тексту. Російські букви -> російська; українські -> українська; інакше за словниками. */
    static int detect(String text) {
        if (!Lexicon.RU.loaded()) return UK;
        String t = text.toLowerCase(new Locale("uk"));
        for (int i = 0; i < t.length(); i++) {
            char ch = t.charAt(i);
            if ("ыэъё".indexOf(ch) >= 0) return RU;
            if ("іїєґ".indexOf(ch) >= 0) return UK;
        }
        int uk = 0, ru = 0;
        Matcher m = WORD.matcher(t.replaceAll("[’ʼ`´]", "'"));
        int n = 0;
        while (m.find() && n++ < 12) {
            String w = m.group();
            boolean a = Lexicon.UK.lookup(w) != null, b = Lexicon.RU.lookup(w) != null;
            if (a && !b) uk++;
            if (b && !a) ru++;
        }
        return ru > uk ? RU : UK;
    }

    /** Версія 8: зайві пробіли й порожні рядки не дають пауз; кінець рядка без розділового знака стає крапкою. */
    static String cleanSpaces(String text) {
        if (text == null) return "";
        String t = text.replace('\u00A0', ' ').replace('\t', ' ').replace('\r', '\n');
        t = t.replaceAll("([^.!?…:;,\\s])[ ]*\\n+", "$1. ");
        t = t.replaceAll("\\s+", " ");
        return t.trim();
    }

    static String prepare(String text) {
        return prepare(text, detect(text));
    }

    static String prepare(String text, int lang) {
        boolean ru = lang == RU;
        String t = text.trim().replace("\"", "").replace("«", "").replace("»", "").replace("„", "").replace("“", "").replace("”", "");
        t = Normalizer.normalize(t, Normalizer.Form.NFKC);
        t = t.replaceAll("[‐-―−]", "-").replace("…", ".");
        if (ru) t = t.replace("%", " процентов ").replace("+", " плюс ").replace("&", " и ").replace("@", " собака ").replace("#", " решётка ");
        else t = t.replace("%", " відсотків ").replace("+", " плюс ").replace("&", " і ").replace("@", " ет ").replace("#", " решітка ");
        t = times(t, ru);
        t = numbers(t, ru);
        if (!t.isEmpty() && ".!?".indexOf(t.charAt(t.length() - 1)) < 0) t += ".";
        t = t.replace(" - ", ": ");
        t = Normalizer.normalize(t, Normalizer.Form.NFC).toLowerCase(new Locale("uk"));
        t = t.replaceAll("[’ʼ`´]", "'");
        if (!ru) t = russian(t);
        t = latin(t);
        return t;
    }

    /** Номери знаків для одного шматка тексту. */
    static long[] tokens(String text) {
        int lang = detect(text);
        String t = prepare(text, lang);
        List<Integer> out = new ArrayList<>();
        for (int v : prefix) out.add(v);
        int body = out.size();
        Integer sp = charmap.get(" ");
        Matcher m = ITEM.matcher(t);
        while (m.find()) {
            String it = m.group();
            char c0 = it.charAt(0);
            if (",.!?:;".indexOf(c0) >= 0) {
                Integer v = charmap.get(it);
                if (v != null) out.add(v);
                continue;
            }
            String w = it.replaceAll("^'+|'+$", "");
            if (w.isEmpty()) continue;
            if (out.size() > body && sp != null) out.add(sp);
            int[] ids;
            if (lang == RU) {
                ids = Lexicon.RU.lookup(w);
                if (ids == null) ids = Lexicon.UK.lookup(w);
                if (ids == null) ids = guessRu(w);
            } else {
                ids = Lexicon.UK.lookup(w);
                if (ids == null && Lexicon.RU.loaded()) ids = Lexicon.RU.lookup(w);
                if (ids == null) ids = guess(w);
            }
            for (int v : ids) out.add(v);
        }
        for (int v : suffix) out.add(v);
        long[] r = new long[out.size()];
        for (int i = 0; i < r.length; i++) r[i] = out.get(i);
        return r;
    }

    // ------------------------------------------------------------------ незнайомі слова

    private static String pick(String... options) {
        for (String o : options) {
            boolean ok = true;
            for (int i = 0; i < o.length(); i++) {
                String ch = o.substring(i, i + 1);
                if ((!seen.isEmpty() && seen.indexOf(ch) < 0) || !charmap.containsKey(ch)) { ok = false; break; }
            }
            if (ok) return o;
        }
        return options[options.length - 1];
    }

    private static boolean vowel(char c) {
        return "аеиіоуяюєї".indexOf(c) >= 0;
    }

    /** Прості правила вимови для слова, якого немає у словнику (наголос не ставиться). */
    static int[] guess(String w) {
        StringBuilder ipa = new StringBuilder();
        for (int i = 0; i < w.length(); i++) {
            char ch = w.charAt(i);
            boolean afterCons = i > 0 && !vowel(w.charAt(i - 1)) && w.charAt(i - 1) != '\'' && w.charAt(i - 1) != '-';
            String s;
            switch (ch) {
                case 'а': s = pick("ɑ", "a"); break;
                case 'е': s = pick("ɛ", "e"); break;
                case 'и': s = pick("ɪ", "ɨ", "i"); break;
                case 'і': s = "i"; break;
                case 'о': s = pick("ɔ", "o"); break;
                case 'у': s = "u"; break;
                case 'я': s = (afterCons ? pick("ʲ", "") : "j") + pick("ɑ", "a"); break;
                case 'ю': s = (afterCons ? pick("ʲ", "") : "j") + "u"; break;
                case 'є': s = (afterCons ? pick("ʲ", "") : "j") + pick("ɛ", "e"); break;
                case 'ї': s = "ji"; break;
                case 'б': s = "b"; break;
                case 'в': s = pick("ʋ", "w", "v"); break;
                case 'г': s = pick("ɦ", "h"); break;
                case 'ґ': s = pick("ɡ", "g"); break;
                case 'д': s = "d"; break;
                case 'ж': s = pick("ʒ", "z"); break;
                case 'з': s = "z"; break;
                case 'й': s = "j"; break;
                case 'к': s = "k"; break;
                case 'л': s = "l"; break;
                case 'м': s = "m"; break;
                case 'н': s = "n"; break;
                case 'п': s = "p"; break;
                case 'р': s = "r"; break;
                case 'с': s = "s"; break;
                case 'т': s = "t"; break;
                case 'ф': s = "f"; break;
                case 'х': s = "x"; break;
                case 'ц': s = pick("t͡s", "ʦ", "ts"); break;
                case 'ч': s = pick("t͡ʃ", "ʧ", "tʃ"); break;
                case 'ш': s = pick("ʃ", "s"); break;
                case 'щ': s = pick("ʃt͡ʃ", "ʃʧ", "ʃtʃ"); break;
                case 'ь': s = pick("ʲ", ""); break;
                default: s = ""; break;
            }
            ipa.append(s);
        }
        List<Integer> ids = new ArrayList<>();
        for (int i = 0; i < ipa.length(); i++) {
            Integer v = charmap.get(ipa.substring(i, i + 1));
            if (v != null) ids.add(v);
        }
        int[] r = new int[ids.size()];
        for (int i = 0; i < r.length; i++) r[i] = ids.get(i);
        return r;
    }

    // ------------------------------------------------------------------ російські букви і латиниця

    static String russian(String t) {
        return t.replace("ы", "и").replace("э", "е").replace("ъ", "'").replace("ё", "йо");
    }

    private static final String[][] LAT2 = {
            {"sch", "ш"}, {"sh", "ш"}, {"ch", "ч"}, {"th", "т"}, {"ph", "ф"}, {"oo", "у"}, {"ee", "і"},
            {"zh", "ж"}, {"kh", "х"}, {"ck", "к"}, {"qu", "кв"}, {"ya", "я"}, {"yu", "ю"}};

    static String latin(String t) {
        boolean has = false;
        for (int i = 0; i < t.length(); i++) if (t.charAt(i) >= 'a' && t.charAt(i) <= 'z') { has = true; break; }
        if (!has) return t;
        for (String[] p : LAT2) t = t.replace(p[0], p[1]);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c >= 'a' && c <= 'z') {
                switch (c) {
                    case 'a': sb.append('а'); break;
                    case 'b': sb.append('б'); break;
                    case 'c': sb.append('к'); break;
                    case 'd': sb.append('д'); break;
                    case 'e': sb.append('е'); break;
                    case 'f': sb.append('ф'); break;
                    case 'g': sb.append('ґ'); break;
                    case 'h': sb.append('х'); break;
                    case 'i': sb.append('і'); break;
                    case 'j': sb.append("дж"); break;
                    case 'k': sb.append('к'); break;
                    case 'l': sb.append('л'); break;
                    case 'm': sb.append('м'); break;
                    case 'n': sb.append('н'); break;
                    case 'o': sb.append('о'); break;
                    case 'p': sb.append('п'); break;
                    case 'q': sb.append('к'); break;
                    case 'r': sb.append('р'); break;
                    case 's': sb.append('с'); break;
                    case 't': sb.append('т'); break;
                    case 'u': sb.append('у'); break;
                    case 'v': sb.append('в'); break;
                    case 'w': sb.append('в'); break;
                    case 'x': sb.append("кс"); break;
                    case 'y': sb.append('і'); break;
                    default: sb.append('з'); break;
                }
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------ числа

    private static final Pattern TIME = Pattern.compile("(?<!\\d)(\\d{1,2}):(\\d{2})(?!\\d)");

    /** Версія 10: «07:56» -> «сім п'ятдесят шість» одним шматком, без паузи на двокрапці. */
    static String times(String t, boolean ru) {
        Matcher m = TIME.matcher(t);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            int h = Integer.parseInt(m.group(1));
            String mm = m.group(2);
            String zero = ru ? "ноль" : "нуль";
            String mins;
            if (mm.equals("00")) mins = zero + " " + zero;
            else if (mm.charAt(0) == '0') mins = zero + " " + (ru ? UNITS_RU : UNITS)[mm.charAt(1) - '0'];
            else mins = ru ? numberRu(Integer.parseInt(mm)) : number(Integer.parseInt(mm));
            String hw = ru ? numberRu(h) : number(h);
            m.appendReplacement(sb, Matcher.quoteReplacement(" " + hw + " " + mins + " "));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    static String numbers(String t, boolean ru) {
        if (!ru) return numbers(t);
        Matcher m = NUM.matcher(t);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String g = m.group();
            int sep = Math.max(g.indexOf('.'), g.indexOf(','));
            String words = sep > 0 ? digitsRu(g.substring(0, sep)) + " запятая " + digitsRu(g.substring(sep + 1)) : digitsRu(g);
            m.appendReplacement(sb, Matcher.quoteReplacement(" " + words + " "));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String digitsRu(String d) {
        if (d.length() > 9 || (d.length() > 1 && d.startsWith("0"))) {
            StringBuilder sb = new StringBuilder();
            for (char c : d.toCharArray()) sb.append(UNITS_RU[c - '0']).append(' ');
            return sb.toString().trim();
        }
        return numberRu(Long.parseLong(d));
    }

    private static final String[] UNITS_RU = {"ноль", "один", "два", "три", "четыре", "пять", "шесть", "семь", "восемь", "девять"};
    private static final String[] TEENS_RU = {"десять", "одиннадцать", "двенадцать", "тринадцать", "четырнадцать", "пятнадцать",
            "шестнадцать", "семнадцать", "восемнадцать", "девятнадцать"};
    private static final String[] TENS_RU = {"", "", "двадцать", "тридцать", "сорок", "пятьдесят", "шестьдесят", "семьдесят",
            "восемьдесят", "девяносто"};
    private static final String[] HUNDREDS_RU = {"", "сто", "двести", "триста", "четыреста", "пятьсот", "шестьсот", "семьсот",
            "восемьсот", "девятьсот"};

    static String numberRu(long n) {
        if (n == 0) return "ноль";
        StringBuilder sb = new StringBuilder();
        long mil = n / 1_000_000, th = (n / 1000) % 1000, rest = n % 1000;
        if (mil > 0) sb.append(tripleRu((int) mil, false)).append(' ').append(form(mil, "миллион", "миллиона", "миллионов")).append(' ');
        if (th > 0) sb.append(tripleRu((int) th, true)).append(' ').append(form(th, "тысяча", "тысячи", "тысяч")).append(' ');
        if (rest > 0) sb.append(tripleRu((int) rest, false));
        return sb.toString().trim();
    }

    private static String tripleRu(int n, boolean fem) {
        StringBuilder sb = new StringBuilder();
        int h = n / 100, t = (n / 10) % 10, u = n % 10;
        if (h > 0) sb.append(HUNDREDS_RU[h]).append(' ');
        if (t == 1) {
            sb.append(TEENS_RU[u]);
        } else {
            if (t > 1) sb.append(TENS_RU[t]).append(' ');
            if (u > 0) {
                if (fem && u == 1) sb.append("одна");
                else if (fem && u == 2) sb.append("две");
                else sb.append(UNITS_RU[u]);
            }
        }
        return sb.toString().trim();
    }

    /** Прості правила російської вимови для слова, якого немає у словниках. */
    static int[] guessRu(String w) {
        StringBuilder ipa = new StringBuilder();
        for (int i = 0; i < w.length(); i++) {
            char ch = w.charAt(i);
            boolean afterCons = i > 0 && "аеёиоуыэюяъь'".indexOf(w.charAt(i - 1)) < 0;
            String soft = afterCons ? pick("ʲ", "") : "j";
            String s;
            switch (ch) {
                case 'а': s = pick("a", "ɑ"); break;
                case 'о': s = pick("ɔ", "o"); break;
                case 'у': s = "u"; break;
                case 'ы': s = pick("ɪ", "ɨ", "i"); break;
                case 'э': s = pick("ɛ", "e"); break;
                case 'и': s = (afterCons ? pick("ʲ", "") : "") + "i"; break;
                case 'е': s = soft + pick("ɛ", "e"); break;
                case 'ё': s = soft + pick("ɔ", "o"); break;
                case 'ю': s = soft + "u"; break;
                case 'я': s = soft + pick("a", "ɑ"); break;
                case 'б': s = "b"; break;
                case 'в': s = pick("ʋ", "v", "w"); break;
                case 'г': s = pick("ɡ", "g", "ɦ"); break;
                case 'д': s = "d"; break;
                case 'ж': s = pick("ʒ", "z"); break;
                case 'з': s = "z"; break;
                case 'й': s = "j"; break;
                case 'к': s = "k"; break;
                case 'л': s = pick("ɫ", "l"); break;
                case 'м': s = "m"; break;
                case 'н': s = "n"; break;
                case 'п': s = "p"; break;
                case 'р': s = "r"; break;
                case 'с': s = "s"; break;
                case 'т': s = "t"; break;
                case 'ф': s = "f"; break;
                case 'х': s = "x"; break;
                case 'ц': s = pick("t͡s", "ts"); break;
                case 'ч': s = pick("t͡ʃʲ", "t͡ʃ", "tʃ"); break;
                case 'ш': s = pick("ʃ", "s"); break;
                case 'щ': s = pick("ʃʲː", "ʃʲ", "ʃ"); break;
                case 'ь': s = pick("ʲ", ""); break;
                default: s = ""; break;
            }
            ipa.append(s);
        }
        List<Integer> ids = new ArrayList<>();
        for (int i = 0; i < ipa.length(); i++) {
            Integer v = charmap.get(ipa.substring(i, i + 1));
            if (v != null) ids.add(v);
        }
        int[] r = new int[ids.size()];
        for (int i = 0; i < r.length; i++) r[i] = ids.get(i);
        return r;
    }

    private static String numbers(String t) {
        Matcher m = NUM.matcher(t);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String g = m.group();
            String words;
            int sep = Math.max(g.indexOf('.'), g.indexOf(','));
            if (sep > 0) {
                words = digits(g.substring(0, sep)) + " кома " + digits(g.substring(sep + 1));
            } else {
                words = digits(g);
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(" " + words + " "));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String digits(String d) {
        if (d.length() > 9 || (d.length() > 1 && d.startsWith("0"))) {
            StringBuilder sb = new StringBuilder();
            for (char c : d.toCharArray()) sb.append(UNITS[c - '0']).append(' ');
            return sb.toString().trim();
        }
        return number(Long.parseLong(d));
    }

    private static final String[] UNITS = {"нуль", "один", "два", "три", "чотири", "п'ять", "шість", "сім", "вісім", "дев'ять"};
    private static final String[] TEENS = {"десять", "одинадцять", "дванадцять", "тринадцять", "чотирнадцять", "п'ятнадцять",
            "шістнадцять", "сімнадцять", "вісімнадцять", "дев'ятнадцять"};
    private static final String[] TENS = {"", "", "двадцять", "тридцять", "сорок", "п'ятдесят", "шістдесят", "сімдесят",
            "вісімдесят", "дев'яносто"};
    private static final String[] HUNDREDS = {"", "сто", "двісті", "триста", "чотириста", "п'ятсот", "шістсот", "сімсот",
            "вісімсот", "дев'ятсот"};

    static String number(long n) {
        if (n == 0) return "нуль";
        StringBuilder sb = new StringBuilder();
        long mil = n / 1_000_000, th = (n / 1000) % 1000, rest = n % 1000;
        if (mil > 0) sb.append(triple((int) mil, false)).append(' ').append(form(mil, "мільйон", "мільйони", "мільйонів")).append(' ');
        if (th > 0) sb.append(triple((int) th, true)).append(' ').append(form(th, "тисяча", "тисячі", "тисяч")).append(' ');
        if (rest > 0) sb.append(triple((int) rest, false));
        return sb.toString().trim();
    }

    private static String triple(int n, boolean fem) {
        StringBuilder sb = new StringBuilder();
        int h = n / 100, t = (n / 10) % 10, u = n % 10;
        if (h > 0) sb.append(HUNDREDS[h]).append(' ');
        if (t == 1) {
            sb.append(TEENS[u]);
        } else {
            if (t > 1) sb.append(TENS[t]).append(' ');
            if (u > 0) {
                if (fem && u == 1) sb.append("одна");
                else if (fem && u == 2) sb.append("дві");
                else sb.append(UNITS[u]);
            }
        }
        return sb.toString().trim();
    }

    private static String form(long n, String one, String few, String many) {
        long d = n % 100;
        if (d >= 11 && d <= 14) return many;
        long u = n % 10;
        if (u == 1) return one;
        if (u >= 2 && u <= 4) return few;
        return many;
    }
}
