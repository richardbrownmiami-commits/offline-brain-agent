package com.cue.offlinebrain.events

data class ColumnSpec(
    val name: String,
    val aliasCategory: String? = null,
    val valueLinkable: Boolean = true,
    val isFts: Boolean = false,
    val isSender: Boolean = false,
    val isApp: Boolean = false,
    val isTime: Boolean = false
)

data class DatasetSpec(
    val name: String,
    val viewName: String,
    val columns: List<ColumnSpec>,
    val timeColumn: String = "time",
    val primaryTextColumn: String = "data",
    val defaultReturnColumn: String = "data",
    val ftsTable: String? = null,
    val keywords: Set<String> = emptySet()
) {
    val columnNames: Set<String> = columns.map { it.name }.toSet()
    val senderColumn: String? = columns.firstOrNull { it.isSender }?.name
    val appColumn: String? = columns.firstOrNull { it.isApp }?.name

    companion object {
        val EVENTS = DatasetSpec(
            name = "events",
            viewName = "events",
            columns = listOf(
                ColumnSpec(name = "time", isTime = true, valueLinkable = false),
                ColumnSpec(name = "app", aliasCategory = "app", isApp = true),
                ColumnSpec(name = "source", aliasCategory = "source"),
                ColumnSpec(name = "sender", isSender = true),
                ColumnSpec(name = "data", isFts = true, valueLinkable = false)
            ),
            timeColumn = "time",
            primaryTextColumn = "data",
            defaultReturnColumn = "data",
            ftsTable = "events_fts",
            keywords = setOf(
                "notification", "notifications", "text", "texts", "sms", "call", "calls",
                "missed", "message", "messages", "whatsapp", "telegram", "youtube", "chat"
            )
        )

        val APP_ACTIVITY = DatasetSpec(
            name = "app_activity",
            viewName = "app_activity",
            columns = listOf(
                ColumnSpec(name = "time", isTime = true, valueLinkable = false),
                ColumnSpec(name = "activity", aliasCategory = "activity"),
                ColumnSpec(name = "source", aliasCategory = "source"),
                ColumnSpec(name = "status", aliasCategory = "status"),
                ColumnSpec(name = "detail", isFts = true, valueLinkable = false)
            ),
            timeColumn = "time",
            primaryTextColumn = "detail",
            defaultReturnColumn = "detail",
            ftsTable = null,
            keywords = setOf(
                "listener", "disconnect", "disconnected", "connect", "connected", "alarm",
                "mic", "voice", "error", "errors", "fail", "failed", "gap", "gaps", "sync",
                "command", "activity"
            )
        )

        val ALL = listOf(EVENTS, APP_ACTIVITY)
    }
}
