package ua.nika.holos;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Process;

import java.util.ArrayList;
import java.util.List;

/**
 * Версія 8: підготовка наперед. Ніка надсилає тексти елементів навколо фокуса (і екран, що відкрився), а голос
 * тихо готує їх у пам'ять фраз, поки нічого не озвучує. Спершу готуються початки всіх текстів, потім решта.
 * Нове надсилання замінює стару чергу (важливіше те, що біля фокуса зараз).
 */
final class Prefetch {
    /** Часті слова Ніки: готуються одразу після завантаження моделі. */
    static final String[] COMMON = {
            "Кнопка", "Двічі торкніться", "щоб активувати", "Перемикач", "Увімкнено", "Вимкнено", "Прапорець",
            "Позначено", "Не позначено", "Поле редагування", "Заголовок", "Посилання", "Список", "Вкладка",
            "Вибрано", "Не вибрано", "Зображення", "Головний екран", "Сповіщення", "Назад", "Пошук", "Налаштування",
            "Меню", "Більше параметрів", "Закрити", "Скасувати", "Гаразд", "Так", "Ні", "Готово", "Надіслати",
            "Повідомлення", "Телефон", "Контакти", "Камера", "Галерея", "Годинник", "Календар", "Двічі торкніться й утримуйте",
            "щоб натиснути й утримувати", "Сторінка", "Клавіатура", "Ніка", "Повзунок", "Без назви", "Вікно", "Сповіщення",
            "Прокрутити вперед", "Прокрутити назад", "Новий рядок", "Пробіл", "Видалити",
            // Версія 9: те саме російською (телефон без української мови).
            "Переключатель", "Включено", "Отключено", "Флажок", "отмечено", "не отмечено", "выбрано", "не выбрано",
            "Поле редактирования", "Ссылка", "Изображение", "Окно", "Главный экран", "Уведомление", "Поиск",
            "Настройки", "Еще", "Закрыть", "Отмена", "Готово", "Отправить", "Сообщение", "Поделиться",
            "Дополнительные параметры", "Назад", "Список", "Заголовок", "Вкладка", "Ползунок", "Клавиатура скрыта",
            "Экран выключен", "Разблокировано", "Двойное нажатие", "Двойное нажатие и удерживание", "Без названия",
            "Новое сообщение", "Непрочитанные сообщения", "Прокрутить вперед", "Прокрутить назад", "Удалить", "Пробел"};

    private static final Object lock = new Object();
    private static List<String> queue = new ArrayList<>();
    private static Thread worker;
    static volatile int done = 0;

    private Prefetch() { }

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE);
    }

    /** Запам'ятати голос і швидкість, якими говорить Ніка (готувати наперед треба саме ними). */
    static void remember(Context c, String voiceId, float eff) {
        prefs(c).edit().putString("last_voice", voiceId).putFloat("last_eff", eff).apply();
    }

    /** Версія 16: швидкість Ніки для легких голосів (у кожного голосу ще й своя швидкість). */
    static void rememberRate(Context c, float rate) {
        prefs(c).edit().putFloat("last_rate", rate).apply();
    }

    static void submit(Context ctx, List<String> texts, boolean replace) {
        final Context c = ctx.getApplicationContext();
        // Порядок: спершу перші частини всіх текстів, потім решта.
        List<String> firsts = new ArrayList<>(), rest = new ArrayList<>();
        for (String t : texts) {
            if (t == null) continue;
            List<Synth.Item> items = Synth.items(t);
            for (int i = 0; i < items.size() && i < 4; i++) (i == 0 ? firsts : rest).add(items.get(i).text);
        }
        synchronized (lock) {
            List<String> q = replace ? new ArrayList<>() : new ArrayList<>(queue);
            q.addAll(firsts);
            q.addAll(rest);
            queue = q;
            if (worker == null || !worker.isAlive()) {
                worker = new Thread(() -> run(c), "holos-prefetch");
                worker.start();
            }
            lock.notifyAll();
        }
    }

    private static void run(Context c) {
        try { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND); } catch (Exception ignored) { }
        while (true) {
            String text;
            synchronized (lock) {
                if (queue.isEmpty()) {
                    try { lock.wait(60000); } catch (InterruptedException e) { return; }
                    if (queue.isEmpty()) { worker = null; return; }
                }
                text = queue.remove(0);
            }
            try {
                // Справжнє озвучення важливіше: чекати, поки воно закінчиться.
                while (Synth.active.get() > 0) Thread.sleep(40);
                if (PiperVoices.on(c)) {
                    float rate = prefs(c).getFloat("last_rate", 1f);
                    if (PiperSynth.prepare(c, text, rate, () -> Synth.active.get() > 0)) done++;
                    continue;
                }
                if (!Engine.ready() && !Engine.load(c)) continue;
                String vid = prefs(c).getString("last_voice", "");
                Voices.V v = Voices.byId(c, vid);
                if (v == null) v = Voices.chosen(c);
                if (v == null) continue;
                float eff = prefs(c).getFloat("last_eff", Voices.speed(c, v.id) / 100f);
                float ms = Synth.modelSpeed(c, eff);
                boolean shorten = Engine.shortPauses(c);
                String key = PhraseCache.key(v.id, Engine.variant(c), ms, shorten, text);
                if (PhraseCache.has(c, key)) continue;
                float[] r = Synth.render(c, text, v.id, Voices.style(c, v.id), ms, shorten, null,
                        () -> Synth.active.get() > 0);
                if (r == null) {
                    // Ніці треба говорити: відкласти цей текст на початок черги.
                    synchronized (lock) { queue.add(0, text); }
                    continue;
                }
                done++;
            } catch (Throwable e) {
                Journal.add(c, "підготовка наперед: " + e);
            }
        }
    }
}
