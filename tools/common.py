# -*- coding: utf-8 -*-
"""Голос Ніки 10: спільне для всіх кроків підготовки на GitHub."""
import os
import re
import sys
import time
import unicodedata

T0 = time.time()


def log(*a):
    print("[%5.0fs]" % (time.time() - T0), *a, flush=True)


def norm_key(w):
    w = unicodedata.normalize("NFC", w).lower()
    return re.sub("[’ʼ`´]", "'", w)


def front(text):
    """Як у демо patriotyk: лапки геть, NFKC, тире -> дефіс, крапка в кінці."""
    t = text.strip().replace('"', "").replace("+", "́")
    t = unicodedata.normalize("NFKC", t)
    t = re.sub(r"[‐-―−]", "-", t)
    if t and t[-1] not in ".!?…":
        t += "."
    return t.replace(" - ", ": ")


_model = None


def model():
    global _model
    if _model is None:
        from styletts2_inference.models import StyleTTS2
        _model = StyleTTS2(hf_path="patriotyk/styletts2_ukrainian_multispeaker", device="cpu")
        _model.eval()
    return _model


def encoder():
    tok = model().tokenizer

    def E(s):
        r = tok.encode(s)
        if hasattr(r, "tolist"):
            r = r.tolist()
        out = []

        def flat(x):
            if isinstance(x, (list, tuple)):
                for y in x:
                    flat(y)
            else:
                out.append(int(x))

        flat(r)
        return out

    return E


def stressifier():
    from ukrainian_word_stress import Stressifier
    kw = {}
    try:
        from ukrainian_word_stress import StressSymbol
        kw["stress_symbol"] = StressSymbol.CombiningAcuteAccent
    except Exception:  # noqa: BLE001
        pass
    try:
        from ukrainian_word_stress import OnAmbiguity
        kw["on_ambiguity"] = OnAmbiguity.First
    except Exception:  # noqa: BLE001
        pass
    try:
        return Stressifier(**kw)
    except TypeError:
        return Stressifier()


def load_meta(path):
    import json
    with open(path, encoding="utf-8") as f:
        return json.load(f)
