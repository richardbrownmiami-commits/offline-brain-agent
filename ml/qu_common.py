"""Shared definitions for the question-understanding model. Kotlin mirrors these exactly
(app/src/main/java/com/cue/offlinebrain/ml/QuestionLabels.kt and QuestionTokenizer.kt)."""
import re

MAX_LEN = 24
BUCKETS = 8000          # token ids are 1..BUCKETS, 0 = padding
N_FEATURES = 3          # per token: known contact name, known app name, is a number

INTENTS = ["none", "followup", "notifications", "sms", "calls", "alarms", "reminders", "notes"]
SHOWS = ["default", "summary", "list", "read", "count", "who", "when", "latest", "first"]
CALLKINDS = ["none", "missed", "received", "dialed", "rejected"]
SMSGROUPS = ["none", "financial", "promotion", "otp", "contacts"]
TAGS = ["O", "B-SENDER", "I-SENDER", "B-APP", "I-APP", "B-WORD", "I-WORD", "B-TIME", "I-TIME"]

_TOKEN = re.compile(r"[^\W_]+", re.UNICODE)

def tokenize(text):
    return _TOKEN.findall(text.lower())

def fnv1a(token):
    h = 0x811C9DC5
    for b in token.encode("utf-8"):
        h ^= b
        h = (h * 0x01000193) & 0xFFFFFFFF
    return h

def token_id(token):
    return fnv1a(token) % BUCKETS + 1
