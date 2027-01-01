# Changelog

## 1.0.16 (branch automation-agent)

- Automation agent engine for data questions (calls, texts, notifications, notes, alarms, reminders). Fixed rules only, no AI chat model, no free-form SQL.
- Important / suggestion layer: answers get "⚠ Needs attention" and "💡 Suggestion" lines with the facts copied from your data: missed calls from a saved contact you haven't called back (3 in 2 hours comes first as 🚨), bills or payments due and "action required" texts (same word lists as the Needs attention page), money that left your bank account in the last 24 hours, a reminder or alarm in the next 3 hours, notes still open after 3 days. Nothing important = the plain answer only. English and Hinglish.
- Question counts: every data question is counted by its meaning ("missed calls today" = "aaj kitne miss call"). The ⓘ details show how many times you asked it.
- Usual questions: a question asked 10 times in 30 days becomes usual. When the app opens it greets you and answers the top 3 usual questions with fresh data (at most every 30 minutes, text only, no search session opened). Questions about a fixed date are counted but not auto-answered.
- Engine log: for each message, what it was understood as, rules or question model, how many items were found, which important/suggestion rules fired, the reply and how long it took. Newest 300 entries kept.
- Settings → Notifications → Questions about your data → Automation agent: on/off switch, Show question counts, Show engine log, Reset question counts (typed YES).
- Counts and log are stored encrypted with the phone's secure key. The Diagnostics self-test does not count or log.
- Phone-only behavior is UNTESTED.

## 1.0.15

- Microphone now uses the phone's built-in speech recognition (Google) instead of Vosk, because Vosk crashed the app on the user's phone. Language is set to English (India). Vosk is no longer started by the mic or the Diagnostics microphone test.
- If the phone has no speech recognition service, the app shows a message and an "Open speech settings" button instead of crashing.
- Spoken answers are unchanged (Piper, Android voice as fallback).
- Phone-only behavior is UNTESTED.

## 1.0.14

- Hinglish questions: "aaj ke messages dikhao", "kal kisne call kiya", "papa ka missed call dikhao", "bank ka sms batao", "parso ke notification dikhao", "yaad rakhna …" and Hinglish greetings are turned into the English the fixed rules already understand. Family words find contacts ("papa" → Dad, "mummy" → Mom). Fixed word lists only, no AI.
- Varied answers: the same question asked again gets different words (the last two wordings are not repeated). The numbers, names and times never change.
- Reply language setting (Notifications → Questions about your data): Mix (default; Hinglish when you write Hinglish, sometimes otherwise), English only, or Hinglish only.
- Mood line: when a message sounds angry, sad, worried, in a hurry or happy, the answer starts with a matching short line ("Sorry about that…", "Tension mat lo…", "Jaldi se:"). Read from fixed words only.
- "Day before yesterday" now works in searches.
- Diagnostics self-test keeps the fixed English wording.

## 1.0.13

- Fix: offline voice input (Vosk) in the release APK. App shrinking was renaming parts of the JNA library Vosk needs, so the microphone could not start the speech engine. Those parts are now kept unchanged.
- Phone-only behavior is UNTESTED.

## 1.0.12

- Search answers now start with a plain sentence ("Yesterday you got 3 texts: 2 from banks or payments and 1 ad or offer."), then the newest 5 items.
- Filters used, "Search session started / New search", the question-model "Understood as" note and the help line moved behind a tap-to-open ⓘ button on each reply.
- Real totals: searches read up to 5,000 rows per kind (was 2,000) and ask the database for the true count when there are more.
- Empty answers explain why (notification access off, nothing saved yet, or when the newest saved item is from).
- "from bank" means bank/payment texts; a new "from <name>" replaces it. Switching to another data type drops the old person/app/group filters.
- "today" now means from midnight. Loan/card sales texts from banks count as ads. Missed and rejected calls show no call length. Blank numbers show "Unknown number"; sender codes like AD-HDFCBN-P show as HDFCBN.
- "What's on deck?" (and "what needs my attention?") lists open items from the Needs attention page.
- Phone-only behavior is UNTESTED.

## Round 8

- Fixed the Android CI workflow to use JDK 21 and the repository Gradle wrapper, and to retain APKs plus the release mapping file.
- Added explicit lifecycle and saved-state owners for the floating overlay, stable Compose state, non-modal window flags, and Diagnostics attach-error detail.
- Added a guarded five-second Android speech-start watchdog, Vosk fallback after non-recoverable failures, and a bundled small English Vosk model.
- Changed repository replies to versioned typed JSON and added status, notification-summary, notification-list, and document-summary cards in chat.
- Replaced strict notification phrases with local token scoring, added 50 natural-sentence fixtures and prior-topic follow-ups, mapped phone/Xiaomi categories, and added a 60-second listener-repair cooldown.
- Shared one application-scoped repository, split screens into screen-specific files, added feature-facing ViewModel adapters, removed unused dependencies and stale reports, and consolidated old research logs.
- The feature-specific ViewModels are currently thin adapters over the shared BrainViewModel; workflow/state extraction remains incomplete. Phone-only behavior has not been verified on-device.

## 1.0.5

- Current documentation identifies the project version and supported Android build baseline.
- Archived earlier round research under `docs/research/` and recorded the Round 8 Vosk model source and checksum.

Device-specific runtime behavior is not asserted here; consult actual device-test records before making compatibility claims.
