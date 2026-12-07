# Script handlers (QuickJS)

Scripts here are downloaded by the app while it runs and answer questions the built-in router
can't. No APK rebuild is needed: push a change here, then type `update scripts` in chat.

## How a question reaches a script

1. The router classifies the sentence as data, knowledge or chat (or an action, which scripts never take).
2. Handlers with `"mode": "first"` whose `match` fits the sentence answer **before** the built-in handler.
3. Handlers with `"mode": "fallback"` answer only when the built-in handler couldn't.
4. If you reply `that's a web question` (or data / knowledge / chat), or `use script <id>`, that exact
   sentence is saved as a route and re-answered. `forget that` removes it.
5. Each script answer ends with `Route: script <id> v<version>` when the Filter line setting is on.

## Chat commands

`scripts`, `scripts status`, `update scripts`, `rollback scripts`, `disable script <id>`,
`enable script <id>`, `scripts source <owner>/<repo>@<branch>`, `web search <query>`,
`that's a web question`, `use script <id>`, `forget that`.

The first `update scripts` also turns on a check on app open, at most every 6 hours.

## manifest.json

```json
{
  "id": "busiest_hour",            // a-z, 0-9, _
  "file": "busiest_hour.js",
  "version": 1,
  "sha256": "...",                 // sha256 of the file; run tools/update_manifest.py
  "description": "...",
  "mode": "first" | "fallback",
  "routes": ["data", "chat", "knowledge", "web", "any"],
  "priority": 0,                   // -100..100, higher first
  "match": {                       // every non-empty condition must hold; empty = only by "use script <id>"
    "allWords": [], "anyWords": [], "noneWords": [],   // words or phrases on word boundaries
    "forms": ["question", "command", "operator_led", "definition", "fragment"],
    "questionWords": ["who", "when", "what", "which", "how"],
    "operators": ["count", "latest", "first", "most", "least", "any", "unread", "all"],
    "concepts": ["notifications", "calls", "sms", "messages", "alarm", "voice", "listener", "errors"]
  },
  "network": false                 // true allows brain.fetch (https GET only)
}
```

The app refuses a whole update if the manifest is invalid or any file's sha256 differs, and keeps
the previous set for `rollback scripts`.

## Writing a script

Define `function answer(input)` and return a string, `{ text, filter }`, or `{ handled: false }`
to pass to the next handler.

`input`: `text`, `body` (normalised), `words`, `form`, `questionWord`, `route`, `personal`,
`operators`, `concepts`, `time` (`{from, to, label}` or null), `values`
(`[{dataset, column, value, matched}]` for linked app / sender / source values).

`brain` is the only access to the phone:

| Call | Result |
|------|--------|
| `brain.query({dataset, where, contains, time, from, to, order, limit, offset, read})` | `{rows, range}` |
| `brain.query({... , count: true})` / `brain.count({...})` | `{count}` / number |
| `brain.query({... , groupBy: "sender" \| "app" \| "source" \| "hour" \| "weekday" \| "date"})` | `{groups: [{value, count}]}` |
| `brain.time("last week")` | `{from, to, label}` or null, same parser as chat |
| `brain.now()`, `brain.ago(ms)` | epoch millis, "3h ago" |
| `brain.fetch(url)` | response text (https GET; only with `"network": true`) |
| `brain.log(msg)` | written to the run log |

Datasets: `events` (time, app, source, sender, data) and `app_activity` (time, activity, source,
status, detail). `where` takes equality or a list of values; `contains` searches text and sender.
SMS/call bodies come back hidden unless `read: true`; OTP digits are always hidden.

Limits: 3 s per run, 16 MB memory, 50 host calls, 200 rows per query. Scripts can't write data,
send messages, use files or reach Android.

## Before pushing

```
python3 scripts/tools/update_manifest.py   # refresh hashes, bump versions of changed files
node scripts/tools/test_scripts.js         # same check CI runs
```
