"""Makes made-up training sentences for the question model. Every sentence is built from the templates below,
so nothing here comes from the user's real data."""
import json, random, re, sys
from qu_common import tokenize

R = random.Random(7)

FIRST = ["rahul", "amit", "priya", "neha", "rohit", "suresh", "anita", "vikram", "pooja", "arjun", "sanjay", "kavita",
         "ravi", "deepak", "meena", "john", "sarah", "david", "maria", "ali", "fatima", "karan", "sneha", "manoj",
         "imran", "lakshmi", "gopal", "nisha", "sunil", "rekha", "ajay", "divya", "farhan", "zoya", "harish", "geeta",
         "mohan", "asha", "tarun", "simran", "kiran", "bablu", "chintu", "pinky", "raju", "sonu", "monu", "tina"]
LAST = ["sharma", "kumar", "singh", "patel", "verma", "gupta", "khan", "das", "reddy", "nair", "joshi", "mehta", "iyer"]
RELATIONS = ["mom", "mum", "mummy", "dad", "papa", "brother", "sister", "bhai", "didi", "wife", "husband", "boss",
             "uncle", "aunty", "office", "landlord", "courier", "delivery boy", "sir", "madam", "nani", "dadi"]
APPS = ["whatsapp", "instagram", "gmail", "telegram", "facebook", "youtube", "paytm", "phonepe", "google pay", "amazon",
        "flipkart", "swiggy", "zomato", "truecaller", "snapchat", "linkedin", "jio", "airtel", "hdfc bank", "sbi yono",
        "messenger", "outlook", "teams", "zoom", "uber", "ola", "myntra", "meesho", "cred", "google", "system", "settings",
        "play store", "wa", "insta", "fb", "yt", "gpay"]
WORDS = ["otp", "delivery", "meeting", "salary", "order", "password", "parcel", "payment", "birthday", "rent", "doctor",
         "flight", "train", "ticket", "refund", "interview", "exam", "bill", "electricity", "recharge", "loan", "party",
         "milk", "medicine", "gas", "insurance", "cashback", "invoice", "school", "fees", "appointment", "pickup"]
TIMES = ["today", "yesterday", "this morning", "this evening", "tonight", "last night", "last 2 hours", "last 3 hours",
         "last hour", "past 5 hours", "last 30 minutes", "last 2 days", "last 3 days", "past week", "this week",
         "last week", "yesterday evening", "yesterday morning", "yesterday night", "this afternoon", "since morning",
         "an hour ago", "2 hours ago", "day before yesterday", "last 7 days", "in the last 10 minutes", "any time",
         "all time", "ever", "last 24 hours", "past 2 days", "on monday", "on sunday", "since yesterday", "till now"]
STARTERS = ["check", "show", "show me", "tell me", "check my", "show my", "tell me about", "check if", "show me all",
            "tell me my", "check for", "show me my", "check the", "show the"]
OPENERS_FU = ["", "", "", "and", "now", "ok", "okay", "also", "then", "only", "just", "what about", "and what about",
              "now show", "now only", "filter", "how about", "but"]

def name():
    p = R.random()
    if p < 0.55: return R.choice(FIRST)
    if p < 0.8: return R.choice(FIRST) + " " + R.choice(LAST)
    return R.choice(RELATIONS)

def maybe(s, p=0.5): return s if R.random() < p else ""

# Templates. Slots: {N} sender, {A} app, {T} time, {W} word. Labels: intent, show, call, sms.
NOTIF = [
    ("{S} notifications", "summary"), ("{S} notification from {N}", "default"), ("{S} {A} notifications", "default"),
    ("{S} notifications from {A}", "default"), ("{S} notifications {T}", "default"), ("{S} latest notification", "latest"),
    ("{S} last notification", "latest"), ("{S} what {N} sent on {A}", "read"), ("{S} what did {N} send me on {A}", "read"),
    ("{S} {A} message from {N}", "default"), ("{S} {A} messages", "default"), ("{S} messages on {A} {T}", "default"),
    ("{S} any {A} alerts {T}", "default"), ("{S} who messaged me on {A}", "who"), ("{S} who pinged me on {A} {T}", "who"),
    ("{S} how many notifications {T}", "count"), ("{S} how many {A} messages {T}", "count"),
    ("{S} did {N} message me on {A}", "default"), ("{S} has {N} replied on {A}", "default"),
    ("{S} what came on {A} {T}", "list"), ("{S} list notifications from {A}", "list"), ("{S} alerts about {W}", "default"),
    ("{S} notifications about {W} {T}", "default"), ("{S} when did {N} message on {A}", "when"),
    ("{S} first notification {T}", "first"), ("{S} read {A} notifications", "read"), ("{S} {N} {A} chat", "read"),
    ("{S} anything new on {A}", "latest"), ("{S} newest {A} alert", "latest"), ("{S} {A} pings from {N} {T}", "default"),
    ("{S} what did i get on {A} {T}", "list"), ("{S} unread {A} messages", "default"), ("{S} messages i got on {A}", "list"),
    ("{S} any message from {N} on {A}", "default"), ("{S} what notifications came {T}", "list"),
    ("{S} who sent the {W} notification", "who"), ("{S} {W} alert from {A}", "default"),
    ("{S} the last thing {N} sent me on {A}", "latest"), ("{S} last message from {N} on {A}", "latest"),
    ("{S} latest from {N} on {A}", "latest"), ("{S} any new {A} notifications", "latest"), ("{S} {A} notifications from {T}", "default"),
    ("{S} what {N} wrote on {A}", "read"), ("{S} did i get anything on {A} {T}", "default"), ("{S} who buzzed me on {A}", "who")]
SMS = [
    ("{S} sms", "summary"), ("{S} texts", "summary"), ("{S} sms from {N}", "default"), ("{S} text from {N} {T}", "default"),
    ("{S} latest sms", "latest"), ("{S} last text message", "latest"), ("{S} what {N} texted me", "read"),
    ("{S} read sms from {N}", "read"), ("{S} bank sms {T}", "default"), ("{S} bank messages", "default"),
    ("{S} otp sms", "default"), ("{S} my otp", "latest"), ("{S} latest otp", "latest"), ("{S} promotional sms", "default"),
    ("{S} offer messages {T}", "default"), ("{S} sms about {W}", "default"), ("{S} texts mentioning {W} {T}", "default"),
    ("{S} how many sms {T}", "count"), ("{S} how many texts from {N}", "count"), ("{S} who texted me {T}", "who"),
    ("{S} who sent me sms", "who"), ("{S} when did {N} text me", "when"), ("{S} debit messages", "default"),
    ("{S} salary credited sms", "default"), ("{S} transaction sms {T}", "default"), ("{S} inbox", "summary"),
    ("{S} text messages from contacts", "default"), ("{S} personal sms {T}", "default"), ("{S} verification code", "latest"),
    ("{S} did {N} send an sms", "default"), ("{S} message from {N} in sms", "default"), ("{S} first sms {T}", "first"),
    ("{S} full text of last sms", "read"), ("{S} my messages from {N} in inbox", "default"), ("{S} upi debit sms {T}", "default"),
    ("{S} spam sms", "default"), ("{S} sms with {W}", "default"), ("{S} {N} sms", "default"),
    ("{S} did {N} text me {T}", "default"), ("{S} did {N} text me", "default"), ("{S} salary sms", "default"), ("{S} salary messages {T}", "default"),
    ("{S} any bank messages {T}", "default"), ("{S} bank texts", "default"), ("{S} last text from {N}", "latest"),
    ("{S} any new sms", "latest"), ("{S} recent texts {T}", "list"), ("{S} what was the last otp", "latest"),
    ("{S} otp from {N}", "latest"), ("{S} credit card sms", "default"), ("{S} account debited messages", "default")]
CALLS = [
    ("{S} calls", "summary"), ("{S} call log", "summary"), ("{S} missed calls", "default"), ("{S} missed calls {T}", "default"),
    ("{S} calls from {N}", "default"), ("{S} did {N} call me", "default"), ("{S} did {N} call {T}", "default"),
    ("{S} who called me {T}", "who"), ("{S} who called", "who"), ("{S} who rang me {T}", "who"), ("{S} who phoned me", "who"),
    ("{S} last call", "latest"), ("{S} latest missed call", "latest"), ("{S} when did {N} call", "when"),
    ("{S} when did i call {N}", "when"), ("{S} calls i made {T}", "default"), ("{S} outgoing calls", "default"),
    ("{S} dialed calls to {N}", "default"), ("{S} received calls {T}", "default"), ("{S} incoming calls from {N}", "default"),
    ("{S} calls i answered", "default"), ("{S} rejected calls", "default"), ("{S} calls i declined {T}", "default"),
    ("{S} blocked calls", "default"), ("{S} how many calls {T}", "count"), ("{S} how many missed calls from {N}", "count"),
    ("{S} how many times {N} called", "count"), ("{S} first call {T}", "first"), ("{S} list calls {T}", "list"),
    ("{S} any missed call from {N}", "default"), ("{S} has {N} tried calling", "default"), ("{S} did anyone call {T}", "who"),
    ("{S} phone calls {T}", "default"), ("{S} unanswered calls", "default"), ("{S} who did i call {T}", "who"),
    ("{S} call history with {N}", "list"), ("{S} {N} calls", "default"), ("{S} calls i missed from {N} {T}", "default"),
    ("{S} long calls {T}", "list"), ("{S} whatsapp calls", "default"),
    ("{S} if {N} rang me {T}", "default"), ("{S} did {N} ring me", "default"), ("{S} has {N} rung {T}", "default"),
    ("{S} calls i missed {T}", "default"), ("{S} any calls i missed", "default"), ("{S} who tried to reach me {T}", "who"),
    ("{S} who tried calling me", "who"), ("{S} last call from {N}", "latest"), ("{S} last person who called", "who"),
    ("{S} did i miss any call {T}", "default"), ("{S} calls i picked up {T}", "default"), ("{S} calls i cut", "default")]
ALARMS = [("{S} alarms", "list"), ("{S} my alarms", "list"), ("{S} alarms set", "list"), ("{S} next alarm", "latest"),
          ("{S} alarm for tomorrow", "list"), ("{S} what alarms are on", "list"), ("{S} how many alarms", "count"),
          ("{S} alarms {T}", "list"), ("{S} wake up alarm", "list"), ("{S} when is my alarm", "when"), ("{S} upcoming alarms", "list")]
REMS = [("{S} reminders", "list"), ("{S} my reminders", "list"), ("{S} reminder about {W}", "default"),
        ("{S} what reminders do i have", "list"), ("{S} next reminder", "latest"), ("{S} reminders {T}", "list"),
        ("{S} how many reminders", "count"), ("{S} when is the {W} reminder", "when"), ("{S} upcoming reminders", "list"),
        ("{S} pending reminders", "list"), ("{S} things you have to remind me", "list")]
NOTES = [("{S} notes", "list"), ("{S} my notes", "list"), ("{S} note about {W}", "read"), ("{S} what did i save about {W}", "read"),
         ("{S} what do you remember about {W}", "read"), ("{S} memory about {W}", "read"), ("{S} notes {T}", "list"),
         ("{S} what i noted {T}", "list"), ("{S} latest note", "latest"), ("{S} how many notes", "count"),
         ("{S} my saved notes on {W}", "read"), ("{S} what did i tell you to remember", "list"), ("{S} my shopping list", "read"),
         ("{S} what is my {W} note", "read"),
         ("{S} what you remember about {W}", "read"), ("{S} what did i write about {W}", "read"), ("{S} my note on {W} {W}", "read")]
FOLLOW = [
    ("{F} from {N}", "default"), ("{F} only {N}", "default"), ("{F} {N}", "default"), ("{F} just the ones from {N}", "default"),
    ("{F} on {A}", "default"), ("{F} in {A}", "default"), ("{F} {A} only", "default"), ("{F} only {A}", "default"),
    ("{F} {T}", "default"), ("{F} what about {T}", "default"), ("{F} only {T}", "default"), ("{F} from {N} {T}", "default"),
    ("{F} from {N} on {A}", "default"), ("{F} read them", "read"), ("{F} show the full message", "read"),
    ("{F} open them", "read"), ("{F} what did they say", "read"), ("{F} what did {N} say", "read"),
    ("{F} how many", "count"), ("{F} count them", "count"), ("{F} who sent them", "who"), ("{F} who was it", "who"),
    ("{F} when was that", "when"), ("{F} what time", "when"), ("{F} the latest one", "latest"), ("{F} the newest", "latest"),
    ("{F} the oldest one", "first"), ("{F} list them", "list"), ("{F} list all", "list"), ("{F} about {W}", "default"),
    ("{F} anything about {W}", "default"), ("{F} with {W}", "default"), ("{F} ones mentioning {W}", "default"),
    ("{F} only missed", "default"), ("{F} the missed ones", "default"), ("{F} only bank", "default"), ("{F} just otp", "default"),
    ("{F} only the promotional ones", "default"), ("{F} the ones i answered", "default"), ("{F} the ones i rejected", "default"),
    ("{F} the ones i dialed", "default"), ("{F} from anyone", "default"), ("{F} any app", "default"), ("{F} give me a summary", "summary"),
    ("{F} what did {N} send", "read"), ("{F} did {N} reply", "default"), ("{F} same for {N}", "default"),
    ("{F} and {A}", "default"), ("{F} from {A} {T}", "default"), ("{F} only from contacts", "default")]
NONE = ["tell me a joke", "tell me a story", "tell me about yourself", "show me how to cook rice", "check the weather",
        "tell me something interesting", "show me how this works", "check this out", "tell me why the sky is blue",
        "show me a trick", "tell me about india", "check my math 25 times 4", "show me what you can do",
        "tell me the time", "tell me who is the prime minister", "show me a recipe for tea", "check spelling of necessary",
        "tell me how to make tea", "tell me a fun fact", "show me some motivation", "check google for cricket score",
        "tell me the meaning of life", "tell me about the history of rome", "show me how to tie a tie",
        "check if 17 is prime", "tell me what sms means", "tell me how to block calls", "show me how to send a text",
        "tell me what a notification is", "tell me how whatsapp works", "check how to reset my phone", "hello", "hi there",
        "how are you", "good morning", "thanks", "thank you so much", "what is your name", "who made you",
        "i will call you later", "i check my friend whatsapp message", "my mom sent me a whatsapp message", "i missed the bus today",
        "rahul called me a genius", "tell me about whatsapp", "show me how to use instagram", "check out this song", "i texted priya yesterday",
        "tell me how notes app works", "show me your memory", "tell me a bank joke", "check whatsapp message", "check my friend message", "my friend called me crazy", "i got a text from god lol",
        "what is the capital of france", "calculate 15 percent of 200", "set alarm for 6 am", "remind me to drink water",
        "search the web for best phones", "open youtube", "turn on flashlight", "increase volume", "play music",
        "translate hello to hindi", "write a poem", "what does otp mean", "how do i call someone on whatsapp",
        "tell me a riddle", "show me love", "check yourself", "tell me more about you", "can you help me", "i am bored",
        "tell me news", "who won the match", "tell me a quote", "show me the way", "tell me how far is the moon"]

LABEL_OF = {"notifications": NOTIF, "sms": SMS, "calls": CALLS, "alarms": ALARMS, "reminders": REMS, "notes": NOTES, "followup": FOLLOW}

CALL_KIND_WORDS = {"missed": "missed", "unanswered": "missed", "missed call": "missed", "i missed": "missed", "miss any": "missed", "picked up": "received", "i cut": "rejected", "received": "received",
                   "incoming": "received", "answered": "received", "dialed": "dialed", "dialled": "dialed",
                   "outgoing": "dialed", "i made": "dialed", "i call": "dialed", "did i call": "dialed",
                   "rejected": "rejected", "declined": "rejected", "blocked": "rejected"}
SMS_GROUP_WORDS = {"bank": "financial", "salary": "financial", "credit card": "financial", "debited": "financial", "debit": "financial", "salary credited": "financial", "transaction": "financial",
                   "upi": "financial", "otp": "otp", "verification code": "otp", "promotional": "promotion",
                   "offer": "promotion", "spam": "promotion", "contacts": "contacts", "personal": "contacts"}

def fill(template, intent):
    """Returns (tokens, tags)."""
    starter = R.choice(STARTERS) if intent != "followup" else ""
    if intent != "followup" and R.random() < 0.12: starter = ""
    fu = R.choice(OPENERS_FU) if intent == "followup" else ""
    parts = re.split(r"(\{[SFNATW]\})", template)
    tokens, tags = [], []
    for p in parts:
        if not p: continue
        if p == "{S}": seg, lab = starter, None
        elif p == "{F}": seg, lab = fu, None
        elif p == "{N}": seg, lab = name(), "SENDER"
        elif p == "{A}": seg, lab = R.choice(APPS), "APP"
        elif p == "{T}":
            seg, lab = R.choice(TIMES), "TIME"
            if R.random() < 0.2:
                pre = R.choice(["from", "since", "for"]); tokens.append(pre); tags.append("O")
        elif p == "{W}": seg, lab = R.choice(WORDS), "WORD"
        else: seg, lab = p, None
        toks = tokenize(seg)
        for k, t in enumerate(toks):
            tokens.append(t)
            tags.append("O" if lab is None else ("B-" if k == 0 else "I-") + lab)
    return tokens, tags

def labels_for(text, intent, show):
    call = "none"; sms = "none"
    padded = " " + text + " "
    if intent in ("calls", "followup"):
        for w, k in CALL_KIND_WORDS.items():
            if f" {w} " in padded: call = k
        if intent == "calls" and call == "none" and " i called " in padded: call = "dialed"
    if intent in ("sms", "followup"):
        for w, g in SMS_GROUP_WORDS.items():
            if f" {w} " in padded: sms = g
        if " promotional ones " in padded: sms = "promotion"
    return call, sms

def known_flags(tokens, tags):
    """Simulates the app's lookup of saved contact and app names: most real names are known, some are not."""
    feats = []
    name_known = R.random() < 0.8
    app_known = R.random() < 0.9
    for t, g in zip(tokens, tags):
        is_name = g.endswith("SENDER") and name_known
        is_app = g.endswith("APP") and app_known
        if g == "O" and R.random() < 0.01: is_name = True     # a contact called "Office" etc.
        feats.append([1.0 if is_name else 0.0, 1.0 if is_app else 0.0, 1.0 if t.isdigit() else 0.0])
    return feats

def make(n):
    out = []
    kinds = ["notifications"] * 18 + ["sms"] * 16 + ["calls"] * 18 + ["alarms"] * 4 + ["reminders"] * 4 + ["notes"] * 5 + ["followup"] * 22 + ["none"] * 13
    for _ in range(n):
        intent = R.choice(kinds)
        if intent == "none":
            text = R.choice(NONE)
            if R.random() < 0.3: text = R.choice(["please ", "hey ", "ok ", ""]) + text
            tokens = tokenize(text); tags = ["O"] * len(tokens); show = "default"
            known = set(APPS) | set(FIRST) | set(RELATIONS)
            feats = [[1.0 if t in FIRST or t in RELATIONS else 0.0, 1.0 if t in APPS else 0.0, 1.0 if t.isdigit() else 0.0] for t in tokens]
            out.append({"tokens": tokens, "tags": tags, "feats": feats, "intent": "none", "show": "default", "call": "none", "sms": "none"})
            continue
        else:
            template, show = R.choice(LABEL_OF[intent])
            tokens, tags = fill(template, intent)
            if not tokens: continue
        text = " ".join(tokens)
        call, sms = labels_for(text, intent, show)
        out.append({"tokens": tokens, "tags": tags, "feats": known_flags(tokens, tags), "intent": intent,
                    "show": show, "call": call, "sms": sms})
    return out

if __name__ == "__main__":
    n = int(sys.argv[1]) if len(sys.argv) > 1 else 60000
    data = make(n)
    json.dump(data, open(sys.argv[2] if len(sys.argv) > 2 else "/tmp/qu_train.json", "w"))
    for d in data[:12]: print(d["intent"], d["show"], d["call"], d["sms"], list(zip(d["tokens"], d["tags"])))
