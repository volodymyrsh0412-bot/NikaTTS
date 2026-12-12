# -*- coding: utf-8 -*-
"""Голос Ніки 10, крок 2 (вісім частин одночасно): український словник «слово -> номери знаків».
Запуск: python tools/lex_uk.py <номер частини> <усього частин> <meta.json> <тека виходу>"""
import glob
import os
import re
import sys
import time

sys.path.insert(0, os.path.dirname(__file__))
from common import T0, load_meta, log, norm_key, stressifier  # noqa: E402

PART, PARTS, META, OUT = int(sys.argv[1]), int(sys.argv[2]), sys.argv[3], sys.argv[4]
BUDGET = float(os.environ.get("BUDGET_MIN", "170")) * 60
os.makedirs(OUT, exist_ok=True)
meta = load_meta(META)
charmap = meta["charmap"]
WORD_RE = re.compile(r"^[а-щьюяєіїґ'-]+$")

words = {}
# 1) частотний список (найчастіші слова першими)
try:
    from wordfreq import top_n_list
    for i, w in enumerate(top_n_list("uk", 400000)):
        w = norm_key(w)
        if WORD_RE.match(w) and w not in words:
            words[w] = i
    log("частотних слів:", len(words))
except Exception as e:  # noqa: BLE001
    log("wordfreq:", e)
# 2) усі слова словника наголосів
try:
    import marisa_trie
    import ukrainian_word_stress as uws
    base = os.path.dirname(uws.__file__)
    for t in glob.glob(os.path.join(base, "**", "*.trie"), recursive=True):
        for cls in (marisa_trie.BytesTrie, marisa_trie.Trie):
            try:
                tr = cls()
                tr.load(t)
                n0 = len(words)
                for w in tr.keys():
                    w = norm_key(w.replace("́", ""))
                    if 1 <= len(w) <= 24 and WORD_RE.match(w) and w not in words:
                        words[w] = 10 ** 7 + len(w)
                log("словник", os.path.basename(t), cls.__name__, "+", len(words) - n0)
                break
            except Exception as e:  # noqa: BLE001
                log("не", cls.__name__, e)
except Exception as e:  # noqa: BLE001
    log("словник наголосів:", e)

order = sorted(words, key=lambda w: (words[w], w))
mine = order[PART::PARTS]
log("усього слів:", len(order), "у цій частині:", len(mine))

from ipa_uk import ipa  # noqa: E402
st = stressifier()
seen, missing = {}, {}
done = 0
BATCH = 1500
with open(os.path.join(OUT, "lex_uk_%d.tsv" % PART), "w", encoding="utf-8") as f:
    for i in range(0, len(mine), BATCH):
        if time.time() - T0 > BUDGET:
            log("ЧАС ВИЧЕРПАНО:", done, "з", len(mine))
            break
        part = mine[i:i + BATCH]
        try:
            res = st("\n".join(part)).split("\n")
            if len(res) != len(part):
                res = [st(w) for w in part]
        except Exception as e:  # noqa: BLE001
            log("наголоси, пачка", i, e)
            continue
        for w, s in zip(part, res):
            try:
                ph = ipa(s.strip())
            except Exception:  # noqa: BLE001
                continue
            ids = []
            for c in ph:
                v = charmap.get(c)
                if v is None:
                    missing[c] = missing.get(c, 0) + 1
                else:
                    seen[c] = seen.get(c, 0) + 1
                    ids.append(v)
            if ids:
                f.write(w + "\t" + ",".join(map(str, ids)) + "\n")
        done += len(part)
        if (i // BATCH) % 40 == 0:
            log("оброблено", done, "приклад", part[-1], "->", res[-1].strip(), "->", ipa(res[-1].strip()))
with open(os.path.join(OUT, "seen_uk_%d.txt" % PART), "w", encoding="utf-8") as f:
    f.write("".join(sorted(seen)))
log("готово слів:", done, "незнайомі знаки:", missing)
