# -*- coding: utf-8 -*-
"""Голос Ніки 10, крок 3: російський словник. Вимова й наголос — espeak-ng (російська), потім знаки IPA
переводяться в ті, що знає українська модель (вона говоритиме російською з легким українським відтінком).
Запуск: python tools/lex_ru.py <meta.json> <тека виходу>"""
import os
import re
import sys
from collections import Counter

sys.path.insert(0, os.path.dirname(__file__))
from common import load_meta, log, norm_key  # noqa: E402

META, OUT = sys.argv[1], sys.argv[2]
os.makedirs(OUT, exist_ok=True)
charmap = load_meta(META)["charmap"]
WORD_RE = re.compile(r"^[а-яё-]+$")

from wordfreq import top_n_list  # noqa: E402
words = []
for w in top_n_list("ru", 300000):
    w = norm_key(w)
    if WORD_RE.match(w) and w not in words:
        words.append(w)
# Слова інтерфейсу телефона, яких може не бути в частотному списку.
for w in """переключатель отмечено флажок поле редактирования ссылка изображение окно вкладка ползунок
кнопка включено отключено выбрано настройки уведомление уведомления поделиться отмена готово сообщение
сообщения непрочитанные заголовок список главный экран разблокировано заблокировано клавиатура скрыта
дополнительные параметры назад домой обзор синтез речи скорость яркость громкость""".split():
    if w not in words:
        words.append(w)
log("слів:", len(words))

from phonemizer import phonemize  # noqa: E402
from phonemizer.separator import Separator  # noqa: E402

MULTI = [("tɕ", "t͡ʃʲ"), ("ts", "t͡s"), ("dʒ", "d͡ʒ"), ("ɕː", "ʃʲː"), ("ɕ", "ʃʲ")]
ONE = {"ə": "ɐ", "ɨ": "ɪ", "æ": "a", "ʉ": "u", "ɵ": "ɔ", "o": "ɔ", "ʂ": "ʃ", "ʐ": "ʒ", "ɣ": "ɦ", "ç": "x",
       "v": "ʋ", "ɑ": "a", "ʌ": "ɐ", "ˌ": "", "-": "", "ʔ": "", "ɹ": "r", "ɾ": "r", "ɒ": "ɔ"}
if "ɡ" not in charmap and "g" in charmap:
    ONE["ɡ"] = "g"


def convert(ph):
    ph = re.sub(r"\([a-z]+\)", "", ph).strip()
    for a, b in MULTI:
        ph = ph.replace(a, b)
    out = []
    for c in ph:
        c = ONE.get(c, c)
        out.append(c)
    return "".join(out)


missing = Counter()
n = 0
CH = 20000
with open(os.path.join(OUT, "lex_ru.tsv"), "w", encoding="utf-8") as f:
    for i in range(0, len(words), CH):
        part = words[i:i + CH]
        phs = phonemize(part, language="ru", backend="espeak", with_stress=True, njobs=4, strip=True,
                        separator=Separator(phone="", word=" ", syllable=""), preserve_punctuation=False)
        for w, ph in zip(part, phs):
            p2 = convert(ph)
            ids = []
            for c in p2:
                v = charmap.get(c)
                if v is None:
                    missing[c] += 1
                else:
                    ids.append(v)
            if ids:
                f.write(w + "\t" + ",".join(map(str, ids)) + "\n")
                n += 1
        log("оброблено", i + len(part), "приклад", part[0], "->", phs[0], "->", convert(phs[0]))
log("у словнику:", n, "незнайомі знаки:", missing.most_common(30))
