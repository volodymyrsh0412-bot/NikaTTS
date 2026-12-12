package ua.nika.holos;

import android.content.Context;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Ніка TTS 5: назви смайлів і знаків (€, №, °, стрілки…) словами мови тексту. Вмикається в налаштуваннях.
 */
final class Symbols {
    static final String PREF = "symbols_on";

    /** знак -> назви: українська, російська, англійська */
    private static final Map<String, String[]> NAMES = new LinkedHashMap<>();

    private static void put(String s, String uk, String ru, String en) {
        NAMES.put(s, new String[]{uk, ru, en});
    }

    static {
        put("😀", "усміхнене обличчя", "улыбающееся лицо", "grinning face");
        put("😃", "усмішка", "улыбка", "smiling face");
        put("😄", "широка усмішка", "широкая улыбка", "big smile");
        put("😁", "сяюча усмішка", "сияющая улыбка", "beaming face");
        put("😆", "регіт", "хохот", "laughing");
        put("😅", "усмішка з потом", "улыбка с потом", "sweat smile");
        put("😂", "сльози сміху", "слёзы смеха", "tears of joy");
        put("🤣", "качаюся від сміху", "катаюсь от смеха", "rolling on the floor laughing");
        put("🙂", "легка усмішка", "лёгкая улыбка", "slight smile");
        put("😉", "підморгування", "подмигивание", "wink");
        put("😊", "сором'язлива усмішка", "смущённая улыбка", "blush");
        put("😇", "янгол", "ангел", "angel");
        put("🥰", "закоханий", "влюблённый", "smiling face with hearts");
        put("😍", "очі-сердечка", "глаза-сердечки", "heart eyes");
        put("😘", "повітряний поцілунок", "воздушный поцелуй", "blowing a kiss");
        put("😋", "смачно", "вкусно", "yummy");
        put("😜", "язик і підморгування", "язык и подмигивание", "winking with tongue");
        put("🤔", "задумливий", "задумчивый", "thinking");
        put("🤗", "обійми", "объятия", "hug");
        put("😐", "байдужий", "равнодушный", "neutral face");
        put("😏", "хитра усмішка", "ухмылка", "smirk");
        put("🙄", "закочені очі", "закатанные глаза", "eye roll");
        put("😬", "гримаса", "гримаса", "grimace");
        put("😔", "задумливий сум", "печаль", "pensive");
        put("😢", "сльоза", "слеза", "crying");
        put("😭", "ридання", "рыдание", "loudly crying");
        put("😡", "лють", "ярость", "angry");
        put("😠", "сердитий", "сердитый", "angry face");
        put("😱", "жах", "ужас", "screaming in fear");
        put("😳", "збентежений", "смущённый", "flushed");
        put("😴", "сон", "сон", "sleeping");
        put("😎", "окуляри, круто", "очки, круто", "cool");
        put("🤩", "в захваті", "в восторге", "star struck");
        put("🥳", "свято", "праздник", "party face");
        put("😷", "маска", "маска", "face with mask");
        put("🤒", "хворий", "больной", "sick");
        put("🙏", "складені долоні", "сложенные ладони", "folded hands");
        put("👍", "клас", "класс", "thumbs up");
        put("👎", "погано", "плохо", "thumbs down");
        put("👌", "добре", "хорошо", "OK hand");
        put("👏", "оплески", "аплодисменты", "clapping");
        put("🙌", "руки вгору", "руки вверх", "raising hands");
        put("💪", "сила", "сила", "flexed biceps");
        put("✌", "перемога", "победа", "victory hand");
        put("🤝", "рукостискання", "рукопожатие", "handshake");
        put("👋", "помах рукою", "взмах рукой", "waving hand");
        put("❤", "червоне серце", "красное сердце", "red heart");
        put("💙", "синє серце", "синее сердце", "blue heart");
        put("💛", "жовте серце", "жёлтое сердце", "yellow heart");
        put("💚", "зелене серце", "зелёное сердце", "green heart");
        put("💔", "розбите серце", "разбитое сердце", "broken heart");
        put("🔥", "вогонь", "огонь", "fire");
        put("✨", "іскри", "искры", "sparkles");
        put("⭐", "зірка", "звезда", "star");
        put("🌹", "троянда", "роза", "rose");
        put("💐", "букет", "букет", "bouquet");
        put("🎉", "хлопавка", "хлопушка", "party popper");
        put("🎁", "подарунок", "подарок", "gift");
        put("🎂", "торт", "торт", "birthday cake");
        put("☀", "сонце", "солнце", "sun");
        put("🌧", "дощ", "дождь", "rain");
        put("❄", "сніжинка", "снежинка", "snowflake");
        put("☕", "кава", "кофе", "coffee");
        put("🍕", "піца", "пицца", "pizza");
        put("✅", "готово", "готово", "check mark");
        put("✔", "галочка", "галочка", "check");
        put("❌", "хрестик", "крестик", "cross mark");
        put("❗", "знак оклику", "восклицательный знак", "exclamation mark");
        put("❓", "знак питання", "вопросительный знак", "question mark");
        put("⚠", "увага", "внимание", "warning");
        put("📞", "телефон", "телефон", "telephone");
        put("📷", "фотоапарат", "фотоаппарат", "camera");
        put("🎵", "нота", "нота", "musical note");
        put("💯", "сто балів", "сто баллов", "hundred points");
        put("🤦", "фейспалм", "фейспалм", "face palm");
        put("🤷", "знизую плечима", "пожимаю плечами", "shrug");
        put("🇺🇦", "прапор України", "флаг Украины", "flag of Ukraine");
        put("€", "євро", "евро", "euro");
        put("$", "долар", "доллар", "dollar");
        put("₴", "гривня", "гривна", "hryvnia");
        put("£", "фунт", "фунт", "pound");
        put("₽", "рубль", "рубль", "ruble");
        put("№", "номер", "номер", "number");
        put("§", "параграф", "параграф", "section");
        put("©", "копірайт", "копирайт", "copyright");
        put("®", "зареєстровано", "зарегистрировано", "registered");
        put("™", "торгова марка", "торговая марка", "trademark");
        put("°", "градусів", "градусов", "degrees");
        put("±", "плюс-мінус", "плюс-минус", "plus or minus");
        put("×", "помножити", "умножить", "times");
        put("÷", "поділити", "разделить", "divided by");
        put("≈", "приблизно", "примерно", "approximately");
        put("≠", "не дорівнює", "не равно", "not equal");
        put("≤", "менше або дорівнює", "меньше или равно", "less than or equal");
        put("≥", "більше або дорівнює", "больше или равно", "greater than or equal");
        put("→", "стрілка вправо", "стрелка вправо", "right arrow");
        put("←", "стрілка вліво", "стрелка влево", "left arrow");
        put("↑", "стрілка вгору", "стрелка вверх", "up arrow");
        put("↓", "стрілка вниз", "стрелка вниз", "down arrow");
        put("•", "", "", "");
        put("★", "зірка", "звезда", "star");
        put("♥", "серце", "сердце", "heart");
    }

    private Symbols() { }

    static boolean on(Context c) {
        return c.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE).getBoolean(PREF, true);
    }

    static String apply(Context c, String text) {
        if (text == null || text.isEmpty() || !on(c)) return text;
        boolean any = false;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch >= 0x80 || ch == '$') { any = true; break; }
        }
        if (!any) return text;
        boolean cyr = false, ru;
        for (int i = 0; i < text.length(); i++) {
            if (Character.UnicodeBlock.of(text.charAt(i)) == Character.UnicodeBlock.CYRILLIC) { cyr = true; break; }
        }
        ru = cyr && TextFront.detect(text) == TextFront.RU;
        int k = !cyr ? 2 : ru ? 1 : 0;
        // Варіанти смайлів (U+FE0F) і відтінки шкіри не читаються.
        String t = text.replace("️", "").replaceAll("[\\x{1F3FB}-\\x{1F3FF}]", "");
        StringBuilder sb = new StringBuilder(t);
        for (Map.Entry<String, String[]> e : NAMES.entrySet()) {
            String s = e.getKey();
            int at = sb.indexOf(s);
            while (at >= 0) {
                String name = e.getValue()[k];
                String rep = name.isEmpty() ? " " : " " + name + " ";
                sb.replace(at, at + s.length(), rep);
                at = sb.indexOf(s, at + rep.length());
            }
        }
        return sb.toString().replaceAll("[ \\t]{2,}", " ").trim();
    }
}
