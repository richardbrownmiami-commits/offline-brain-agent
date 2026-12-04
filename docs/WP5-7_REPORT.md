# WP5–WP7 report

Branch `feat/wp5-7-router-listener-tests`, PR #7 (base `feat/wp4-events-engine`).
CI (pull_request, all unit tests + debug/release/androidTest assemble): https://github.com/richardbrownmiami-commits/offline-brain-agent/actions/runs/47355125734 — BUILD SUCCESSFUL, 260 unit tests.

## Root cause per bug (line numbers at base commit 3c06b77)

| Bug | File:line | Root cause | Fix |
|---|---|---|---|
| Taught phrases fire inside other sentences | `data/SettingsStore.kt:22` | `query.contains(it.phrase)` substring match | Whole normalised sentence equality (`LearnedPhraseMatcher`) |
| Automation rules fire inside other sentences | `data/BrainRepository.kt:217` | `request.contains(it.triggerPhrase)` | Same whole-sentence matcher |
| "I hate WhatsApp" / "so many notifications" queried data | `data/BrainRepository.kt:752-760` | `shouldRouteNotification` returned true for any `notification` word or any category word + common verb | Deleted; Router needs sentence form + evidence (time, value link, operator, read verb) |
| "what is OTP?" answered from notifications | `data/BrainRepository.kt:224` | `contains("otp") && (what\|code)` branch | Deleted; definition form routes to Knowledge |
| Any question word went to Wikipedia | `data/BrainRepository.kt:293-294` | regex `what\|why\|how\|who\|...` → `publicSkills.wikipedia` | Wikipedia only for an explicit lookup ("who is X", "wiki X"); otherwise local FAQ then "I don't know" |
| Checks ran twice | `data/BrainRepository.kt:147-158` vs `190-195` | `handle()` and `handleLegacy()` both ran notification/volume/device-status checks | Single Router front door; `handleLegacy` is now a thin destination wrapper |
| Hard-coded activity triggers | `events/EventsQueryEngine.kt:159` | `contains("mic error") \|\| contains("listener")` feature phrases | Dataset chosen by Router from concept labels in `resources/router/concepts.json` |
| "top"/"most" inside words | `events/EventsQueryEngine.kt:252` | `lower.contains("top")` matched "stop", "laptop" | Closed operator vocabulary on word boundaries |
| Silent WhatsApp default | `events/EventsQueryEngine.kt:375` | `?: "WhatsApp"` when no app linked | Removed; no app means all apps, stated in Filter line |
| "Alice" asked "source (Voice) or sender (Alice)?" | `events/ValueLinker.kt` (findAllMatches / link) | Fuzzy neighbours (distance 2) competed with an exact value | Exact case-insensitive value wins before fuzzy matching |
| Listener default was On-demand | `notifications/NotificationListenerKeepAliveService.kt:75` | keep-alive flag defaulted false and doubled as mode | New `ListenerMode` setting, default Always connected; keep-alive is a separate optional switch |
| Displaying notifications marked them read | `data/BrainRepository.kt:559` | `markNotificationsRead` on every list | Fixed in WP1 (kept) |

## Accuracy (measured in CI run above)

- Generated questions vs reference SQL (real SQLite, v6 schema, real MIGRATION_5_6): **518/518 (100%)** — count by sender 154, rows 132, count by app 55, most by app 55, activity counts 66, latest by sender 56.
- Natural questions: **60/60** routed to the right dataset.
- Negative sentences with source/app/sender words: **0/100 false queries (0.0%)**, target ≤2%. (An earlier run had 2/100: "tell me a joke about messages", "show me how to send a text"; fixed by treating a read verb with a non-data object as chat.)
- Injection strings in questions and stored values: all values bound as parameters; tables intact after every query.
- 100k notifications, JVM SQLite: insert 2.2 s; queries 6–74 ms (busiest = GROUP BY slowest). Phone numbers will differ.

Caveat: tests use xerial sqlite-jdbc with the Room-exported schema rather than Room on Robolectric, and the v5 schema is reconstructed from the v6 export minus the tables MIGRATION_5_6 creates (no 5.json was ever exported).

## Unsupported question types

- Comparisons across periods ("more than last week?"), averages, per-day trends.
- Negation ("who didn't call"), multi-sender OR ("from Rahul or Priya").
- Content search uses LIKE over the events view, not FTS (FTS4 exists only for notifications); fine at 100k on JVM, unmeasured on phone.
- Contents of calls (only metadata), chat-app messages not shown as notifications.
- Clarification choices are remembered for the session; persisting dataset choices to the alias table is not done yet.

## UNTESTED (phone only)

- MIUI SMS/call-log runtime permissions and auto-start restrictions.
- Listener uptime in Always connected over hours/overnight; gap logging after MIUI kills the process.
- Battery: Always connected drain; fallback switching below 15% and back above it (mode is re-evaluated on app open and on listener events, not via a battery broadcast).
- On-demand idle unbind at 30 s and rebind on app open / on a question.
- VACUUM on a large encrypted DB; query latency at 100k rows on armeabi-v7a.

## Phone test steps

1. Install the debug APK from the CI artifact. Settings > About: commit ID matches PR head.
2. Notifications tab > Notification capture: confirm "Always connected" is selected. Send yourself a WhatsApp message with the app closed; reopen, check it was saved.
3. Switch to On-demand. Leave the app 60 s, then Settings > Diagnostics/ActivityLog: expect a disconnect row with uptime. Reopen: expect a connect row with the gap.
4. Turn on the battery-saver switch while Always connected: the effective mode shown becomes On-demand. Turn it off: back to Always connected. Repeat with the battery under 15% if possible.
5. Chat, one at a time: "I hate WhatsApp", "what is OTP?", "my sender name is Rahul" → no data answer. "how many notifications from YouTube today", "who messaged me most on WhatsApp last week", "when did <contact> last call", "give me all text from <contact> this week" (bodies shown), "last time the listener disconnected" → data answers with an exact range and a Filter line.
6. "more" after a long list pages; stops at 200.
7. "delete notifications from YouTube" → card with only Cancel (no delete button); type `yes` → asks for uppercase; type `YES` → deleted, `UNDO` within 10 s restores.
8. Teach a phrase "weather" → "weather"; "weather" triggers it, "what's the weather in Delhi" does not.
9. Grant SMS/Call log permissions (MIUI: also Settings > Apps > Permissions); Diagnostics shows counts and last sync.
