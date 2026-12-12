# -*- coding: utf-8 -*-
"""Голос Ніки 10, крок 5: зібрати частини словників у lex.bin (українська) і lex_ru.bin (російська).
Запуск: python tools/merge_lex.py <тека з частинами> <meta.json> <тека assets>"""
import glob
import json
import os
import struct
import sys

sys.path.insert(0, os.path.dirname(__file__))
from common import log  # noqa: E402

SRC, META, OUT = sys.argv[1], sys.argv[2], sys.argv[3]


def read(pattern):
    lex = {}
    for p in sorted(glob.glob(os.path.join(SRC, "**", pattern), recursive=True)):
        with open(p, encoding="utf-8") as f:
            for line in f:
                line = line.rstrip("\n")
                if "\t" not in line:
                    continue
                w, ids = line.split("\t", 1)
                if ids:
                    lex[w] = [int(x) for x in ids.split(",")]
        log("прочитано", p, "усього", len(lex))
    return lex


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


uk = read("lex_uk_*.tsv")
ru = read("lex_ru.tsv")
assert all(max(v) < 256 for v in list(uk.values())[:1000] + list(ru.values())[:1000])
write(uk, os.path.join(OUT, "lex.bin"))
write(ru, os.path.join(OUT, "lex_ru.bin"))
seen = set()
for p in glob.glob(os.path.join(SRC, "**", "seen_uk_*.txt"), recursive=True):
    seen.update(open(p, encoding="utf-8").read())
with open(META, encoding="utf-8") as f:
    meta = json.load(f)
meta["seen"] = "".join(sorted(seen))
meta["words"] = len(uk)
meta["wordsRu"] = len(ru)
with open(os.path.join(OUT, "meta.json"), "w", encoding="utf-8") as f:
    json.dump(meta, f, ensure_ascii=False, indent=1)
log("знаки української:", meta["seen"])
