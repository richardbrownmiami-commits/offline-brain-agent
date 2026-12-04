package com.cue.offlinebrain.router

enum class OperationKind { DATA_READ, DEVICE_ACTION, SKILL, NOTIFICATION_MANAGE }

/** An operation the assistant can perform, the verbs that start it and the arguments it needs. */
data class Operation(
    val id: String,
    val verbs: Set<String>,
    val kind: OperationKind,
    val requiredArgs: List<String> = emptyList(),
    val askText: String = ""
)

/** Closed registry of action verbs. Verbs only count when they start the (lead-in-stripped) sentence. */
object OperationRegistry {
    val operations: List<Operation> = listOf(
        Operation("read", setOf("show", "list", "give", "read", "display", "count", "tell", "check", "find", "get", "fetch", "see", "view"), OperationKind.DATA_READ),
        Operation("open_app", setOf("open", "launch", "start"), OperationKind.DEVICE_ACTION, listOf("app"), "Which app should I open?"),
        Operation("search", setOf("search", "look"), OperationKind.DEVICE_ACTION, listOf("query"), "What should I search for?"),
        Operation("call", setOf("call", "dial", "ring"), OperationKind.DEVICE_ACTION, listOf("contact"), "Who should I call?"),
        Operation("send", setOf("send", "text", "message", "whatsapp"), OperationKind.DEVICE_ACTION, listOf("target"), "What should I send, and to whom?"),
        Operation("play", setOf("play", "pause", "resume", "stop"), OperationKind.DEVICE_ACTION),
        Operation("screen", setOf("tap", "click", "press", "scroll", "type", "write", "go", "back", "home"), OperationKind.DEVICE_ACTION),
        Operation("device", setOf("turn", "enable", "disable", "mute", "unmute", "increase", "decrease", "raise", "lower", "set", "switch"), OperationKind.DEVICE_ACTION),
        Operation("alarm", setOf("remind", "wake", "schedule", "alarm"), OperationKind.SKILL),
        Operation("note", setOf("remember", "note", "save", "todo"), OperationKind.SKILL, listOf("text"), "What should I remember?"),
        Operation("convert", setOf("convert", "exchange"), OperationKind.SKILL),
        Operation("summarize", setOf("summarize", "summarise"), OperationKind.SKILL),
        Operation("notification_manage", setOf("mark", "delete", "clear", "reply", "dismiss", "remove", "erase"), OperationKind.NOTIFICATION_MANAGE)
    )

    private val byVerb: Map<String, Operation> = operations.flatMap { op -> op.verbs.map { it to op } }.toMap()

    fun forVerb(verb: String): Operation? = byVerb[verb]

    val readVerbs: Set<String> = operations.first { it.id == "read" }.verbs
}
