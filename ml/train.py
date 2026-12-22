"""Trains the small question model and writes app/src/main/assets/question_model.tflite.
Run: python ml/generate_data.py 60000 /tmp/qu_train.json && python ml/train.py /tmp/qu_train.json
Pinned to TensorFlow 2.16 so the model matches the app's TensorFlow Lite 2.16 runtime."""
import json, os, sys
import numpy as np
import tensorflow as tf
from qu_common import *

tf.random.set_seed(7); np.random.seed(7)
HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, "..", "app", "src", "main", "assets", "question_model.tflite")

def encode(rows):
    n = len(rows)
    ids = np.zeros((n, MAX_LEN), np.int32); feats = np.zeros((n, MAX_LEN, N_FEATURES), np.float32)
    tags = np.zeros((n, MAX_LEN), np.int32); mask = np.zeros((n, MAX_LEN), np.float32)
    y = {k: np.zeros((n,), np.int32) for k in ("intent", "show", "call", "sms")}
    for i, r in enumerate(rows):
        toks = r["tokens"][:MAX_LEN]
        for j, t in enumerate(toks):
            ids[i, j] = token_id(t); feats[i, j] = r["feats"][j]; tags[i, j] = TAGS.index(r["tags"][j]); mask[i, j] = 1
        y["intent"][i] = INTENTS.index(r["intent"]); y["show"][i] = SHOWS.index(r["show"])
        y["call"][i] = CALLKINDS.index(r["call"]); y["sms"][i] = SMSGROUPS.index(r["sms"])
    return ids, feats, tags, mask, y

def build():
    ids = tf.keras.Input((MAX_LEN,), dtype=tf.int32, name="ids")
    feats = tf.keras.Input((MAX_LEN, N_FEATURES), dtype=tf.float32, name="feats")
    e = tf.keras.layers.Embedding(BUCKETS + 1, 48)(ids)
    x = tf.keras.layers.Concatenate()([e, feats * 4.0])
    x = tf.keras.layers.Conv1D(128, 3, padding="same", activation="relu")(x)
    x = tf.keras.layers.Conv1D(128, 3, padding="same", activation="relu")(x)
    x = tf.keras.layers.Conv1D(128, 5, padding="same", activation="relu")(x)
    pad = tf.keras.layers.Lambda(lambda t: tf.expand_dims(tf.cast(t > 0, tf.float32), -1))(ids)
    pooled = tf.keras.layers.GlobalMaxPooling1D()(x * pad)
    h = tf.keras.layers.Dense(128, activation="relu")(pooled)
    outs = {
        "intent": tf.keras.layers.Dense(len(INTENTS), activation="softmax", name="intent")(h),
        "show": tf.keras.layers.Dense(len(SHOWS), activation="softmax", name="show")(h),
        "call": tf.keras.layers.Dense(len(CALLKINDS), activation="softmax", name="call")(h),
        "sms": tf.keras.layers.Dense(len(SMSGROUPS), activation="softmax", name="sms")(h),
        "tags": tf.keras.layers.Dense(len(TAGS), activation="softmax", name="tags")(x),
    }
    return tf.keras.Model([ids, feats], outs)

def main(path):
    rows = json.load(open(path))
    split = int(len(rows) * 0.9)
    tr, va = encode(rows[:split]), encode(rows[split:])
    m = build()
    m.compile(tf.keras.optimizers.Adam(2e-3), loss={k: "sparse_categorical_crossentropy" for k in ("intent", "show", "call", "sms", "tags")},
              metrics={"intent": "accuracy", "show": "accuracy", "call": "accuracy", "sms": "accuracy"})
    def pack(d):
        ids, feats, tags, mask, y = d
        return [ids, feats], {**y, "tags": tags}, {"intent": np.ones(len(ids)), "show": np.ones(len(ids)), "call": np.ones(len(ids)), "sms": np.ones(len(ids)), "tags": mask}
    x, y, w = pack(tr); vx, vy, vw = pack(va)
    m.fit(x, y, sample_weight=w, validation_data=(vx, vy, vw), epochs=4, batch_size=128, verbose=2)

    m.save("/tmp/qu_model.keras")
    convert(m)

def convert(m):
    saved = "/tmp/qu_saved"
    m.export(saved)                                           # serving signature with inputs "ids" and "feats"
    conv = tf.lite.TFLiteConverter.from_saved_model(saved)
    conv.optimizations = [tf.lite.Optimize.DEFAULT]          # 8-bit weights: about 4x smaller
    conv.target_spec.supported_ops = [tf.lite.OpsSet.TFLITE_BUILTINS]
    blob = conv.convert()
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    open(OUT, "wb").write(blob)
    print("wrote", OUT, len(blob), "bytes")

if __name__ == "__main__":
    main(sys.argv[1] if len(sys.argv) > 1 else "/tmp/qu_train.json")
