# -*- coding: utf-8 -*-
"""Голос Ніки 10, крок 1: голоси, таблиця знаків моделі (усі знаки IPA), самоперевірка.
Запуск: python tools/prep_base.py <тека>"""
import glob
import json
import os
import sys
import unicodedata

sys.path.insert(0, os.path.dirname(__file__))
from common import encoder, front, log, stressifier  # noqa: E402

OUT = sys.argv[1]
os.makedirs(os.path.join(OUT, "voices"), exist_ok=True)

# ---- голоси
import torch  # noqa: E402
from huggingface_hub import snapshot_download  # noqa: E402

FEMALE = {"Інна", "Анастасія", "Вероніка", "Влада", "Вікторія", "Гаська", "Катерина", "Людмила", "Марина", "Марися",
          "Марта", "Марічка", "Олена", "Поліна", "Слава", "Тетяна"}


def to_vec(obj):
    if isinstance(obj, dict):
        for v in obj.values():
            r = to_vec(v)
            if r is not None:
                return r
        return None
    if isinstance(obj, (list, tuple)):
        for v in obj:
            r = to_vec(v)
            if r is not None:
                return r
        return None
    if hasattr(obj, "detach"):
        return obj.detach().float().cpu().numpy().reshape(-1)
    return None


space = snapshot_download("patriotyk/styletts2-ukrainian", repo_type="space", allow_patterns=["voices/*"])
voices = []
for i, p in enumerate(sorted(glob.glob(os.path.join(space, "voices", "*.pt")))):
    name = unicodedata.normalize("NFC", os.path.splitext(os.path.basename(p))[0])
    try:
        obj = torch.load(p, map_location="cpu", weights_only=False)
    except TypeError:
        obj = torch.load(p, map_location="cpu")
    vec = to_vec(obj)
    if vec is None or vec.size != 256:
        log("пропущено", name)
        continue
    vid = "v%02d" % i
    vec.astype("<f4").tofile(os.path.join(OUT, "voices", vid + ".bin"))
    first = name.split()[0]
    kind = "child" if "хлопчик" in name else ("female" if first in FEMALE else "male")
    main = 1 if name == "Денис Денисенко" else (2 if name == "Олена Шверк" else 0)
    voices.append({"id": vid, "name": name, "kind": kind, "main": main})
voices.sort(key=lambda v: (0 if v["main"] else 1, v["main"], v["name"]))
with open(os.path.join(OUT, "voices", "voices.json"), "w", encoding="utf-8") as f:
    json.dump(voices, f, ensure_ascii=False, indent=1)
log("голосів:", len(voices))

# ---- таблиця знаків
E = encoder()
ea, eb = E("a"), E("b")
k = 0
while k < min(len(ea), len(eb)) and ea[k] == eb[k]:
    k += 1
PREFIX, SUFFIX = ea[:k], ea[k + 1:]
log("початок", PREFIX, "кінець", SUFFIX)
charmap = {}
cands = [chr(c) for c in range(32, 127)] + [chr(c) for c in range(0x00C0, 0x0250)] + \
        [chr(c) for c in range(0x0250, 0x0370)] + [chr(c) for c in range(0x0370, 0x0400)] + \
        list("…—«»“”‘’ʼ") + [chr(c) for c in range(0x1D00, 0x1DC0)] + [chr(c) for c in range(0x2070, 0x20A0)]
for c in cands:
    try:
        r = E(c)
    except Exception:  # noqa: BLE001
        continue
    if len(r) == len(PREFIX) + 1 + len(SUFFIX) and r[:len(PREFIX)] == PREFIX and r[len(PREFIX)] not in PREFIX:
        charmap[c] = r[len(PREFIX)]
# Знак «невідомий» часто один для всіх: прибрати такі збіги з тим самим номером, що й у «невідомого».
from collections import Counter  # noqa: E402
cnt = Counter(charmap.values())
unk = [v for v, n in cnt.items() if n > 20]
if unk:
    log("номер невідомого знака:", unk)
    charmap = {c: v for c, v in charmap.items() if v not in unk}
log("знаків у таблиці:", len(charmap), "".join(sorted(charmap)))

# ---- самоперевірка (справжні номери цілих речень)
from ipa_uk import ipa  # noqa: E402
st = stressifier()
SAMPLES = ["Кнопка, двічі торкніться, щоб активувати.", "Налаштування мережі та інтернету.", "У вас нові повідомлення!",
           "Привіт, як у тебе справи?", "Головний екран, сторінка один з трьох.", "Вимкнути звук."]
tests = []
for s in SAMPLES:
    ph = ipa(st(front(s)))
    tests.append({"text": s, "ipa": ph, "tokens": E(ph)})
    log("приклад:", s, "->", ph)
with open(os.path.join(OUT, "selftest.json"), "w", encoding="utf-8") as f:
    json.dump(tests, f, ensure_ascii=False, indent=1)
with open(os.path.join(OUT, "meta.json"), "w", encoding="utf-8") as f:
    json.dump({"prefix": PREFIX, "suffix": SUFFIX, "charmap": charmap}, f, ensure_ascii=False, indent=1)
log("ГОТОВО")
