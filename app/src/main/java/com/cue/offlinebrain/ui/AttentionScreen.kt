package com.cue.offlinebrain.ui

import android.app.Application
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.cue.offlinebrain.OfflineBrainApplication
import com.cue.offlinebrain.attention.AttentionActions
import com.cue.offlinebrain.attention.AttentionKind
import com.cue.offlinebrain.attention.AttentionRules
import com.cue.offlinebrain.attention.AttentionScanner
import com.cue.offlinebrain.attention.AttentionStatus
import com.cue.offlinebrain.data.AttentionItemEntity
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Calendar
import java.util.Date

class AttentionViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as OfflineBrainApplication
    private val actions = AttentionActions(application)
    val items: StateFlow<List<AttentionItemEntity>> = app.database.attentionDao().observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    private val _now = MutableStateFlow(System.currentTimeMillis())
    val now: StateFlow<Long> = _now.asStateFlow()
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    init {
        // Re-check once a minute so "Later" items come back without reopening the page.
        viewModelScope.launch { while (true) { delay(60_000); _now.value = System.currentTimeMillis() } }
    }

    fun refresh() = viewModelScope.launch { AttentionScanner.run(app, postNotification = false); _now.value = System.currentTimeMillis() }
    fun approve(item: AttentionItemEntity) = viewModelScope.launch { actions.approve(item) }
    fun dismiss(item: AttentionItemEntity) = viewModelScope.launch { actions.dismiss(item) }
    fun done(item: AttentionItemEntity) = viewModelScope.launch { actions.done(item) }
    fun later(item: AttentionItemEntity) = viewModelScope.launch { actions.later(item); _message.value = "OK — I'll ask again in 1 hour." }
    fun reschedule(item: AttentionItemEntity, time: Long) = viewModelScope.launch {
        _message.value = actions.reschedule(item, time)
            ?: "New reminder set for ${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(time))}."
    }
    fun clearMessage() { _message.value = null }
}

private val Warn = Color(0xFFFFC46B)
private fun fmt(time: Long): String = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(time))
private fun fmtDay(time: Long): String = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(time))

/** Small card for the Home screen: how many things need you, and a button to open the page. */
@Composable
fun AttentionSummaryCard(onOpen: () -> Unit) {
    val vm: AttentionViewModel = viewModel()
    val items by vm.items.collectAsStateWithLifecycle()
    val now by vm.now.collectAsStateWithLifecycle()
    val open = items.count { AttentionRules.isVisible(it.status, it.promptAt, now) }
    FeatureCard("Needs attention") {
        Text(
            if (open == 0) "Nothing needs you right now. Bills, missed calls and reminders to confirm show up here."
            else if (open == 1) "1 thing needs your attention." else "$open things need your attention.",
            color = if (open == 0) SettingsMuted else Warn, fontSize = 13.sp
        )
        Button(onClick = onOpen, modifier = Modifier.fillMaxWidth()) { Text("Open Needs attention") }
    }
}

@Composable
fun AttentionScreen(onBack: () -> Unit) {
    val vm: AttentionViewModel = viewModel()
    val context = LocalContext.current
    val items by vm.items.collectAsStateWithLifecycle()
    val now by vm.now.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    var confirmTime by remember { mutableStateOf<Pair<AttentionItemEntity, Long>?>(null) }
    LaunchedEffect(Unit) { vm.refresh() }

    val pickNewTime: (AttentionItemEntity) -> Unit = { item ->
        val start = Calendar.getInstance().apply { timeInMillis = System.currentTimeMillis() + 60 * 60 * 1000L }
        DatePickerDialog(context, { _, year, month, day ->
            val chosen = Calendar.getInstance().apply { set(year, month, day) }
            TimePickerDialog(context, { _, hour, minute ->
                chosen.set(Calendar.HOUR_OF_DAY, hour); chosen.set(Calendar.MINUTE, minute)
                chosen.set(Calendar.SECOND, 0); chosen.set(Calendar.MILLISECOND, 0)
                confirmTime = item to chosen.timeInMillis
            }, start.get(Calendar.HOUR_OF_DAY), start.get(Calendar.MINUTE), android.text.format.DateFormat.is24HourFormat(context)).show()
        }, start.get(Calendar.YEAR), start.get(Calendar.MONTH), start.get(Calendar.DAY_OF_MONTH)).show()
    }

    val review = items.filter { it.status == AttentionStatus.REVIEW }
    val needs = items.filter { it.status != AttentionStatus.REVIEW && AttentionRules.isVisible(it.status, it.promptAt, now) }
    val later = items.filter { AttentionRules.isWaitingLater(it.status, it.promptAt, now) }
    val history = items.filter { it.status in AttentionStatus.CLOSED }.take(30)

    FeatureScaffold("Needs attention", onBack) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            message?.let {
                FeatureCard("Done") {
                    Text(it, fontSize = 13.sp)
                    TextButton(onClick = vm::clearMessage) { Text("OK") }
                }
            }
            if (review.isEmpty() && needs.isEmpty()) {
                FeatureCard("All clear") {
                    Text(
                        "Nothing needs you right now. I check new texts and notifications for bills and payments, ask about missed calls from saved contacts, and ask about reminders 2 hours after they ring. Everything stays on this phone.",
                        color = SettingsMuted, fontSize = 13.sp, lineHeight = 18.sp
                    )
                }
            }
            needs.forEach { item -> ItemCard(item) { AnswerButtons(item, vm, pickNewTime) } }
            if (review.isNotEmpty()) {
                Text("Check these — found in your texts and notifications", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                Text("Nothing is added until you tap Add. Ads and fake messages can mention bills too, so check the sender.", color = SettingsMuted, fontSize = 12.sp)
                review.forEach { item ->
                    ItemCard(item) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { vm.approve(item) }) { Text("Add") }
                            OutlinedButton(onClick = { vm.dismiss(item) }) { Text("Dismiss") }
                        }
                    }
                }
            }
            if (later.isNotEmpty()) {
                FeatureCard("Coming up") {
                    later.forEach { Text("• ${it.title} — I'll ask at ${fmt(it.promptAt)}", color = SettingsMuted, fontSize = 12.sp) }
                }
            }
            if (history.isNotEmpty()) {
                FeatureCard("History") {
                    history.forEach {
                        val word = when (it.status) {
                            AttentionStatus.DONE -> "Done"
                            AttentionStatus.RESCHEDULED -> "New time set"
                            else -> "Dismissed"
                        }
                        Text("• $word — ${it.title}${it.sender.takeIf(String::isNotBlank)?.let { s -> " ($s)" }.orEmpty()}", color = SettingsMuted, fontSize = 12.sp)
                    }
                }
            }
        }
    }

    confirmTime?.let { (item, time) ->
        AlertDialog(
            onDismissRequest = { confirmTime = null },
            title = { Text("Set a new reminder?") },
            text = { Text("\"${item.title}\" on ${fmt(time)}") },
            confirmButton = { TextButton(onClick = { vm.reschedule(item, time); confirmTime = null }) { Text("Set reminder") } },
            dismissButton = { TextButton(onClick = { confirmTime = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun AnswerButtons(item: AttentionItemEntity, vm: AttentionViewModel, pickNewTime: (AttentionItemEntity) -> Unit) {
    when (item.kind) {
        AttentionKind.REMINDER.name, AttentionKind.ALARM.name -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { vm.done(item) }) { Text("Done") }
            OutlinedButton(onClick = { pickNewTime(item) }) { Text("Not done") }
            OutlinedButton(onClick = { vm.later(item) }) { Text("Later") }
        }
        AttentionKind.MISSED_CALL.name -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { vm.done(item) }) { Text("Called back") }
            OutlinedButton(onClick = { vm.later(item) }) { Text("Later") }
            OutlinedButton(onClick = { vm.dismiss(item) }) { Text("Not needed") }
        }
        else -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { vm.done(item) }) { Text(if (item.kind == AttentionKind.BILL.name) "Paid / done" else "Done") }
            OutlinedButton(onClick = { vm.later(item) }) { Text("Later") }
            OutlinedButton(onClick = { vm.dismiss(item) }) { Text("Dismiss") }
        }
    }
}

@Composable
private fun ItemCard(item: AttentionItemEntity, buttons: @Composable () -> Unit) {
    val icon = when (item.kind) {
        AttentionKind.BILL.name -> "💳"
        AttentionKind.ACTION.name -> "⚠️"
        AttentionKind.MISSED_CALL.name -> "📞"
        AttentionKind.REMINDER.name -> "📌"
        else -> "⏰"
    }
    FeatureCard("$icon ${AttentionRules.question(item.kind, item.title, item.sender)}") {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            when (item.kind) {
                AttentionKind.BILL.name, AttentionKind.ACTION.name -> {
                    if (item.amount.isNotBlank()) Text("Amount: ${item.amount}", fontSize = 13.sp)
                    item.dueAt?.let { Text("Due: ${fmtDay(it)}", fontSize = 13.sp, color = Warn) }
                    if (item.preview.isNotBlank()) Text(item.preview, color = SettingsMuted, fontSize = 12.sp, lineHeight = 16.sp)
                    if (item.payUrl.isNotBlank()) Text("Link in message: ${item.payUrl}\nOpen links only if you trust the sender.", color = SettingsMuted, fontSize = 11.sp)
                    Text("${if (item.sourceType == "sms") "SMS" else "Notification"} · ${fmt(item.eventAt)}", color = SettingsMuted, fontSize = 11.sp)
                }
                AttentionKind.MISSED_CALL.name -> {
                    val times = if (item.repeatCount > 1) "${item.repeatCount} missed calls, last" else "Missed call"
                    Text("$times at ${fmt(item.eventAt)}", color = SettingsMuted, fontSize = 12.sp)
                }
                else -> {
                    Text("${item.preview} Time: ${fmt(item.eventAt)}", color = SettingsMuted, fontSize = 12.sp)
                }
            }
            buttons()
        }
    }
}
