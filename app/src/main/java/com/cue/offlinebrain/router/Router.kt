package com.cue.offlinebrain.router

import com.cue.offlinebrain.data.AliasMapEntity
import com.cue.offlinebrain.events.DatasetSpec
import com.cue.offlinebrain.events.LinkedValue
import com.cue.offlinebrain.events.TimeRange
import com.cue.offlinebrain.events.TimeRangeParser
import com.cue.offlinebrain.events.ValueLinker
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

enum class SentenceForm { EMPTY, QUESTION, COMMAND, OPERATOR_LED, DEFINITION, HOW_TO, FIRST_PERSON, FRAGMENT, STATEMENT }

enum class QueryOperator { COUNT, LATEST, FIRST, MOST, LEAST, ANY, UNREAD, ALL }

/** Everything the Router knows about one sentence. Built only from closed vocabularies and stored data. */
data class Evidence(
    val original: String,
    val body: String,
    val form: SentenceForm,
    val timeRange: TimeRange?,
    val concepts: List<Concept>,
    val linkedValues: List<Pair<String, LinkedValue>>,
    val operators: Set<QueryOperator>,
    val operation: Operation?,
    val questionWord: String?,
    val personalReference: Boolean,
    val topicSearch: Boolean,
    val missingArgs: List<String>
) {
    val senderValues: List<Pair<String, LinkedValue>> get() = linkedValues.filter { (ds, lv) ->
        !lv.isAlias && lv.column == (if (ds == DatasetSpec.EVENTS.name) "sender" else "activity")
    }
    val conceptTie: Boolean get() = concepts.isNotEmpty() || linkedValues.any { it.second.isAlias || it.second.column != "sender" }
    val valueTie: Boolean get() = senderValues.isNotEmpty()
    /** An app/source value or alias ("WhatsApp") without a dataset noun: weaker than a concept or sender. */
    val weakTie: Boolean get() = linkedValues.any { (_, lv) -> lv !in senderValues.map { it.second } }
    val addressesAssistant: Boolean get() = body.split(' ').any { it == "you" || it == "your" }
}

sealed class RouteDecision {
    /** Run an existing action/skill handler (device actions, alarms, notes, notification management…). */
    data class Action(val operationId: String, val evidence: Evidence) : RouteDecision()
    /** Query a dataset through the events engine. */
    data class Data(val dataset: String, val evidence: Evidence) : RouteDecision()
    /** A definition question with no tie to stored data. */
    data class Knowledge(val topic: String, val evidence: Evidence) : RouteDecision()
    /** A required argument or the dataset is missing; ask in chat text. */
    data class Ask(val question: String, val options: List<String>, val evidence: Evidence) : RouteDecision()
    /** Everything else: small talk, statements, existing rule-based skills. Never a data query. */
    data class Chat(val evidence: Evidence) : RouteDecision()
}

/**
 * Router front door. Decides from evidence only; it contains no per-feature trigger phrases.
 *  - first-person statement without an action verb -> Chat
 *  - command starting with a registered action verb -> Action (or Ask when its argument is missing)
 *  - a single concept word never routes to data; Data needs a data tie plus at least one more piece
 *    of evidence (time range, operator, personal reference, read verb or a stored sender value)
 *  - definition question with no data tie -> Knowledge
 */
object Router {
    private val LEAD_INS = listOf(
        "please ", "hey cue ", "cue ", "ok ", "okay ", "can you ", "could you ", "would you ", "will you ",
        "i want to ", "i wanna ", "i would like to ", "i'd like to ", "i need to ", "let me ", "help me "
    )
    private val QUESTION_STARTS = listOf(
        "who", "whom", "whose", "when", "which", "what", "what's", "whats", "why", "where", "how", "did", "do", "does",
        "is", "are", "was", "were", "has", "have", "had", "any", "anything", "anyone", "anybody", "can", "could", "should"
    )
    private val OPERATOR_STARTS = listOf("last time", "latest", "last", "first", "earliest", "most", "top", "busiest", "newest", "recent", "unread", "new")
    private val FIRST_PERSON_STARTS = setOf("i", "i'm", "im", "i've", "ive", "i'd", "i'll", "my", "we", "we're", "our", "mine", "me")
    private val PERSONAL = setOf("me", "my", "i", "i've", "mine", "myself", "i'm")
    /** First-person subject/object words; a possessive "my" alone is not evidence of a data question. */
    private val PERSONAL_SUBJECT = setOf("me", "i", "i've", "i'm", "myself")
    /** Objects after a read verb that make it a request for content, not data ("tell me a joke", "tell me about X"). */
    private val NON_DATA_OBJECTS = setOf("a", "an", "about", "how", "what", "why", "something", "story", "joke")
    private val COPULA_STARTS = setOf("is", "are", "was", "were", "am")
    private val COPULAS = setOf("is", "are", "was", "were", "am", "be", "been", "being", "isn't", "aren't", "wasn't", "weren't")
    /** Function words after which an action verb that is also a dataset noun ("text", "call") is a noun. */
    private val NOUN_FOLLOWERS = setOf("from", "log", "logs", "history", "list")
    private val HOW_TO_PATTERNS = listOf(
        Regex("^how\\s+(?:do|does|can|could|should|would|to)\\b.*"),
        Regex("^(?:should|shall|could|would)\\s+(?:i|we)\\b.*"),
        Regex("^can\\s+(?:i|we)\\s+(?!see\\b|view\\b|get\\b|have\\b|check\\b|read\\b|know\\b)\\S+.*")
    )

    private val DEFINITION_PATTERNS = listOf(
        Regex("^(?:what|who)\\s+(?:is|are|was|were)\\s+(?:a\\s+|an\\s+|the\\s+)?(.+)$"),
        Regex("^what(?:'s|s)\\s+(?:a\\s+|an\\s+|the\\s+)?(.+)$"),
        Regex("^what\\s+(?:does|do)\\s+(.+?)\\s+mean$"),
        Regex("^how\\s+(?:does|do|did|can)\\s+(.+?)\\s+work$"),
        Regex("^(?:define|explain)\\s+(?:what\\s+)?(?:a\\s+|an\\s+|the\\s+)?(.+?)(?:\\s+(?:is|are|means))?$"),
        Regex("^(?:meaning|definition)\\s+of\\s+(.+)$")
    )

    private val OPERATOR_PHRASES: List<Pair<Regex, QueryOperator>> = listOf(
        Regex("\\b(how many|how much|count|number of|total)\\b") to QueryOperator.COUNT,
        Regex("\\b(latest|last|most recent|newest|recent|recently)\\b") to QueryOperator.LATEST,
        Regex("\\b(first|earliest|oldest)\\b") to QueryOperator.FIRST,
        Regex("\\b(most|top|busiest|mostly)\\b") to QueryOperator.MOST,
        Regex("\\b(least|fewest)\\b") to QueryOperator.LEAST,
        Regex("\\b(any|anything|anyone|anybody|did i get|did i receive|were there|was there|is there|are there)\\b") to QueryOperator.ANY,
        Regex("\\b(unread|new|unseen)\\b") to QueryOperator.UNREAD,
        Regex("\\b(all|every|everything)\\b") to QueryOperator.ALL
    )

    fun normalize(text: String): String = text.lowercase(Locale.ROOT)
        .replace('’', '\'')
        .replace(Regex("[^\\p{L}\\p{N}'\\s:]"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()

    fun stripLeadIns(normalized: String): String {
        var body = normalized
        var changed = true
        while (changed) {
            changed = false
            for (lead in LEAD_INS) {
                if (body.startsWith(lead) && body.length > lead.length) {
                    body = body.removePrefix(lead).trim()
                    changed = true
                }
            }
        }
        return body
    }

    private fun startsWithWord(text: String, word: String): Boolean =
        text == word || text.startsWith("$word ")

    fun classifyForm(body: String, endsWithQuestionMark: Boolean = false, lexicon: ConceptLexicon = ConceptLexicon.default): SentenceForm {
        if (body.isBlank()) return SentenceForm.EMPTY
        val words = body.split(' ')
        val first = words.first()
        val second = words.getOrNull(1)
        if (first in FIRST_PERSON_STARTS) return if (endsWithQuestionMark) SentenceForm.QUESTION else SentenceForm.FIRST_PERSON
        if (DEFINITION_PATTERNS.any { it.matches(body) }) return SentenceForm.DEFINITION
        if (HOW_TO_PATTERNS.any { it.matches(body) }) return SentenceForm.HOW_TO
        if (OPERATOR_STARTS.any { startsWithWord(body, it) }) return SentenceForm.OPERATOR_LED
        if (QUESTION_STARTS.any { startsWithWord(body, it) }) return SentenceForm.QUESTION
        val op = OperationRegistry.forVerb(first)
        // "text from Rahul", "call log today": a verb that is also a dataset noun, followed by a noun cue.
        if (op != null && !(lexicon.isConceptWord(first) && second in NOUN_FOLLOWERS)) return SentenceForm.COMMAND
        // Noun phrase like "texts from Rahul this week" or "missed calls today": concept first, no copula.
        if (lexicon.isConceptWord(first) && words.none { it in COPULAS || it in PERSONAL }) return SentenceForm.FRAGMENT
        return SentenceForm.STATEMENT
    }

    /** The definition topic, or null when the "definition" carries operators, time or personal words. */
    private fun definitionTopic(body: String, hasTime: Boolean, operators: Set<QueryOperator>): String? {
        if (hasTime) return null
        val topic = DEFINITION_PATTERNS.firstNotNullOfOrNull { it.matchEntire(body)?.groupValues?.getOrNull(1) }?.trim() ?: return null
        val words = topic.split(' ')
        if (words.any { it in PERSONAL }) return null
        if (operators.any { it != QueryOperator.ALL }) return null
        return topic.trimEnd('?', '.', '!')
    }

    fun collectEvidence(
        text: String,
        now: ZonedDateTime = ZonedDateTime.now(ZoneId.systemDefault()),
        weekStart: String = "Monday",
        values: Map<String, Map<String, List<String>>> = emptyMap(),
        aliases: List<AliasMapEntity> = emptyList(),
        lexicon: ConceptLexicon = ConceptLexicon.default
    ): Evidence {
        val normalized = normalize(text)
        val body = stripLeadIns(normalized)
        var form = classifyForm(body, text.trim().endsWith("?"), lexicon)
        val time = if (body.isBlank()) null else TimeRangeParser.parse(body, now, weekStart)
        val timeRange = time?.range
        val cleaned = normalize(time?.cleanedText ?: body)
        val words = cleaned.split(' ').filter { it.isNotBlank() }

        val concepts = words.flatMap { lexicon.lookup(it) }
        val operators = OPERATOR_PHRASES.filter { (rx, _) -> rx.containsMatchIn(cleaned) }.map { it.second }.toSet()
        // Questions addressed to the assistant ("did you get my message") are not about the user's data.
        val addressesAssistant = words.any { it == "you" || it == "your" }
        val personal = !addressesAssistant &&
            (words.any { it in PERSONAL_SUBJECT } || Regex("\\b(did|have|has|do) i\\b").containsMatchIn(cleaned))
        val topicSearch = QueryOperator.ANY in operators && Regex("\\babout\\s+\\p{L}{3,}").containsMatchIn(cleaned)

        val linked = mutableListOf<Pair<String, LinkedValue>>()
        if (form != SentenceForm.FIRST_PERSON && form != SentenceForm.EMPTY) {
            // Concept words are evidence of a dataset, not stored values; drop them before value linking.
            val linkText = words.filterNot { lexicon.isConceptWord(it) }.joinToString(" ")
            for (spec in DatasetSpec.ALL) {
                val specValues = values[spec.name].orEmpty()
                if (specValues.isEmpty() && aliases.isEmpty()) continue
                ValueLinker.link(linkText, spec, specValues, aliases)
                    .filter { it.matchedText.length >= 3 }
                    .forEach { linked += spec.name to it }
            }
        }

        val first = body.substringBefore(' ')
        val operation = if (form == SentenceForm.COMMAND) OperationRegistry.forVerb(first) else null
        val rest = body.substringAfter(' ', "").trim()
        val missing = if (operation != null && operation.requiredArgs.isNotEmpty() && rest.isBlank()) operation.requiredArgs else emptyList()
        val qWord = QUESTION_STARTS.firstOrNull { startsWithWord(body, it) }
        if (form == SentenceForm.DEFINITION && definitionTopic(body, timeRange != null, operators) == null) form = SentenceForm.QUESTION

        return Evidence(
            original = text, body = body, form = form, timeRange = timeRange, concepts = concepts,
            linkedValues = linked, operators = operators, operation = operation, questionWord = qWord,
            personalReference = personal, topicSearch = topicSearch, missingArgs = missing
        )
    }

    fun decide(
        text: String,
        now: ZonedDateTime = ZonedDateTime.now(ZoneId.systemDefault()),
        weekStart: String = "Monday",
        values: Map<String, Map<String, List<String>>> = emptyMap(),
        aliases: List<AliasMapEntity> = emptyList(),
        lexicon: ConceptLexicon = ConceptLexicon.default
    ): RouteDecision = decide(collectEvidence(text, now, weekStart, values, aliases, lexicon))

    fun decide(e: Evidence): RouteDecision {
        when (e.form) {
            SentenceForm.EMPTY, SentenceForm.FIRST_PERSON, SentenceForm.STATEMENT, SentenceForm.HOW_TO -> return RouteDecision.Chat(e)
            else -> Unit
        }
        if (e.form == SentenceForm.FRAGMENT) {
            // A noun phrase needs a concrete filter (time range or stored sender) to be a query.
            if (e.concepts.isNotEmpty() && (e.timeRange != null || e.valueTie)) {
                return chooseDataset(e)?.let { RouteDecision.Data(it, e) } ?: datasetQuestion(e)
            }
            return RouteDecision.Chat(e)
        }

        val op = e.operation
        if (e.form == SentenceForm.COMMAND && op != null && op.kind != OperationKind.DATA_READ) {
            if (e.missingArgs.isNotEmpty()) return RouteDecision.Ask(op.askText.ifBlank { "What should I ${op.verbs.first()}?" }, emptyList(), e)
            return RouteDecision.Action(op.id, e)
        }

        val words = e.body.split(' ')
        val readObject = words.drop(1).firstOrNull { it != "me" && it != "us" }
        val readVerb = e.form == SentenceForm.COMMAND && op?.kind == OperationKind.DATA_READ && readObject !in NON_DATA_OBJECTS
        // "tell me a joke about messages", "show me how to send a text": a read verb with a non-data object.
        if (e.form == SentenceForm.COMMAND && op?.kind == OperationKind.DATA_READ && !readVerb) return RouteDecision.Chat(e)
        // A question addressed to the assistant ("did you get my message") is conversation, not a data query.
        if (e.addressesAssistant && !readVerb) return RouteDecision.Chat(e)
        val strongTie = e.concepts.isNotEmpty() || e.valueTie || e.topicSearch
        val secondEvidence = e.timeRange != null || e.operators.isNotEmpty() || readVerb ||
            e.topicSearch || e.form == SentenceForm.OPERATOR_LED || (e.personalReference && e.concepts.isNotEmpty())
        // "is Rahul coming today": a copula question needs a dataset noun, not just a stored name.
        val copulaLed = words.first() in COPULA_STARTS
        val dataTie = if (copulaLed) e.concepts.isNotEmpty() || e.topicSearch else strongTie

        if (e.form == SentenceForm.DEFINITION) {
            val topic = DEFINITION_PATTERNS.firstNotNullOfOrNull { it.matchEntire(e.body)?.groupValues?.getOrNull(1) }
                ?.trim()?.trimEnd('?', '.', '!').orEmpty()
            // "what is OTP?" carries a concept word only: that is a definition, not a data query.
            if (!e.valueTie || e.concepts.isEmpty()) return RouteDecision.Knowledge(topic, e)
        }

        val weakQuery = !copulaLed && e.weakTie && (e.timeRange != null || readVerb)
        if ((dataTie && secondEvidence) || weakQuery) {
            val dataset = chooseDataset(e) ?: return datasetQuestion(e)
            return RouteDecision.Data(dataset, e)
        }
        return RouteDecision.Chat(e)
    }

    private fun datasetQuestion(e: Evidence) = RouteDecision.Ask(
        "Do you mean:\n1. notifications, messages and calls\n2. the app's activity log\nReply 1 or 2.",
        listOf(DatasetSpec.EVENTS.name, DatasetSpec.APP_ACTIVITY.name), e
    )

    /** Picks the dataset with more evidence; null when both have equal, non-zero evidence. */
    fun chooseDataset(e: Evidence): String? {
        val score = mutableMapOf(DatasetSpec.EVENTS.name to 0, DatasetSpec.APP_ACTIVITY.name to 0)
        e.concepts.forEach { score[it.dataset] = (score[it.dataset] ?: 0) + 2 }
        e.linkedValues.forEach { (ds, _) -> score[ds] = (score[ds] ?: 0) + 1 }
        val events = score[DatasetSpec.EVENTS.name] ?: 0
        val activity = score[DatasetSpec.APP_ACTIVITY.name] ?: 0
        return when {
            events == 0 && activity == 0 -> DatasetSpec.EVENTS.name
            events > activity -> DatasetSpec.EVENTS.name
            activity > events -> DatasetSpec.APP_ACTIVITY.name
            else -> null
        }
    }
}
