package com.cue.offlinebrain.events

import com.cue.offlinebrain.data.AliasMapEntity
import com.cue.offlinebrain.data.BrainDao
import com.cue.offlinebrain.data.BrainDatabase
import com.cue.offlinebrain.data.BrainReply
import com.cue.offlinebrain.notifications.NotificationPrivacyFormatter
import com.cue.offlinebrain.router.ConceptLexicon
import com.cue.offlinebrain.router.Router
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class ReturnField { ROWS, TIME, SENDER, APP, COUNT, MOST_FREQUENT }

data class PlannedQuery(
    val spec: DatasetSpec,
    val returnField: ReturnField,
    val timeRange: TimeRange?,
    val linkedValues: List<LinkedValue>,
    val searchTerms: List<String>,
    val explicitRead: Boolean = false,
    val groupColumn: String? = null,
    val filterSummary: String = "",
    val sortAscending: Boolean = false
)

data class ClarificationOption(
    val id: Int,
    val dataset: String,
    val column: String,
    val canonicalValue: String,
    val label: String
)

data class PendingClarification(
    val originalQuery: String,
    val ambiguousWord: String,
    val options: List<ClarificationOption>,
    val datasetOverride: String? = null
)

data class PagingState(
    val query: PlannedQuery,
    val nextOffset: Int,
    val totalCount: Int
)

class EventsQueryEngine(
    private val dao: BrainDao,
    private val queryRunner: DatabaseQueryRunner,
    private val nowProvider: () -> ZonedDateTime = { ZonedDateTime.now(ZoneId.systemDefault()) }
) {
    constructor(db: BrainDatabase, nowProvider: () -> ZonedDateTime = { ZonedDateTime.now(ZoneId.systemDefault()) }) :
        this(db.dao(), RoomDatabaseQueryRunner(db), nowProvider)

    var pendingClarification: PendingClarification? = null
    var pendingPaging: PagingState? = null

    fun isQueryCandidate(text: String): Boolean {
        val trimmed = text.trim()
        val lower = trimmed.lowercase(Locale.ROOT)
        if (lower.isBlank()) return false

        // 1. First-person statements: reject from query engine
        if (lower.startsWith("i ") || lower.startsWith("my ") || lower.startsWith("i'm ") ||
            lower.startsWith("i've ") || lower.startsWith("i'd ") || lower.startsWith("i'll ") ||
            lower.startsWith("we ") || lower.startsWith("our ")
        ) {
            return false
        }

        // 2. Definition questions: "what is X", "what are X", "what does X mean", "how does X work"
        if (Regex("^what\\s+(?:is|are)\\s+.+\\??$").matches(lower)) return false
        if (Regex("^what\\s+does\\s+.+\\s+mean\\??$").matches(lower)) return false
        if (Regex("^how\\s+does\\s+.+\\s+work\\??$").matches(lower)) return false

        // 3. Small talk & system keywords
        if (lower in setOf("hi", "hello", "hey", "help", "who are you", "what can you do")) {
            return false
        }

        val hasQuestionCue = Regex("^(who|when|which|how many|how much|what|why|did|is there|are there|any|anything|anyone|last time)\\b").containsMatchIn(lower)
        val hasCommandCue = Regex("^(give|show|read|list|find|check|tell|display)\\b").containsMatchIn(lower)
        val hasOperator = Regex("\\b(most|top|busiest|latest|earliest|how many|last time|last)\\b").containsMatchIn(lower)
        val hasDomainKeyword = DatasetSpec.EVENTS.keywords.any { lower.contains(it) } ||
            DatasetSpec.APP_ACTIVITY.keywords.any { lower.contains(it) }

        return hasQuestionCue || hasCommandCue || (hasOperator && hasDomainKeyword)
    }

    suspend fun handle(
        input: String,
        showFilterLine: Boolean = true,
        weekStart: String = "Monday",
        datasetOverride: String? = null,
        force: Boolean = false
    ): BrainReply? = withContext(Dispatchers.IO) {
        val trimmed = input.trim()
        if (trimmed.isBlank()) return@withContext null

        // Check if resolving pending clarification
        val clar = pendingClarification
        if (clar != null) {
            val choice = resolveClarificationChoice(trimmed, clar)
            if (choice != null) {
                pendingClarification = null
                // Save user choice to alias_map
                dao.insertAliases(listOf(
                    AliasMapEntity(alias = clar.ambiguousWord, canonical = choice.canonicalValue, category = choice.column)
                ))
                // Re-run the query with this resolved alias
                return@withContext executeQuery(clar.originalQuery, showFilterLine, weekStart, clar.datasetOverride)
            } else if (trimmed.equals("cancel", ignoreCase = true) || trimmed.equals("no", ignoreCase = true)) {
                pendingClarification = null
                return@withContext BrainReply.Text("Clarification cancelled.")
            }
        }

        // Check if paging ("more")
        val paging = pendingPaging
        if (paging != null && (trimmed.equals("more", ignoreCase = true) || trimmed.equals("next", ignoreCase = true))) {
            return@withContext executePaging(paging, showFilterLine)
        }

        if (!force && !isQueryCandidate(trimmed)) return@withContext null

        executeQuery(trimmed, showFilterLine, weekStart, datasetOverride)
    }

    private fun resolveClarificationChoice(input: String, clar: PendingClarification): ClarificationOption? {
        val lower = input.lowercase(Locale.ROOT).trim()
        val num = lower.toIntOrNull()
        if (num != null && num in 1..clar.options.size) {
            return clar.options[num - 1]
        }
        return clar.options.firstOrNull {
            lower.contains(it.column.lowercase(Locale.ROOT)) ||
            lower.contains(it.canonicalValue.lowercase(Locale.ROOT)) ||
            lower.contains(it.dataset.lowercase(Locale.ROOT))
        }
    }

    private suspend fun executeQuery(
        input: String,
        showFilterLine: Boolean,
        weekStart: String,
        datasetOverride: String? = null
    ): BrainReply? {
        val now = nowProvider()
        val zone = now.zone

        // Step (a): TimeRangeParser
        val timeResult = TimeRangeParser.parse(input, now, weekStart)
        val cleanedText = timeResult.cleanedText
        val timeRange = timeResult.range

        // Choose dataset spec from dataset concept labels (JSON annotation file), never per-feature phrases.
        val lower = input.lowercase(Locale.ROOT)
        val spec = DatasetSpec.ALL.firstOrNull { it.name == datasetOverride } ?: run {
            val evidence = Router.collectEvidence(input, now, weekStart)
            val chosen = Router.chooseDataset(evidence)
            DatasetSpec.ALL.firstOrNull { it.name == chosen } ?: DatasetSpec.EVENTS
        }

        // Load aliases & event values for candidate linking
        val aliases = dao.allAliases()
        val columnValues = mutableMapOf<String, List<String>>()
        for (col in spec.columns) {
            if (col.valueLinkable) {
                columnValues[col.name] = dao.valuesForColumn(spec.name, col.name)
            }
        }

        // Ambiguity check before final linking:
        // A word fits two columns or values, or two datasets
        val words = cleanedText.split(Regex("\\s+")).filter { it.isNotBlank() }
        val hasDatasetKeyword = words.any { w ->
            val wl = w.lowercase(Locale.ROOT)
            wl in DatasetSpec.EVENTS.keywords || wl in DatasetSpec.APP_ACTIVITY.keywords
        }
        val targetDatasets = if (hasDatasetKeyword) listOf(spec) else listOf(DatasetSpec.EVENTS, DatasetSpec.APP_ACTIVITY)

        for (w in words) {
            val wLower = w.lowercase(Locale.ROOT).trimEnd('.', '?', '!', ',')
            if (ValueLinker.isStopword(wLower)) continue
            if (aliases.any { it.alias.equals(wLower, ignoreCase = true) }) continue

            val candidateMatches = mutableListOf<ClarificationOption>()
            for (ds in targetDatasets) {
                val dsVals = if (ds == spec) columnValues else {
                    val map = mutableMapOf<String, List<String>>()
                    for (col in ds.columns) {
                        if (col.valueLinkable) map[col.name] = dao.valuesForColumn(ds.name, col.name)
                    }
                    map
                }
                val matches = ValueLinker.findAllMatches(wLower, ds, dsVals, aliases)
                for (m in matches) {
                    candidateMatches.add(
                        ClarificationOption(
                            id = 0,
                            dataset = ds.name,
                            column = m.column,
                            canonicalValue = m.canonicalValue,
                            label = "${m.column} (${m.canonicalValue}) in ${ds.name}"
                        )
                    )
                }
            }

            val distinctMatches = candidateMatches.distinctBy { "${it.dataset}:${it.column}:${it.canonicalValue}" }
            if (distinctMatches.size > 1) {
                val numberedOptions = distinctMatches.mapIndexed { idx, opt -> opt.copy(id = idx + 1) }
                pendingClarification = PendingClarification(input, wLower, numberedOptions, datasetOverride)
                val optionsText = numberedOptions.joinToString("\n") { "${it.id}. ${it.label}" }
                return BrainReply.Text("I found more than one match for \"$wLower\":\n$optionsText\nReply with 1 or 2 (or the name).")
            }
        }
        // Step (b): Value Linking
        val linked = ValueLinker.link(cleanedText, spec, columnValues, aliases)
        // Step (c): Leftover non-stopwords
        val matchedWords = linked.map { it.matchedText.lowercase(Locale.ROOT) }.flatMap { it.split(" ") }.toSet()
        val leftoverTokens = words.filter { word ->
            val wLower = word.lowercase(Locale.ROOT).trimEnd('.', '?', '!', ',')
            wLower.length >= 3 && !ValueLinker.isStopword(wLower) && wLower !in matchedWords &&
            wLower !in OPERATOR_WORDS && !ConceptLexicon.default.isConceptWord(wLower)
        }.map { it.lowercase(Locale.ROOT).trimEnd('.', '?', '!', ',') }

        // Step (d): Determine return field & operators
        val explicitRead = lower.startsWith("give") || lower.startsWith("read") || lower.contains("give me all")
        val returnField: ReturnField
        var groupColumn: String? = null
        var sortAscending = false

        val hasMost = Regex("\\b(most|top|busiest)\\b").containsMatchIn(lower)
        when {
            lower.startsWith("who") && hasMost -> {
                returnField = ReturnField.MOST_FREQUENT
                groupColumn = spec.senderColumn ?: spec.columns.firstOrNull { it.valueLinkable }?.name
            }
            lower.startsWith("who") -> {
                returnField = ReturnField.SENDER
            }
            lower.startsWith("when") || lower.startsWith("last time") || lower.startsWith("what time") -> {
                returnField = ReturnField.TIME
            }
            lower.startsWith("which app") -> {
                returnField = ReturnField.APP
            }
            lower.startsWith("how many") || lower.startsWith("how much") || lower.startsWith("count") ||
                lower.startsWith("number of") || lower.startsWith("total") -> {
                returnField = ReturnField.COUNT
            }
            hasMost -> {
                returnField = ReturnField.MOST_FREQUENT
                groupColumn = when {
                    Regex("\\bwhich app\\b|\\bapps?\\b").containsMatchIn(lower) && spec.appColumn != null -> spec.appColumn
                    else -> spec.senderColumn ?: spec.columns.firstOrNull { it.valueLinkable }?.name
                }
            }
            lower.startsWith("first") || lower.startsWith("earliest") || lower.startsWith("oldest") -> {
                returnField = ReturnField.ROWS
                sortAscending = true
            }
            else -> {
                returnField = ReturnField.ROWS
            }
        }

        // Filter summary for filter line
        val filterParts = mutableListOf<String>()
        if (spec.name == "app_activity") filterParts.add("dataset = app_activity")
        for (lv in linked) {
            filterParts.add("${lv.column} = ${lv.canonicalValue}")
        }
        if (leftoverTokens.isNotEmpty()) {
            filterParts.add("data matches '${leftoverTokens.joinToString(" ")}'")
        }
        if (groupColumn != null) {
            filterParts.add("group by $groupColumn")
        }
        filterParts.add("time = ${timeRange?.label ?: "all saved history"}")
        val filterSummary = filterParts.joinToString(", ")

        val plannedQuery = PlannedQuery(
            spec = spec,
            returnField = returnField,
            timeRange = timeRange,
            linkedValues = linked,
            searchTerms = leftoverTokens,
            explicitRead = explicitRead,
            groupColumn = groupColumn,
            filterSummary = filterSummary,
            sortAscending = sortAscending
        )

        return executePlanned(plannedQuery, showFilterLine, offset = 0)
    }

    private suspend fun executePlanned(
        query: PlannedQuery,
        showFilterLine: Boolean,
        offset: Int
    ): BrainReply = withTimeout(3000) {
        val now = nowProvider()
        val zone = now.zone
        val spec = query.spec

        // Build SQL using whitelisted identifiers
        val args = mutableListOf<Any?>()
        val whereClauses = mutableListOf<String>()

        // 1. Time bounds
        if (query.timeRange != null) {
            whereClauses.add("${spec.timeColumn} >= ? AND ${spec.timeColumn} <= ?")
            args.add(query.timeRange.startMillis)
            args.add(query.timeRange.endMillis)
        }

        // 2. Linked values
        for (lv in query.linkedValues) {
            if (lv.column !in spec.columnNames) continue
            if (lv.column == "source" && lv.canonicalValue == "Messages/SMS") {
                whereClauses.add("(source = ? OR app = ?)")
                args.add("Messages/SMS")
                args.add("Messages")
            } else if (lv.column == "app") {
                whereClauses.add("(app = ? OR app LIKE ?)")
                args.add(lv.canonicalValue)
                args.add("%${lv.matchedText}%")
            } else {
                whereClauses.add("${lv.column} = ?")
                args.add(lv.canonicalValue)
            }
        }

        // 3. Search terms
        for (term in query.searchTerms) {
            val col = spec.primaryTextColumn
            whereClauses.add("($col LIKE ? OR ${spec.columns.firstOrNull { it.isSender }?.name ?: col} LIKE ?)")
            args.add("%$term%")
            args.add("%$term%")
        }

        val whereStr = if (whereClauses.isEmpty()) "" else "WHERE " + whereClauses.joinToString(" AND ")

        // Format result based on ReturnField
        when (query.returnField) {
            ReturnField.COUNT -> {
                val sql = "SELECT COUNT(*) FROM ${spec.viewName} $whereStr"
                var count = 0
                queryRunner.query(sql, args.toTypedArray()).use { cursor ->
                    if (cursor.moveToFirst()) count = cursor.getInt(0)
                }
                val sourceValue = query.linkedValues.firstOrNull { it.column == "source" }?.canonicalValue
                val entityName = when {
                    spec.name == "app_activity" -> "activity events"
                    sourceValue == "Messages/SMS" -> "texts"
                    sourceValue == "Calls" -> "calls"
                    else -> "notifications"
                }
                val rangeText = " (${query.timeRange?.label ?: "all saved history"})"
                val text = if (count == 0) "No $entityName found$rangeText." else "Found $count $entityName$rangeText."
                return@withTimeout formatWithFilter(text, query.filterSummary, showFilterLine)
            }

            ReturnField.MOST_FREQUENT -> {
                val grp = query.groupColumn ?: "sender"
                val sql = "SELECT $grp, COUNT(*) AS cnt FROM ${spec.viewName} $whereStr GROUP BY $grp ORDER BY cnt DESC LIMIT 1"
                var topVal: String? = null
                var count = 0
                queryRunner.query(sql, args.toTypedArray()).use { cursor ->
                    if (cursor.moveToFirst()) {
                        topVal = cursor.getString(0)
                        count = cursor.getInt(1)
                    }
                }
                val rangeText = " (${query.timeRange?.label ?: "all saved history"})"
                val text = if (topVal == null || count == 0) {
                    "No matching items found$rangeText."
                } else if (spec.name == DatasetSpec.EVENTS.name && grp == spec.senderColumn) {
                    val app = query.linkedValues.firstOrNull { it.column == "app" }?.let { lv ->
                        lv.canonicalValue.takeIf { '.' !in it } ?: lv.matchedText.replaceFirstChar { it.titlecase(Locale.ROOT) }
                    }
                    val onApp = if (app != null) " on $app" else ""
                    "$topVal messaged you most$onApp with $count messages$rangeText."
                } else {
                    "Most frequent $grp: $topVal with $count item${if (count == 1) "" else "s"}$rangeText."
                }
                return@withTimeout formatWithFilter(text, query.filterSummary, showFilterLine)
            }

            ReturnField.TIME -> {
                val order = if (query.sortAscending) "ASC" else "DESC"
                val sql = "SELECT ${spec.timeColumn}, ${spec.columns.getOrNull(1)?.name ?: "source"} FROM ${spec.viewName} $whereStr ORDER BY ${spec.timeColumn} $order LIMIT 1"
                var eventTime: Long? = null
                queryRunner.query(sql, args.toTypedArray()).use { cursor ->
                    if (cursor.moveToFirst()) eventTime = cursor.getLong(0)
                }
                val text = if (eventTime == null) {
                    "No matching events found (${query.timeRange?.label ?: "all saved history"})."
                } else {
                    val timeAgo = formatTimeAgo(eventTime!!, now.toInstant().toEpochMilli())
                    val exactTime = DateTimeFormatter.ofPattern("EEE, MMM d 'at' h:mm a", Locale.US).format(Instant.ofEpochMilli(eventTime!!).atZone(zone))
                    val subject = query.linkedValues.firstOrNull { it.column == "sender" }?.canonicalValue
                        ?: query.linkedValues.firstOrNull { it.column == "activity" }?.canonicalValue
                        ?: "Event"
                    "$subject last occurred $timeAgo ($exactTime)."
                }
                return@withTimeout formatWithFilter(text, query.filterSummary, showFilterLine)
            }

            ReturnField.SENDER -> {
                val sql = "SELECT ${spec.senderColumn ?: "sender"} FROM ${spec.viewName} $whereStr ORDER BY ${spec.timeColumn} DESC LIMIT 1"
                var sender: String? = null
                queryRunner.query(sql, args.toTypedArray()).use { cursor ->
                    if (cursor.moveToFirst()) sender = cursor.getString(0)
                }
                val text = if (sender == null) "No matching sender found." else "$sender (latest match, ${query.timeRange?.label ?: "all saved history"})."
                return@withTimeout formatWithFilter(text, query.filterSummary, showFilterLine)
            }

            ReturnField.APP -> {
                val sql = "SELECT ${spec.appColumn ?: "app"} FROM ${spec.viewName} $whereStr ORDER BY ${spec.timeColumn} DESC LIMIT 1"
                var app: String? = null
                queryRunner.query(sql, args.toTypedArray()).use { cursor ->
                    if (cursor.moveToFirst()) app = cursor.getString(0)
                }
                val text = if (app == null) "No matching app found." else "$app (latest match, ${query.timeRange?.label ?: "all saved history"})."
                return@withTimeout formatWithFilter(text, query.filterSummary, showFilterLine)
            }

            ReturnField.ROWS -> {
                // First get total count
                val countSql = "SELECT COUNT(*) FROM ${spec.viewName} $whereStr"
                var totalCount = 0
                queryRunner.query(countSql, args.toTypedArray()).use { cursor ->
                    if (cursor.moveToFirst()) totalCount = cursor.getInt(0)
                }

                if (totalCount == 0) {
                    val emptyText = "No events found (${query.timeRange?.label ?: "all saved history"})."
                    return@withTimeout formatWithFilter(emptyText, query.filterSummary, showFilterLine)
                }

                // Query page of 10 rows (capped at 200 total)
                val pageSize = minOf(10, MAX_RESULT_ROWS - offset).coerceAtLeast(0)
                val order = if (query.sortAscending) "ASC" else "DESC"
                val rowsSql = "SELECT * FROM ${spec.viewName} $whereStr ORDER BY ${spec.timeColumn} $order LIMIT ? OFFSET ?"
                val queryArgs = args.toMutableList().apply {
                    add(pageSize)
                    add(offset)
                }

                val items = mutableListOf<String>()
                queryRunner.query(rowsSql, queryArgs.toTypedArray()).use { cursor ->
                    val colTime = cursor.getColumnIndex("time")
                    val colApp = cursor.getColumnIndex("app")
                    val colSource = cursor.getColumnIndex("source")
                    val colSender = cursor.getColumnIndex("sender")
                    val colData = cursor.getColumnIndex("data")
                    val colActivity = cursor.getColumnIndex("activity")
                    val colStatus = cursor.getColumnIndex("status")
                    val colDetail = cursor.getColumnIndex("detail")

                    while (cursor.moveToNext()) {
                        val time = if (colTime >= 0) cursor.getLong(colTime) else 0L
                        val timeAgo = formatTimeAgo(time, now.toInstant().toEpochMilli())

                        if (spec.name == "events") {
                            val app = if (colApp >= 0) cursor.getString(colApp).orEmpty() else ""
                            val source = if (colSource >= 0) cursor.getString(colSource).orEmpty() else ""
                            val sender = if (colSender >= 0) cursor.getString(colSender).orEmpty() else ""
                            val rawData = if (colData >= 0) cursor.getString(colData).orEmpty() else ""

                            val body = if (query.explicitRead) {
                                NotificationPrivacyFormatter.maskOtpCodes(rawData)
                            } else if (source in setOf("Calls", "Messages/SMS")) {
                                "Message"
                            } else {
                                rawData.take(100)
                            }

                            val title = if (sender.isNotBlank()) sender else app
                            items.add("• $timeAgo · $app · $title: $body")
                        } else {
                            val act = if (colActivity >= 0) cursor.getString(colActivity).orEmpty() else ""
                            val src = if (colSource >= 0) cursor.getString(colSource).orEmpty() else ""
                            val stat = if (colStatus >= 0) cursor.getString(colStatus).orEmpty() else ""
                            val det = if (colDetail >= 0) cursor.getString(colDetail).orEmpty() else ""
                            items.add("• $timeAgo · $src · $act ($stat): ${det.take(100)}")
                        }
                    }
                }

                val sb = StringBuilder()
                sb.append("Found $totalCount item${if (totalCount == 1) "" else "s"}")
                sb.append(" (${query.timeRange?.label ?: "all saved history"})")
                sb.append(":\n")
                items.forEach { sb.append(it).append("\n") }

                val nextOffset = offset + items.size
                if (nextOffset < totalCount && nextOffset < MAX_RESULT_ROWS) {
                    sb.append("\nShowing $nextOffset of $totalCount. Reply 'more' for next items.")
                    pendingPaging = PagingState(query, nextOffset, totalCount)
                } else {
                    pendingPaging = null
                }

                return@withTimeout formatWithFilter(sb.toString().trimEnd(), query.filterSummary, showFilterLine)
            }
        }
    }

    private suspend fun executePaging(paging: PagingState, showFilterLine: Boolean): BrainReply {
        return executePlanned(paging.query, showFilterLine, paging.nextOffset)
    }

    private fun formatWithFilter(text: String, filterSummary: String, showFilterLine: Boolean): BrainReply.Text {
        return if (showFilterLine && filterSummary.isNotBlank()) {
            BrainReply.Text("$text\nFilter: $filterSummary")
        } else {
            BrainReply.Text(text)
        }
    }

    companion object {
        /** Hard cap on rows a single question can page through. */
        const val MAX_RESULT_ROWS = 200
        /** Closed operator / question vocabulary that never becomes a free-text search term. */
        val OPERATOR_WORDS = setOf(
            "how", "many", "much", "count", "number", "total", "latest", "last", "recent", "recently", "newest",
            "first", "earliest", "oldest", "most", "top", "busiest", "least", "fewest", "any", "anything", "anyone",
            "anybody", "unread", "new", "unseen", "all", "every", "everything", "time", "times", "why", "where",
            "did", "you", "ever", "please", "tell", "display", "find", "check", "also", "just", "can", "could",
            "would", "will", "there", "been", "this", "that", "those", "these", "and", "or", "but", "not", "fetch",
            "get", "got", "today", "yesterday", "week", "month", "mine", "myself", "whom", "whose", "own"
        )
    }

    private fun formatTimeAgo(timeMillis: Long, nowMillis: Long): String {
        val diff = (nowMillis - timeMillis).coerceAtLeast(0)
        return when {
            diff < 60_000 -> "just now"
            diff < 3600_000 -> "${diff / 60_000}m ago"
            diff < 86400_000 -> "${diff / 3600_000}h ago"
            else -> "${diff / 86400_000}d ago"
        }
    }
}
