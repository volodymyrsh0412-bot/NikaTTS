package ua.nika.holos;

/** Скільки часу пішло на останню фразу і скільки вона звучить: для перевірки, чи телефон тягне голос. */
final class Stats {
    static volatile long workMs = 0, audioMs = 0;

    private Stats() { }

    static void last(long work, long audio) {
        workMs = work;
        audioMs = audio;
    }
}
