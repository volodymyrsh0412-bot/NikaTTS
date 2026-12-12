package ua.nika.holos;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Версія 16: текст -> знаки вимови для легких голосів Piper.
 * - Текст ділиться на шматки за абеткою: кирилиця (українська чи російська) і латиниця (англійська).
 * - Числа, час і знаки читаються словами мовою шматка.
 * - Вимова слів — зі словників espeak (piper_uk/ru/en.bin), а наголос в українських словах — з нашого великого словника
 *   наголосів (lex.bin, 2,9 мільйона слів). Незнайомі слова — прості правила.
 * - Український голос «ukrainian_tts» читає букви, тому йому даються самі букви зі знаком наголосу.
 */
final class PiperText {
    static final class Run {
        final String lang;
        final PiperVoices.PV voice;
        final String text;

        Run(String lang, PiperVoices.PV voice, String text) {
            this.lang = lang; this.voice = voice; this.text = text;
        }
    }

    private static String[] syms = new String[0];
    private static final Set<String> symSet = new HashSet<>();
    private static boolean loaded = false;

    private PiperText() { }

    static synchronized boolean load(Context c) {
        if (loaded) return true;
        TextFront.load(c);
        Lexicon.open(c);
        Lexicon.PUK.openOne(c);
        Lexicon.PRU.openOne(c);
        Lexicon.PEN.openOne(c);
        try {
            JSONObject m = new JSONObject(new String(Voices.read(c, "piper_lex.json"), "UTF-8"));
            JSONArray a = m.getJSONArray("symbols");
            syms = new String[a.length()];
            for (int i = 0; i < a.length(); i++) {
                syms[i] = a.getString(i);
                symSet.add(syms[i]);
            }
            Journal.add(c, "вимова легких голосів: знаків " + syms.length + ", через " + m.optString("backend")
                    + ", слів " + m.optJSONObject("counts"));
        } catch (Exception e) {
            Journal.add(c, "piper_lex.json не прочитано: " + e);
        }
        loaded = true;
        return true;
    }

    // ------------------------------------------------------------------ шматки за мовою

    private static final Pattern LATIN = Pattern.compile("[A-Za-z][A-Za-z'’]*(?:[ .\\-]+[A-Za-z][A-Za-z'’]*)*");

    private static boolean hasCyr(String t) {
        for (int i = 0; i < t.length(); i++) {
            if (Character.UnicodeBlock.of(t.charAt(i)) == Character.UnicodeBlock.CYRILLIC) return true;
        }
        return false;
    }

    private static boolean hasLetterOrDigit(String t) {
        for (int i = 0; i < t.length(); i++) if (Character.isLetterOrDigit(t.charAt(i))) return true;
        return false;
    }

    private static final Pattern DIGITS_ONLY = Pattern.compile("[\\d\\s.,:;/\\-+%№#()]*\\d[\\d\\s.,:;/\\-+%№#()]*");
    private static final Pattern NUMBER = Pattern.compile("\\d+(?:[.,:/\\-]\\d+)*");

    /**
     * Поділ тексту на шматки з голосами. Порожній список — немає жодного завантаженого голосу.
     * Ніка TTS 5: «Ігнорувати цифри при визначенні мови» — шматок із самих цифр іде разом із сусіднім текстом;
     * «Числа завжди кирилицею» — числа в англійському тексті читає кириличний голос основної мови.
     */
    static List<Run> runs(Context c, String text) {
        List<Run> raw = runsRaw(c, text);
        boolean numCyr = Lang.on(c, Lang.PREF_NUMBERS_CYR, false);
        boolean ignore = Lang.on(c, Lang.PREF_IGNORE_DIGITS, true);
        List<Run> out = raw;
        if (ignore && raw.size() > 1) {
            out = new ArrayList<>();
            for (int i = 0; i < raw.size(); i++) {
                Run r = raw.get(i);
                if (DIGITS_ONLY.matcher(r.text).matches()) {
                    if (!out.isEmpty()) {
                        Run last = out.remove(out.size() - 1);
                        out.add(new Run(last.lang, last.voice, last.text + r.text));
                        continue;
                    }
                    if (i + 1 < raw.size()) {
                        Run next = raw.get(i + 1);
                        raw.set(i + 1, new Run(next.lang, next.voice, r.text + next.text));
                        continue;
                    }
                }
                out.add(r);
            }
        }
        if (!numCyr) return out;
        String ml = Lang.HINT.get() != null ? Lang.HINT.get() : Lang.main(c);
        String other = PiperVoices.UK.equals(ml) ? PiperVoices.RU : PiperVoices.UK;
        PiperVoices.PV cv = Lang.enabled(c, ml) ? Mix.voiceFor(c, ml) : null;
        if (cv == null && Lang.enabled(c, other)) cv = Mix.voiceFor(c, other);
        if (cv == null) return out;
        List<Run> res = new ArrayList<>();
        for (Run r : out) {
            if (!PiperVoices.EN.equals(r.lang)) {
                res.add(r);
                continue;
            }
            Matcher m = NUMBER.matcher(r.text);
            int at = 0;
            while (m.find()) {
                String before = r.text.substring(at, m.start());
                if (hasLetterOrDigit(before)) res.add(new Run(r.lang, r.voice, before));
                res.add(new Run(cv.lang, cv, m.group()));
                at = m.end();
            }
            String rest = r.text.substring(at);
            if (hasLetterOrDigit(rest)) res.add(new Run(r.lang, r.voice, rest));
        }
        return res;
    }

    private static List<Run> runsRaw(Context c, String text) {
        List<Run> out = new ArrayList<>();
        // Ніка TTS 4: голос мови — «Ніка» або голос іншого синтезатора (Mix).
        // Ніка TTS 6: вимкнена мова не має свого голосу — її текст читає голос увімкненої мови.
        PiperVoices.PV uk = Lang.enabled(c, PiperVoices.UK) ? Mix.voiceFor(c, PiperVoices.UK) : null;
        PiperVoices.PV ru = Lang.enabled(c, PiperVoices.RU) ? Mix.voiceFor(c, PiperVoices.RU) : null;
        PiperVoices.PV en = Lang.enabled(c, PiperVoices.EN) ? Mix.voiceFor(c, PiperVoices.EN) : null;
        boolean cyr = hasCyr(text);
        if (!cyr && en != null) {
            out.add(new Run(PiperVoices.EN, en, text));
            return out;
        }
        // Ніка TTS 5: мова шматка — за явними ознаками, інакше мова всього тексту, інакше основна мова.
        String cyrLang = Lang.fragment(c, text);
        PiperVoices.PV cv = PiperVoices.RU.equals(cyrLang) ? ru : uk;
        if (cv == null) {
            cv = uk != null ? uk : ru;
            if (cv == null) {
                if (en != null) out.add(new Run(PiperVoices.EN, en, Lang.latin(text)));
                return out;
            }
            cyrLang = cv.lang;
        }
        if (en == null) {
            out.add(new Run(cyrLang, cv, text));
            return out;
        }
        Matcher m = LATIN.matcher(text);
        int at = 0;
        while (m.find()) {
            addCyr(out, cyrLang, cv, text.substring(at, m.start()));
            out.add(new Run(PiperVoices.EN, en, m.group()));
            at = m.end();
        }
        addCyr(out, cyrLang, cv, text.substring(at));
        return out;
    }

    private static void addCyr(List<Run> out, String lang, PiperVoices.PV v, String t) {
        if (t.trim().isEmpty()) return;
        if (!hasLetterOrDigit(t)) {
            // лише розділові знаки: дописати до попереднього шматка
            if (!out.isEmpty()) {
                Run last = out.remove(out.size() - 1);
                out.add(new Run(last.lang, last.voice, last.text + t));
            }
            return;
        }
        out.add(new Run(lang, v, t));
    }

    // ------------------------------------------------------------------ текст словами

    static String normalize(String text, String lang) {
        String t = text.replace("\"", "").replace("«", "").replace("»", "").replace("„", "").replace("“", "").replace("”", "");
        t = Normalizer.normalize(t, Normalizer.Form.NFKC);
        t = t.replaceAll("[‐-―−]", "-").replace("…", ".");
        if (PiperVoices.EN.equals(lang)) {
            t = t.replace("%", " percent ").replace("+", " plus ").replace("&", " and ").replace("@", " at ").replace("#", " number ");
            t = timesEn(t);
            t = numbersEn(t);
            t = t.toLowerCase(Locale.US).replaceAll("[’ʼ`´]", "'");
        } else {
            boolean ru = PiperVoices.RU.equals(lang);
            if (ru) t = t.replace("%", " процентов ").replace("+", " плюс ").replace("&", " и ").replace("@", " собака ").replace("#", " решётка ");
            else t = t.replace("%", " відсотків ").replace("+", " плюс ").replace("&", " і ").replace("@", " ет ").replace("#", " решітка ");
            t = TextFront.times(t, ru);
            t = TextFront.numbers(t, ru);
            t = Normalizer.normalize(t, Normalizer.Form.NFC).toLowerCase(new Locale("uk"));
            t = t.replaceAll("[’ʼ`´]", "'");
            if (!ru) t = TextFront.russian(t);
            t = TextFront.latin(t);
        }
        t = t.replace(" - ", ", ");
        return t.replaceAll("\\s+", " ").trim();
    }

    // ------------------------------------------------------------------ знаки вимови

    private static final Pattern TOK = Pattern.compile("[\\p{L}'\\-]+|[,.!?:;]");

    /** Знаки для моделі: для голосу «букви» — букви з наголосом; інакше — вимова espeak. */
    static List<String> phonemes(PiperEngine.Model m, String lang, String text) {
        String t = normalize(text, lang);
        List<String> out = new ArrayList<>();
        Matcher mt = TOK.matcher(t);
        while (mt.find()) {
            String tok = mt.group();
            if (",.!?:;".indexOf(tok.charAt(0)) >= 0) {
                if (!out.isEmpty() && out.get(out.size() - 1).equals(" ")) out.remove(out.size() - 1);
                out.add(tok);
                continue;
            }
            String w = tok.replaceAll("^['\\-]+|['\\-]+$", "");
            if (w.isEmpty()) continue;
            if (!out.isEmpty()) out.add(" ");
            if (m.multi) {
                // Ніка TTS 7: мультиголос вчився на тій самій вимові, що й голоси «Ніка» кожної мови.
                if (PiperVoices.UK.equals(lang)) addIpa(out, m, w);
                else addWordKnown(out, m, lang, w);
            } else if (m.ipa) addIpa(out, m, w);
            else if (m.text) addLetters(out, w);
            else addWord(out, lang, w);
        }
        if (!out.isEmpty() && ".!?,:;".indexOf(out.get(out.size() - 1).charAt(0)) < 0) out.add(".");
        return out;
    }

    private static final String UK_VOWELS = "аеєиіїоуюя";

    private static int vowelLetters(String w) {
        int n = 0;
        for (int i = 0; i < w.length(); i++) if (UK_VOWELS.indexOf(w.charAt(i)) >= 0) n++;
        return n;
    }

    private static final String IPA_UK_V = "aɑeɛiɪɔouɨʊəɐæyʉ";

    /** Номер наголошеного голосного (0 — перший) за словником lex.bin; -1, якщо невідомо. */
    static int stressIndex(String w) {
        int letters = vowelLetters(w);
        if (letters == 1) return 0;
        if (letters == 0) return -1;
        int[] ids = Lexicon.UK.lookup(w);
        if (ids == null) return -1;
        int vowels = 0, found = -1;
        boolean mark = false;
        for (int id : ids) {
            String s = TextFront.charOf(id);
            if (s == null) continue;
            for (int i = 0; i < s.length(); i++) {
                char ch = s.charAt(i);
                if (ch == 'ˈ') {
                    mark = true;
                } else if (IPA_UK_V.indexOf(ch) >= 0) {
                    if (mark && found < 0) found = vowels;
                    vowels++;
                }
            }
        }
        return vowels == letters ? found : -1;
    }

    /** Голос «букви» (ukrainian_tts): букви слова, знак наголосу після наголошеного голосного, розкладені (NFD). */
    private static void addLetters(List<String> out, String w) {
        int k = vowelLetters(w) > 1 ? stressIndex(w) : -1;
        StringBuilder sb = new StringBuilder();
        int v = 0;
        for (int i = 0; i < w.length(); i++) {
            char ch = w.charAt(i);
            sb.append(ch);
            if (UK_VOWELS.indexOf(ch) >= 0) {
                if (v == k) sb.append('́');
                v++;
            }
        }
        String d = Normalizer.normalize(sb.toString(), Normalizer.Form.NFD);
        for (int i = 0; i < d.length(); i++) out.add(String.valueOf(d.charAt(i)));
    }

    /**
     * Версія 17: голос «Ніка» українська вчився на вимові IPA з наголосом (ipa-uk), тій самій, що в нашому словнику
     * lex.bin. Слово -> знаки словника (або прості правила), розкладені (NFD), без дужок-зв'язок; лише знаки моделі.
     */
    private static void addIpa(List<String> out, PiperEngine.Model m, String w) {
        int[] ids = Lexicon.UK.lookup(w);
        if (ids == null && Lexicon.RU.loaded()) ids = Lexicon.RU.lookup(w);
        if (ids == null) ids = TextFront.guess(w);
        StringBuilder sb = new StringBuilder();
        for (int id : ids) {
            String s = TextFront.charOf(id);
            if (s != null) sb.append(s);
        }
        String d = Normalizer.normalize(sb.toString(), Normalizer.Form.NFD);
        for (int i = 0; i < d.length(); i++) {
            char ch = d.charAt(i);
            if (ch == '\u0361' || ch == '\u035C') continue;
            String s = String.valueOf(ch);
            if (m.ids.containsKey(s)) out.add(s);
        }
    }

    /** Ніка TTS 7: вимова espeak слова, лише знаки, які знає модель (розкладені, як у навчанні). */
    private static void addWordKnown(List<String> out, PiperEngine.Model m, String lang, String w) {
        List<String> ph = new ArrayList<>();
        addWord(ph, lang, w);
        for (String p : ph) {
            String d = Normalizer.normalize(p, Normalizer.Form.NFD);
            for (int i = 0; i < d.length(); i++) {
                String s = String.valueOf(d.charAt(i));
                if (m.ids.containsKey(s)) out.add(s);
            }
        }
    }

    private static Lexicon lex(String lang) {
        if (PiperVoices.RU.equals(lang)) return Lexicon.PRU;
        if (PiperVoices.EN.equals(lang)) return Lexicon.PEN;
        return Lexicon.PUK;
    }

    private static List<String> lookup(String lang, String w) {
        if (syms.length == 0) return null;
        int[] v = lex(lang).lookup(w);
        if (v == null) return null;
        List<String> out = new ArrayList<>();
        for (int i : v) if (i >= 0 && i < syms.length) out.add(syms[i]);
        return out;
    }

    private static void addWord(List<String> out, String lang, String w) {
        List<String> ph = lookup(lang, w);
        if (ph == null && w.indexOf('-') > 0) {
            ph = new ArrayList<>();
            for (String part : w.split("-")) {
                if (part.isEmpty()) continue;
                List<String> p = lookup(lang, part);
                if (p == null) p = rules(lang, part);
                if (PiperVoices.UK.equals(lang)) p = restress(p, stressIndex(part), vowelLetters(part));
                if (!ph.isEmpty()) ph.add(" ");
                ph.addAll(p);
            }
            out.addAll(ph);
            return;
        }
        if (ph == null) ph = rules(lang, w);
        if (PiperVoices.UK.equals(lang)) ph = restress(ph, stressIndex(w), vowelLetters(w));
        out.addAll(ph);
    }

    // ------------------------------------------------------------------ наголос у вимові espeak

    private static final String IPA_V = "aeiouyɪɛɔʊəɐæɑɒʌɨʉɜøœɯɤ";

    private static boolean isV(String s) {
        return s.length() == 1 && IPA_V.indexOf(s.charAt(0)) >= 0;
    }

    private static boolean isMod(String s) {
        if (s.length() != 1) return false;
        char ch = s.charAt(0);
        return ch == 'ʲ' || ch == 'ː' || ch == 'ˑ' || ch == 'ʷ' || (ch >= 0x0300 && ch <= 0x036F && ch != 0x0361);
    }

    /** Поставити наголос (ˈ) на k-й голосний; якщо голосних у вимові інша кількість, лишити як дав espeak. */
    static List<String> restress(List<String> ph, int k, int letters) {
        if (k < 0) return ph;
        List<String> q = new ArrayList<>();
        for (String s : ph) if (!s.equals("ˈ") && !s.equals("ˌ")) q.add(s);
        List<Integer> vs = new ArrayList<>();
        for (int i = 0; i < q.size(); i++) if (isV(q.get(i))) vs.add(i);
        if (vs.size() != letters || k >= vs.size()) return ph;
        int p = vs.get(k);
        int s = p;
        boolean vowelBefore = false;
        for (int i = 0; i < p; i++) if (isV(q.get(i))) { vowelBefore = true; break; }
        if (!vowelBefore) {
            s = 0;
        } else {
            int i = p - 1;
            if (i >= 0 && !isV(q.get(i)) && !q.get(i).equals(" ")) {
                while (i > 0 && isMod(q.get(i))) i--;
                if (i - 2 >= 0 && q.get(i - 1).equals("͡")) i -= 2;
                s = Math.max(0, i);
            }
        }
        q.add(s, "ˈ");
        return q;
    }

    // ------------------------------------------------------------------ незнайомі слова

    private static String pick(String... options) {
        for (String o : options) {
            boolean ok = true;
            for (int i = 0; i < o.length(); i++) {
                if (!symSet.isEmpty() && !symSet.contains(o.substring(i, i + 1))) { ok = false; break; }
            }
            if (ok) return o;
        }
        return options[options.length - 1];
    }

    private static void addAll(List<String> out, String s) {
        String d = Normalizer.normalize(s, Normalizer.Form.NFD);
        for (int i = 0; i < d.length(); i++) out.add(String.valueOf(d.charAt(i)));
    }

    static List<String> rules(String lang, String w) {
        List<String> out = new ArrayList<>();
        if (PiperVoices.EN.equals(lang)) {
            for (int i = 0; i < w.length(); i++) {
                char ch = w.charAt(i);
                String s;
                switch (ch) {
                    case 'a': s = pick("æ", "a"); break;
                    case 'b': s = "b"; break;
                    case 'c': s = "k"; break;
                    case 'd': s = "d"; break;
                    case 'e': s = pick("ɛ", "e"); break;
                    case 'f': s = "f"; break;
                    case 'g': s = pick("ɡ", "g"); break;
                    case 'h': s = "h"; break;
                    case 'i': s = pick("ɪ", "i"); break;
                    case 'j': s = pick("dʒ", "j"); break;
                    case 'k': s = "k"; break;
                    case 'l': s = "l"; break;
                    case 'm': s = "m"; break;
                    case 'n': s = "n"; break;
                    case 'o': s = pick("ɑ", "o"); break;
                    case 'p': s = "p"; break;
                    case 'q': s = "k"; break;
                    case 'r': s = pick("ɹ", "r"); break;
                    case 's': s = "s"; break;
                    case 't': s = "t"; break;
                    case 'u': s = pick("ʌ", "u"); break;
                    case 'v': s = "v"; break;
                    case 'w': s = "w"; break;
                    case 'x': s = "ks"; break;
                    case 'y': s = "j"; break;
                    case 'z': s = "z"; break;
                    default: s = ""; break;
                }
                addAll(out, s);
            }
            return out;
        }
        boolean ru = PiperVoices.RU.equals(lang);
        for (int i = 0; i < w.length(); i++) {
            char ch = w.charAt(i);
            char prev = i > 0 ? w.charAt(i - 1) : ' ';
            boolean afterCons = i > 0 && "аеєиіїоуюяыэё'ъь-".indexOf(prev) < 0;
            String pal = afterCons ? pick("ʲ", "") : "j";
            String s;
            switch (ch) {
                case 'а': s = "a"; break;
                case 'е': s = ru ? pal + pick("e", "ɛ") : pick("ɛ", "e"); break;
                case 'и': s = ru ? pick("i", "ɪ") : pick("ɪ", "ɨ", "i"); break;
                case 'і': s = "i"; break;
                case 'о': s = pick(ru ? "o" : "ɔ", "o", "ɔ"); break;
                case 'у': s = "u"; break;
                case 'я': s = pal + "a"; break;
                case 'ю': s = pal + "u"; break;
                case 'є': s = pal + pick("ɛ", "e"); break;
                case 'ї': s = "ji"; break;
                case 'ы': s = pick("ɨ", "ɪ", "i"); break;
                case 'э': s = pick("e", "ɛ"); break;
                case 'ё': s = pal + "o"; break;
                case 'б': s = "b"; break;
                case 'в': s = ru ? "v" : pick("ʋ", "v", "w"); break;
                case 'г': s = ru ? pick("ɡ", "g") : pick("ɦ", "h", "ɣ"); break;
                case 'ґ': s = pick("ɡ", "g"); break;
                case 'д': s = "d"; break;
                case 'ж': s = pick("ʒ", "ʐ", "z"); break;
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
                case 'ц': s = "ts"; break;
                case 'ч': s = ru ? pick("tɕ", "tʃ") : "tʃ"; break;
                case 'ш': s = pick("ʃ", "ʂ", "s"); break;
                case 'щ': s = ru ? pick("ɕː", "ɕ", "ʃ") : "ʃtʃ"; break;
                case 'ь': s = pick("ʲ", ""); break;
                default: s = ""; break;
            }
            addAll(out, s);
        }
        return out;
    }

    // ------------------------------------------------------------------ англійські числа

    private static final Pattern NUM = Pattern.compile("\\d+(?:[.,]\\d+)?");
    private static final Pattern TIME = Pattern.compile("(?<!\\d)(\\d{1,2}):(\\d{2})(?!\\d)");
    private static final String[] ONES = {"zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine",
            "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen"};
    private static final String[] TENS = {"", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety"};

    static String numberEn(long n) {
        if (n < 20) return ONES[(int) n];
        if (n < 100) return TENS[(int) (n / 10)] + (n % 10 != 0 ? " " + ONES[(int) (n % 10)] : "");
        if (n < 1000) return ONES[(int) (n / 100)] + " hundred" + (n % 100 != 0 ? " " + numberEn(n % 100) : "");
        if (n < 1_000_000) return numberEn(n / 1000) + " thousand" + (n % 1000 != 0 ? " " + numberEn(n % 1000) : "");
        if (n < 1_000_000_000L) return numberEn(n / 1_000_000) + " million" + (n % 1_000_000 != 0 ? " " + numberEn(n % 1_000_000) : "");
        return numberEn(n / 1_000_000_000L) + " billion" + (n % 1_000_000_000L != 0 ? " " + numberEn(n % 1_000_000_000L) : "");
    }

    private static String digitsEn(String d) {
        if (d.length() > 12 || (d.length() > 1 && d.startsWith("0"))) {
            StringBuilder sb = new StringBuilder();
            for (char ch : d.toCharArray()) sb.append(ONES[ch - '0']).append(' ');
            return sb.toString().trim();
        }
        return numberEn(Long.parseLong(d));
    }

    private static String timesEn(String t) {
        Matcher m = TIME.matcher(t);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            int h = Integer.parseInt(m.group(1));
            String mm = m.group(2);
            String mins = mm.equals("00") ? "o'clock" : mm.charAt(0) == '0' ? "oh " + ONES[mm.charAt(1) - '0'] : numberEn(Integer.parseInt(mm));
            m.appendReplacement(sb, Matcher.quoteReplacement(" " + numberEn(h) + " " + mins + " "));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String numbersEn(String t) {
        Matcher m = NUM.matcher(t);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String g = m.group();
            int sep = Math.max(g.indexOf('.'), g.indexOf(','));
            String words = sep > 0 ? digitsEn(g.substring(0, sep)) + " point " + digitsEn(g.substring(sep + 1)) : digitsEn(g);
            m.appendReplacement(sb, Matcher.quoteReplacement(" " + words + " "));
        }
        m.appendTail(sb);
        return sb.toString();
    }
}
