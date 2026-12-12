# -*- coding: utf-8 -*-
"""Голос Ніки 16: словники вимови для легких голосів Piper (українська, російська, англійська).

Голоси Piper учились на вимові espeak-ng, тому й словники робимо тим самим espeak-ng (piper_phonemize, як у самого
Piper; якщо його немає — phonemizer). Слово -> знаки вимови (кожен знак — номер у спільній таблиці symbols).
Наголос в українських словах телефон потім ставить сам за нашим великим словником наголосів (lex.bin).

Запуск: python tools/piper_lex.py <тека виходу>
Вихід: piper_uk.bin, piper_ru.bin, piper_en.bin (формат HLX1, як lex.bin) і piper_lex.json (таблиця знаків).
"""
import json
import os
import re
import struct
import sys
import time
import unicodedata
from multiprocessing import Pool

T0 = time.time()
OUT = sys.argv[1]
os.makedirs(OUT, exist_ok=True)


def log(*a):
    print("[%5.0fs]" % (time.time() - T0), *a, flush=True)


FLAG = re.compile(r"\([a-z\-]+\)")

BACKEND = None
try:
    from piper_phonemize import phonemize_espeak  # noqa: F401
    BACKEND = "piper_phonemize"
except Exception as e:  # noqa: BLE001
    log("piper_phonemize немає:", e)
    BACKEND = "phonemizer"
log("вимова через:", BACKEND)


def _one(args):
    word, voice = args
    from piper_phonemize import phonemize_espeak
    try:
        sents = phonemize_espeak(word, voice)
    except Exception:  # noqa: BLE001
        return word, ""
    ph = " ".join("".join(s) for s in sents)
    return word, ph


def phonemize_all(words, voice, lang):
    out = {}
    if BACKEND == "piper_phonemize":
        with Pool(4) as pool:
            for i, (w, ph) in enumerate(pool.imap(_one, [(w, voice) for w in words], chunksize=500)):
                out[w] = ph
                if i % 50000 == 0:
                    log(lang, i, w, "->", ph)
        return out
    from phonemizer import phonemize
    from phonemizer.separator import Separator
    CH = 20000
    for i in range(0, len(words), CH):
        part = words[i:i + CH]
        phs = phonemize(part, language=voice, backend="espeak", with_stress=True, njobs=4, strip=True,
                        separator=Separator(phone="", word=" ", syllable=""), preserve_punctuation=False)
        for w, ph in zip(part, phs):
            out[w] = ph
        log(lang, i + len(part), part[0], "->", phs[0])
    return out


def clean(ph):
    ph = FLAG.sub("", ph)
    ph = unicodedata.normalize("NFD", ph)
    ph = re.sub(r"\s+", " ", ph).strip()
    # розділові знаки в межах слова не потрібні
    ph = re.sub(r"[.,!?;:\"«»()\[\]]", "", ph)
    return ph


def word_list(lang, n, pattern, extra=()):
    from wordfreq import top_n_list
    rx = re.compile(pattern)
    seen = set()
    out = []
    for w in list(extra) + top_n_list(lang, n):
        w = unicodedata.normalize("NFC", w).lower().replace("’", "'").replace("ʼ", "'")
        if rx.match(w) and w not in seen:
            seen.add(w)
            out.append(w)
    return out


UK_EXTRA = """кнопка перемикач прапорець позначено вимкнено увімкнено посилання зображення заголовок вкладка повзунок
вікно сповіщення налаштування головний екран двічі торкніться щоб активувати поле редагування список вибрано""".split()
RU_EXTRA = """переключатель отмечено флажок поле редактирования ссылка изображение окно вкладка ползунок
кнопка включено отключено выбрано настройки уведомление уведомления поделиться отмена готово сообщение
сообщения непрочитанные заголовок список главный экран разблокировано заблокировано клавиатура скрыта
дополнительные параметры назад домой обзор синтез речи скорость яркость громкость двойное нажатие""".split()
EN_EXTRA = """telegram whatsapp viber youtube google chrome gmail android settings button wifi bluetooth
messenger tiktok instagram facebook ok okay""".split()

LANGS = [
    ("uk", "uk", 400000, r"^[а-щьюяєіїґ'-]+$", UK_EXTRA),
    ("ru", "ru", 300000, r"^[а-яё-]+$", RU_EXTRA),
    ("en", "en-us", 200000, r"^[a-z']+$", EN_EXTRA),
]

symbols = []
index = {}


def sym(c):
    if c not in index:
        index[c] = len(symbols)
        symbols.append(c)
    return index[c]


def write(lex, path):
    keys = sorted(lex, key=lambda w: w.encode("utf-8"))
    kb, vb, ko, vo = bytearray(), bytearray(), [0], [0]
    for w in keys:
        kb += w.encode("utf-8")
        ko.append(len(kb))
        vb += bytes(lex[w])
        vo.append(len(vb))
    with open(path, "wb") as f:
        f.write(b"HLX1")
        f.write(struct.pack("<iiii", len(keys), len(kb), len(vb), 1))
        f.write(struct.pack("<%di" % len(ko), *ko))
        f.write(struct.pack("<%di" % len(vo), *vo))
        f.write(kb)
        f.write(vb)
    log(path, len(keys), "слів", os.path.getsize(path), "байтів")


meta = {"backend": BACKEND, "counts": {}}
for lang, voice, n, pat, extra in LANGS:
    words = word_list(lang, n, pat, extra)
    log(lang, "слів:", len(words))
    phs = phonemize_all(words, voice, lang)
    lex = {}
    for w in words:
        ph = clean(phs.get(w, ""))
        if not ph:
            continue
        lex[w] = [sym(c) for c in ph]
    if len(symbols) > 250:
        raise SystemExit("забагато знаків: %d" % len(symbols))
    write(lex, os.path.join(OUT, "piper_%s.bin" % lang))
    meta["counts"][lang] = len(lex)
    for probe in (words[:5] + extra[:5]):
        log("приклад", lang, probe, "->", phs.get(probe))

meta["symbols"] = symbols
with open(os.path.join(OUT, "piper_lex.json"), "w", encoding="utf-8") as f:
    json.dump(meta, f, ensure_ascii=False, indent=1)
log("знаків:", len(symbols), "".join(symbols))
