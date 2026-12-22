"""Runs the hand-written test questions through the .tflite file (the same file the phone uses) and prints a score."""
import os, sys, numpy as np, tensorflow as tf
from qu_common import *
HERE = os.path.dirname(os.path.abspath(__file__))
MODEL = os.path.join(HERE, "..", "app", "src", "main", "assets", "question_model.tflite")

def run(interp, text, names=(), apps=()):
    toks = tokenize(text)[:MAX_LEN]
    ids = np.zeros((1, MAX_LEN), np.int32); feats = np.zeros((1, MAX_LEN, N_FEATURES), np.float32)
    nameset = {w for n in names for w in tokenize(n)}; appset = {w for a in apps for w in tokenize(a)}
    for j, t in enumerate(toks):
        ids[0, j] = token_id(t); feats[0, j] = [t in nameset, t in appset, t.isdigit()]
    out = interp.get_signature_runner("serving_default")(ids=ids, feats=feats)
    return toks, out

def spans(toks, tags, kind):
    res, cur = [], []
    for t, g in zip(toks, tags):
        if g == "B-" + kind: 
            if cur: res.append(" ".join(cur))
            cur = [t]
        elif g == "I-" + kind and cur: cur.append(t)
        else:
            if cur: res.append(" ".join(cur)); cur = []
    if cur: res.append(" ".join(cur))
    return " ".join(res)

def main():
    interp = tf.lite.Interpreter(MODEL)
    print("signatures:", interp.get_signature_list())
    names = ["rahul", "mom", "priya", "amit", "dad", "boss", "neha sharma", "suresh kumar", "kiran", "papa"]
    apps = ["whatsapp", "instagram", "telegram", "gmail", "swiggy", "zomato", "amazon"]
    ok = tot = 0; fails = []
    for line in open(os.path.join(HERE, sys.argv[1] if len(sys.argv) > 1 else "eval_questions.tsv")):
        if line.startswith("#") or not line.strip(): continue
        c = (line.rstrip("\n").split("\t") + [""] * 9)[:9]
        text, intent, show, call, sms, sender, app, word, time = c
        toks, o = run(interp, text, names, apps)
        tags = [TAGS[i] for i in o["tags"][0].argmax(-1)[:len(toks)]]
        got = [INTENTS[o["intent"][0].argmax()], SHOWS[o["show"][0].argmax()], CALLKINDS[o["call"][0].argmax()], SMSGROUPS[o["sms"][0].argmax()],
               spans(toks, tags, "SENDER"), spans(toks, tags, "APP"), spans(toks, tags, "WORD"), spans(toks, tags, "TIME")]
        want = [intent, show, call, sms, sender, app, word, time]
        good = all(g == w for g, w in zip(got, want)) if intent != "none" else got[0] == "none"
        tot += 1; ok += good
        if not good: fails.append((text, [f"{w}->{g}" for g, w in zip(got, want) if g != w]))
    print(f"{ok}/{tot} fully correct")
    for f in fails: print("  WRONG:", f)

if __name__ == "__main__": main()
