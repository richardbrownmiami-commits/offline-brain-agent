package com.cue.offlinebrain.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.speech.SpeechRecognizer
import android.provider.Settings
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.core.graphics.drawable.toBitmap
import androidx.navigation.NavHostController
import com.cue.offlinebrain.data.AppSettings
import com.cue.offlinebrain.data.AutomationRuleEntity
import com.cue.offlinebrain.data.ClipboardEntryEntity
import com.cue.offlinebrain.data.MacroEntity
import com.cue.offlinebrain.data.MacroStepDraft
import com.cue.offlinebrain.data.MacroStepEditorModel
import com.cue.offlinebrain.data.MacroStepKind
import com.cue.offlinebrain.data.TypedMacroStep
import com.cue.offlinebrain.data.TypedMacroSteps
import com.cue.offlinebrain.data.PhraseChainParser
import com.cue.offlinebrain.data.NotificationEntity
import com.cue.offlinebrain.data.PinLockStore
import com.cue.offlinebrain.data.shouldStoreNotification
import com.cue.offlinebrain.diagnostics.CrashLog
import com.cue.offlinebrain.notifications.NotificationReplyRegistry
import com.cue.offlinebrain.notifications.NotificationAccessState
import com.cue.offlinebrain.notifications.NotificationCategory
import com.cue.offlinebrain.notifications.NotificationDecisionReason
import com.cue.offlinebrain.notifications.NotificationPipelineTelemetry
import com.cue.offlinebrain.notifications.NotificationTestCapture
import com.cue.offlinebrain.notifications.NotificationPrivacyFormatter
import com.cue.offlinebrain.notifications.PackageLabelResolver
import com.cue.offlinebrain.voice.VoiceSpeechOutput
import com.cue.offlinebrain.ui.BrainViewModel
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

@Composable
fun NotificationsScreen(feature: NotificationViewModel, settings: AppSettings, onBack: () -> Unit) {
    val vm = feature.coordinator
    val rows by vm.notificationHistory.collectAsStateWithLifecycle()
    val counts by vm.notificationCategoryCounts.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    var allowlist by rememberSaveable(settings.notificationAllowlist) { mutableStateOf(settings.notificationAllowlist) }
    var blocklist by rememberSaveable(settings.notificationBlocklist) { mutableStateOf(settings.notificationBlocklist) }
    var mutedPackages by rememberSaveable(settings.notificationMutedPackages) { mutableStateOf(settings.notificationMutedPackages) }
    var mutedCategories by rememberSaveable(settings.notificationMutedCategories) { mutableStateOf(settings.notificationMutedCategories) }
    var bannersEnabled by rememberSaveable(settings.notificationInAppAlertsEnabled) { mutableStateOf(settings.notificationInAppAlertsEnabled) }
    var speakNewEnabled by rememberSaveable(settings.notificationSpeakNewEnabled) { mutableStateOf(settings.notificationSpeakNewEnabled) }
    var chatAlertsEnabled by rememberSaveable(settings.notificationChatAlertsEnabled) { mutableStateOf(settings.notificationChatAlertsEnabled) }
    var replyTo by remember { mutableStateOf<NotificationEntity?>(null) }
    var replyText by remember { mutableStateOf("") }
    var showAllHistory by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var selectedCategory by rememberSaveable { mutableStateOf<String?>(null) }
    var categoryMenu by remember { mutableStateOf<String?>(null) }
    var clearTarget by remember { mutableStateOf<String?>(null) }
    var showClearReadConfirm by rememberSaveable { mutableStateOf(false) }
    var listenerEnabled by remember { mutableStateOf(NotificationAccessState.enabled(context)) }
    var listenerConnected by remember { mutableStateOf(NotificationAccessState.connected) }
    val pipelineState by NotificationPipelineTelemetry.snapshot.collectAsStateWithLifecycle()
    val binding by NotificationAccessState.binding.collectAsStateWithLifecycle()
    var testingCapture by remember { mutableStateOf(false) }
    var captureTestResult by remember { mutableStateOf<String?>(null) }
    var testingBinding by remember { mutableStateOf(false) }
    var bindingTestResult by remember { mutableStateOf<String?>(null) }
    val listenerState = context.getSharedPreferences("notification_capture_state", Context.MODE_PRIVATE)
    DisposableEffect(lifecycleOwner, context, settings.notificationLiveCaptureEnabled) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                listenerEnabled = NotificationAccessState.enabled(context)
                listenerConnected = NotificationAccessState.connected
                if (settings.notificationLiveCaptureEnabled && listenerEnabled) {
                    scope.launch {
                        NotificationAccessState.ensureConnected(context, "notifications-tab")
                        listenerConnected = NotificationAccessState.connected
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val packages = rows.map { it.packageName }.distinct().take(30)
    val filtered = rows.filter { row ->
        (showAllHistory || row.isUnread) &&
            (selectedCategory == null || row.category == selectedCategory) &&
            (query.isBlank() || listOf(row.title, row.text, row.packageName, row.groupName).any { it.contains(query, true) })
    }
    FeatureScaffold("Notifications", onBack) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            FeatureCard("Saved history · searchable any time") {
                Text("Search and filter the saved history below, even when live capture is off. Records stay on this phone in the encrypted database. Turning capture off keeps old history.", color = MutedText, fontSize = 13.sp, lineHeight = 18.sp)
            }
            FeatureCard("Live capture · separate from saved history") {
                Text("Android Notification Access lets the app read new notifications; this switch is your separate choice to save them. You can leave capture off and still search old records.", color = MutedText, fontSize = 13.sp, lineHeight = 18.sp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Live notification capture", fontWeight = FontWeight.Medium)
                        Text(if (settings.notificationLiveCaptureEnabled) "On · filtered notifications may be saved" else "Off · nothing new is saved", color = MutedText, fontSize = 12.sp)
                    }
                    Switch(settings.notificationLiveCaptureEnabled, { enabled ->
                        vm.setNotificationLiveCaptureEnabled(enabled)
                        if (enabled && !NotificationAccessState.enabled(context)) {
                            runCatching { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                                .onFailure { vm.setToast("Could not open Notification Access settings: ${it.message ?: it.javaClass.simpleName}") }
                        }
                    })
                }
                Text("Android access: ${if (!listenerEnabled) "off" else if (listenerConnected) "on and connected" else "on, but disconnected"}", color = if (listenerConnected) MaterialTheme.colorScheme.secondary else MutedText, fontSize = 13.sp)
                if (!listenerEnabled) OutlinedButton(onClick = {
                    runCatching { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                        .onFailure { vm.setToast("Could not open Notification Access settings: ${it.message ?: it.javaClass.simpleName}") }
                }, modifier = Modifier.fillMaxWidth()) { Text("Open Android Notification Access") }
                else if (!listenerConnected) OutlinedButton(onClick = {
                    val requested = NotificationAccessState.repair(context)
                    vm.setToast(if (requested) "Reconnection requested. MIUI may take a few seconds; check this page again." else "Reconnection could not be requested. Recheck Android Notification Access.")
                }, modifier = Modifier.fillMaxWidth().height(50.dp)) { Text("Fix listener connection") }
                Text("Last saved: ${listenerState.getLong("last_saved_at", 0L).takeIf { it > 0 }?.let { DateFormat.getDateTimeInstance().format(Date(it)) } ?: "nothing saved yet"}", color = MutedText, fontSize = 12.sp)
                if (listenerState.getLong("listener_check_at", 0L) > 0) {
                    Text("Background check: ${listenerState.getString("listener_check_result", "unknown")} · WorkManager may run later than planned.", color = MutedText, fontSize = 12.sp)
                }
                val captureMode = com.cue.offlinebrain.notifications.ListenerMode.parse(settings.notificationCaptureMode)
                Text("Notification capture", fontWeight = FontWeight.Medium)
                com.cue.offlinebrain.notifications.ListenerMode.entries.forEach { option ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        androidx.compose.material3.RadioButton(
                            selected = captureMode == option,
                            onClick = { vm.setNotificationCaptureMode(option, settings.listenerBatterySaver) }
                        )
                        Column(Modifier.weight(1f)) {
                            Text(option.label + if (option == com.cue.offlinebrain.notifications.ListenerMode.ALWAYS_CONNECTED) " (default)" else "")
                            Text(
                                if (option == com.cue.offlinebrain.notifications.ListenerMode.ALWAYS_CONNECTED) "Stays bound; never released for being idle."
                                else "Released after 30 s idle in the background; rebinds when you open Cue or ask a question.",
                                color = MutedText, fontSize = 12.sp
                            )
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Battery saver")
                        Text("Use On-demand now. Below ${com.cue.offlinebrain.notifications.ListenerModePolicy.LOW_BATTERY_PERCENT}% battery On-demand is used automatically.", color = MutedText, fontSize = 12.sp)
                    }
                    Switch(settings.listenerBatterySaver, { vm.setNotificationCaptureMode(captureMode, it) })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Visible keep-alive service", fontWeight = FontWeight.Medium)
                        Text(if (settings.notificationKeepAliveEnabled) "On · visible keep-alive and a six-hour health check are enabled." else "Off · optional. Helps Always connected survive on phones that kill background apps.", color = MutedText, fontSize = 12.sp, lineHeight = 17.sp)
                    }
                    Switch(settings.notificationKeepAliveEnabled, { vm.setNotificationKeepAliveEnabled(it) })
                }
                Text("On-demand saves new notifications only while the listener is connected. Notifications dismissed while it is unbound are not saved; only notifications still in the shade can be caught on reconnect. The keep-alive service shows a persistent Stop notification; its six-hour WorkManager check may run late and reports status only—it never repairs the listener automatically.", color = MutedText, fontSize = 12.sp, lineHeight = 17.sp)
                Text("On Redmi/MIUI, Android may still require Background autostart, No restrictions for battery use, or locking Cue in Recents. Cue cannot override those system rules.", color = MutedText, fontSize = 12.sp, lineHeight = 17.sp)
            }
            FeatureCard("Questions about your data") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Show Filter line")
                        Text("Adds one plain line saying which filters and exact time range were used.", color = MutedText, fontSize = 12.sp)
                    }
                    Switch(settings.showFilterLine, { vm.setShowFilterLine(it) })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Question model (offline)")
                        Text("A small model (about 0.6 MB) on the phone. It is used only when the fixed word rules don't understand a data question, and every answer it helps with starts with “🤖 Understood as …” so you can see what it picked. No internet, no chat AI.", color = MutedText, fontSize = 12.sp)
                    }
                    Switch(settings.useQuestionModel, { vm.setUseQuestionModel(it) })
                }
                Text("Reply language", fontWeight = FontWeight.Medium)
                Text("Answers use different words each time; the facts stay the same. Hinglish questions are always understood.", color = MutedText, fontSize = 12.sp)
                listOf("mix" to "Mix: English and Hinglish (Hinglish when you write Hinglish)", "english" to "English only", "hinglish" to "Hinglish only").forEach { (value, label) ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        androidx.compose.material3.RadioButton(selected = settings.replyLanguage == value, onClick = { vm.setReplyLanguage(value) })
                        Text(label)
                    }
                }
                Text("\"This week\" starts", fontWeight = FontWeight.Medium)
                listOf("Monday" to "Monday 00:00", "rolling" to "Rolling 7 days").forEach { (value, label) ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        androidx.compose.material3.RadioButton(selected = settings.weekStart == value, onClick = { vm.setWeekStart(value) })
                        Text(label)
                    }
                }
            }
            FeatureCard("Automation agent") {
                var showCounts by remember { mutableStateOf(false) }
                var showLog by remember { mutableStateOf(false) }
                var showReset by remember { mutableStateOf(false) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Answer my usual questions when I open the app")
                        Text("Every data question is counted by its meaning (\"missed calls today\" and \"aaj kitne miss call\" are the same). Once you ask one 10 times in 30 days, the app greets you and answers up to 3 of them by itself when it opens (at most every 30 minutes). Questions about a fixed date are not auto-answered.", color = MutedText, fontSize = 12.sp, lineHeight = 17.sp)
                    }
                    Switch(settings.habitAutoAnswer, { vm.setHabitAutoAnswer(it) })
                }
                Text("Answers also get \"⚠ Needs attention\" and \"💡 Suggestion\" lines from fixed rules: missed calls you didn't return, bills due, money that left your account, reminders coming up, old open notes.", color = MutedText, fontSize = 12.sp, lineHeight = 17.sp)
                OutlinedButton(onClick = { showCounts = true }, modifier = Modifier.fillMaxWidth()) { Text("Show question counts") }
                OutlinedButton(onClick = { showLog = true }, modifier = Modifier.fillMaxWidth()) { Text("Show engine log") }
                OutlinedButton(onClick = { showReset = true }, modifier = Modifier.fillMaxWidth()) { Text("Reset question counts") }
                if (showCounts) {
                    var lines by remember { mutableStateOf<List<String>?>(null) }
                    LaunchedEffect(Unit) { lines = vm.questionCountLines() }
                    AlertDialog(
                        onDismissRequest = { showCounts = false },
                        confirmButton = { TextButton(onClick = { showCounts = false }) { Text("Close") } },
                        title = { Text("Question counts") },
                        text = {
                            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                                val l = lines
                                when {
                                    l == null -> Text("Loading…")
                                    l.isEmpty() -> Text("No data questions counted yet.")
                                    else -> l.forEach { Text("• $it", fontSize = 13.sp, modifier = Modifier.padding(bottom = 6.dp)) }
                                }
                            }
                        }
                    )
                }
                if (showLog) {
                    var entries by remember { mutableStateOf<List<com.cue.offlinebrain.agent.EngineLogEntry>?>(null) }
                    LaunchedEffect(Unit) { entries = vm.engineLogEntries() }
                    AlertDialog(
                        onDismissRequest = { showLog = false },
                        confirmButton = { TextButton(onClick = { showLog = false }) { Text("Close") } },
                        title = { Text("Engine log (newest first)") },
                        text = {
                            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                                val list = entries
                                when {
                                    list == null -> Text("Loading…")
                                    list.isEmpty() -> Text("Nothing logged yet. Ask a question in Chat.")
                                    else -> list.take(60).forEach { e ->
                                        Text(DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(e.at)) + " · ${e.millis} ms", color = MutedText, fontSize = 11.sp)
                                        Text("You: ${e.question}", fontWeight = FontWeight.Medium, fontSize = 13.sp)
                                        Text("Understood as: ${e.understood}", fontSize = 12.sp)
                                        Text("How: ${e.source} · found ${e.found} · rules: ${e.rules}" + if (e.askedTimes > 0) " · asked ${e.askedTimes}× in 30 days" else "", fontSize = 12.sp, color = MutedText)
                                        Text("Reply: ${e.reply.take(220)}${if (e.reply.length > 220) "…" else ""}", fontSize = 12.sp, modifier = Modifier.padding(bottom = 10.dp))
                                    }
                                }
                            }
                        }
                    )
                }
                if (showReset) {
                    var typed by remember { mutableStateOf("") }
                    AlertDialog(
                        onDismissRequest = { showReset = false },
                        title = { Text("Reset question counts?") },
                        text = {
                            Column {
                                Text("All question counts go back to zero, so no question is \"usual\" any more. The engine log and your saved data are not touched. Type YES to confirm.")
                                OutlinedTextField(typed, { typed = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Type YES") })
                            }
                        },
                        confirmButton = { TextButton(enabled = typed == "YES", onClick = { vm.resetQuestionCounts(); showReset = false }) { Text("Reset") } },
                        dismissButton = { TextButton(onClick = { showReset = false }) { Text("Cancel") } }
                    )
                }
            }
            FeatureCard("In-app alerts") {
                Text("Successful captures can show a short in-app banner and a New item in Chat. Mute lists affect alerts only; matching notifications are still saved in local history. Calls and SMS previews hide their body; OTP digits are masked in speech unless you choose Read code.", color = MutedText, fontSize = 12.sp, lineHeight = 17.sp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text("In-app banner"); Text("Queued briefly; dismissible", color = MutedText, fontSize = 12.sp) }
                    Switch(bannersEnabled, { value -> bannersEnabled = value; vm.setNotificationAlertOptions(value, speakNewEnabled, chatAlertsEnabled) })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text("Speak new"); Text("Off by default · uses phone TTS settings", color = MutedText, fontSize = 12.sp) }
                    Switch(speakNewEnabled, { value -> speakNewEnabled = value; vm.setNotificationAlertOptions(bannersEnabled, value, chatAlertsEnabled) })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text("Show new items in Chat"); Text("Creates a local assistant card", color = MutedText, fontSize = 12.sp) }
                    Switch(chatAlertsEnabled, { value -> chatAlertsEnabled = value; vm.setNotificationAlertOptions(bannersEnabled, speakNewEnabled, value) })
                }
                OutlinedTextField(mutedPackages, { mutedPackages = it }, Modifier.fillMaxWidth(), label = { Text("Mute alert apps · package name per line") }, minLines = 2)
                OutlinedTextField(mutedCategories, { mutedCategories = it }, Modifier.fillMaxWidth(), label = { Text("Mute alert categories · one per line") }, minLines = 2)
                Text("Known categories: ${NotificationCategory.labels.joinToString(", ")}", color = MutedText, fontSize = 11.sp)
                Button(onClick = { vm.setNotificationAlertMutes(mutedPackages, mutedCategories) }, modifier = Modifier.fillMaxWidth()) { Text("Save alert mutes") }
            }
            FeatureCard("Why is nothing saved?") {
                Text("These counts start when the app process starts. They show callback decisions, not notification text.", color = MutedText, fontSize = 12.sp, lineHeight = 17.sp)
                Text("Received ${pipelineState.received} · Saved ${pipelineState.saved} · Removed ${pipelineState.removed} · Android access ${if (!listenerEnabled) "off" else if (listenerConnected) "connected" else "disconnected"} · Live capture ${if (settings.notificationLiveCaptureEnabled) "on" else "off"}", fontWeight = FontWeight.Medium, fontSize = 13.sp)
                val skipCounts = NotificationDecisionReason.values()
                    .filter { it != NotificationDecisionReason.SAVED }
                    .joinToString(" · ") { "${it.code} ${pipelineState.skippedByReason[it.code] ?: 0}" }
                Text("Skipped: $skipCounts", color = MutedText, fontSize = 11.sp, lineHeight = 16.sp)
                val savedAt = NotificationAccessState.lastSavedAt(context).takeIf { it > 0L }
                    ?.let { DateFormat.getDateTimeInstance().format(Date(it)) } ?: "nothing saved yet"
                Text("Last saved: $savedAt", color = MutedText, fontSize = 12.sp)
                val callbackAt = pipelineState.lastCallbackAt.takeIf { it > 0L }
                    ?.let { DateFormat.getDateTimeInstance().format(Date(it)) } ?: "not received in this process"
                Text("Last callback received: $callbackAt · logs include source, package, category, flags and reason; no message text", color = MutedText, fontSize = 11.sp, lineHeight = 16.sp)
                val connectedAt = NotificationAccessState.lastConnectedAt(context).takeIf { it > 0L }
                    ?.let { DateFormat.getDateTimeInstance().format(Date(it)) } ?: "not recorded"
                val disconnectedAt = NotificationAccessState.lastDisconnectedAt(context).takeIf { it > 0L }
                    ?.let { DateFormat.getDateTimeInstance().format(Date(it)) } ?: "not recorded"
                val unboundAt = NotificationAccessState.lastUnboundAt(context).takeIf { it > 0L }
                    ?.let { DateFormat.getDateTimeInstance().format(Date(it)) } ?: "not recorded"
                val idleSeconds = binding.secondsIdle(android.os.SystemClock.elapsedRealtime())
                Text("Binding ${binding.state} · idle ${idleSeconds}s · rebinds ${binding.rebindRequests} · connects ${binding.connectCount} · unbinds ${binding.unbindCount} · posts ${binding.notificationCount}", color = MutedText, fontSize = 11.sp, lineHeight = 16.sp)
                Text("Listener times · connected: $connectedAt · disconnected: $disconnectedAt · unbound: $unboundAt (${NotificationAccessState.lastUnbindReason(context)})", color = MutedText, fontSize = 11.sp, lineHeight = 16.sp)
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            testingBinding = true
                            bindingTestResult = NotificationAccessState.testUnbindRebind(context)
                            listenerConnected = NotificationAccessState.connected
                            testingBinding = false
                        }
                    },
                    enabled = listenerEnabled && !settings.notificationKeepAliveEnabled && !testingBinding,
                    modifier = Modifier.fillMaxWidth().height(50.dp)
                ) { Text(if (testingBinding) "Testing unbind/rebind…" else "Test unbind/rebind") }
                bindingTestResult?.let { Text(it, color = if (it.startsWith("PASS")) MaterialTheme.colorScheme.secondary else MutedText, fontSize = 12.sp, lineHeight = 17.sp) }
                if (pipelineState.recent.isNotEmpty()) {
                    Text("Last ${pipelineState.recent.size} decisions · app + reason only:", fontWeight = FontWeight.Medium, fontSize = 12.sp)
                    pipelineState.recent.forEach { decision ->
                        Text("${decision.packageName} · ${decision.reason}", color = MutedText, fontSize = 11.sp, lineHeight = 15.sp)
                    }
                } else Text("No notification callbacks have been processed since this app started.", color = MutedText, fontSize = 12.sp)
                OutlinedButton(onClick = {
                    if (!NotificationAccessState.enabled(context)) {
                        runCatching { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                            .onFailure { vm.setToast("Could not open Notification Access settings: ${it.message ?: it.javaClass.simpleName}") }
                    } else {
                        val requested = NotificationAccessState.repair(context)
                        vm.setToast(if (requested) "Listener repair requested. Wait a few seconds, then check this page again." else "Listener repair could not be requested. Recheck Android Notification Access.")
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text("Fix listener connection") }
                Text("Test capture posts a short app-owned notification, waits for the real listener and save decision, then removes the temporary test row. It requires Live capture to be on.", color = MutedText, fontSize = 12.sp, lineHeight = 17.sp)
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            testingCapture = true
                            captureTestResult = "Waiting up to 10 seconds for the listener…"
                            val result = NotificationTestCapture.postAndWait(context)
                            captureTestResult = when {
                                result.decision?.saved == true && result.error == null -> "PASS — the notification reached the real listener, was saved, and its temporary history row was removed."
                                result.decision?.saved == true -> "SAVED — the listener saved the test row, but cleanup needs attention: ${result.error}"
                                result.decision != null -> "SKIPPED — ${result.decision.reason.code}. See the counters above."
                                else -> "NOT VERIFIED — ${result.error ?: "no decision received"}"
                            }
                            testingCapture = false
                        }
                    },
                    enabled = settings.notificationLiveCaptureEnabled && !testingCapture,
                    modifier = Modifier.fillMaxWidth().height(50.dp)
                ) { Text(if (testingCapture) "Testing capture…" else "Test capture") }
                captureTestResult?.let { Text(it, color = if (it.startsWith("PASS")) MaterialTheme.colorScheme.secondary else MutedText, fontSize = 12.sp, lineHeight = 17.sp) }
            }
            FeatureCard("Choose which apps can be saved") {
                Text("Default: all apps are allowed unless blocked. Choosing Allow on the first app creates an allow-only list. Blocked apps always win.", color = MutedText, fontSize = 12.sp, lineHeight = 17.sp)
                if (packages.isEmpty()) Text("App choices appear here after notifications are saved.", color = MutedText, fontSize = 12.sp)
                packages.forEach { pkg ->
                    val blocked = blocklist.lines().any { it.trim().equals(pkg, true) }
                    val explicitlyAllowed = allowlist.lines().any { it.trim().equals(pkg, true) }
                    val appLabel = runCatching { context.packageManager.getApplicationLabel(context.packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
                    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Text("$appLabel  ·  $pkg", fontSize = 12.sp, color = MutedText)
                        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            OutlinedButton(onClick = {
                                blocklist = blocklist.lines().filter { it.trim().isNotBlank() && !it.trim().equals(pkg, true) }.joinToString("\n")
                                allowlist = (allowlist.lines().filter { it.trim().isNotBlank() } + pkg).distinct().joinToString("\n")
                                vm.setNotificationPolicy(allowlist, blocklist)
                            }) { Text(if (!blocked && (allowlist.isBlank() || explicitlyAllowed)) "✓ Allowed" else "Allow") }
                            OutlinedButton(onClick = {
                                blocklist = (blocklist.lines().filter { it.trim().isNotBlank() } + pkg).distinct().joinToString("\n")
                                allowlist = allowlist.lines().filter { it.trim().isNotBlank() && !it.trim().equals(pkg, true) }.joinToString("\n")
                                vm.setNotificationPolicy(allowlist, blocklist)
                            }) { Text(if (blocked) "✓ Blocked" else "Block") }
                            OutlinedButton(onClick = {
                                blocklist = blocklist.lines().filter { it.trim().isNotBlank() && !it.trim().equals(pkg, true) }.joinToString("\n")
                                allowlist = allowlist.lines().filter { it.trim().isNotBlank() && !it.trim().equals(pkg, true) }.joinToString("\n")
                                vm.setNotificationPolicy(allowlist, blocklist)
                            }) { Text("Default") }
                        }
                        Box {
                            TextButton(onClick = { categoryMenu = pkg }) { Text("Change category · ${settings.notificationCategoryOverrides.lines().firstOrNull { it.substringBefore('=').equals(pkg, true) }?.substringAfter('=') ?: rows.firstOrNull { it.packageName == pkg }?.category ?: "Other"}") }
                            DropdownMenu(expanded = categoryMenu == pkg, onDismissRequest = { categoryMenu = null }) {
                                NotificationCategory.labels.forEach { label ->
                                    DropdownMenuItem(text = { Text(label) }, onClick = { vm.setNotificationCategoryOverride(pkg, label); categoryMenu = null })
                                }
                            }
                        }
                    }
                }
                OutlinedTextField(allowlist, { allowlist = it }, Modifier.fillMaxWidth(), label = { Text("Allowlist · one package name per line") }, minLines = 2)
                OutlinedTextField(blocklist, { blocklist = it }, Modifier.fillMaxWidth(), label = { Text("Blocklist · one package name per line") }, minLines = 2)
                Button(onClick = { vm.setNotificationPolicy(allowlist, blocklist) }, modifier = Modifier.fillMaxWidth()) { Text("Save filters") }
                Text("Retention: ${if (settings.notificationRetentionDays == 0) "Keep forever (default)" else "${settings.notificationRetentionDays} days"}. Configured in Settings > Storage and retention.", color = MutedText, fontSize = 12.sp)
            }
            FeatureCard("Find saved notifications") {
                Text("Category totals cover all retained records. This list shows the newest 500 records. Calls show caller only; SMS previews show sender only; chat previews show sender and message text.", color = MutedText, fontSize = 12.sp, lineHeight = 17.sp)
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), label = { Text("Search app, sender, or text") }, singleLine = true)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = { showAllHistory = false; selectedCategory = null }) {
                        Text(if (!showAllHistory && selectedCategory == null) "✓ Unread" else "Unread")
                    }
                    OutlinedButton(onClick = { showAllHistory = true; selectedCategory = null }) {
                        Text(if (showAllHistory && selectedCategory == null) "✓ All" else "All")
                    }
                    NotificationCategory.labels.forEach { label ->
                        val count = counts.firstOrNull { it.category == label }?.count ?: 0
                        val isSelected = selectedCategory == label
                        OutlinedButton(onClick = {
                            selectedCategory = if (isSelected) null else label
                        }) {
                            Text("${if (isSelected) "✓ " else ""}$label · $count")
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = { vm.markAllNotificationsRead() }, modifier = Modifier.weight(1f)) {
                        Text("Mark all read", maxLines = 1)
                    }
                    if (selectedCategory != null) {
                        val cat = selectedCategory!!
                        OutlinedButton(onClick = { vm.markCategoryNotificationsRead(cat) }, modifier = Modifier.weight(1f)) {
                            Text("Mark read", maxLines = 1)
                        }
                        OutlinedButton(onClick = { vm.markCategoryNotificationsUnread(cat) }, modifier = Modifier.weight(1f)) {
                            Text("Mark unread", maxLines = 1)
                        }
                    } else {
                        OutlinedButton(onClick = { vm.markAllNotificationsUnread() }, modifier = Modifier.weight(1f)) {
                            Text("Mark all unread", maxLines = 1)
                        }
                    }
                    OutlinedButton(onClick = { showClearReadConfirm = true }, modifier = Modifier.weight(1f)) {
                        Text("Clear read", maxLines = 1)
                    }
                }
            }
            Text(if (settings.notificationLiveCaptureEnabled) "Recent saved notifications" else "Saved history · live capture is off", fontWeight = FontWeight.SemiBold)
            if (filtered.isEmpty()) Text("No saved notifications match. New items appear only when Live capture is on and Android Notification Access is connected.", color = MutedText)
            filtered.forEach { row ->
                val appLabel = remember(row.packageName) {
                    PackageLabelResolver.label(context, row.packageName)
                }
                val appIcon = remember(row.packageName) {
                    PackageLabelResolver.icon(context, row.packageName)?.toBitmap(48, 48)?.asImageBitmap()
                }
                NotificationItemCard(
                    row = row,
                    appLabel = appLabel,
                    appIcon = appIcon,
                    canReply = NotificationReplyRegistry.canReply(row.packageName, row.postedAt),
                    onOpen = {
                        runCatching { context.packageManager.getLaunchIntentForPackage(row.packageName) }
                            .onSuccess { launch ->
                                if (launch == null) vm.setToast("Android did not provide an Open app shortcut for $appLabel.")
                                else runCatching { context.startActivity(launch) }.onFailure { vm.setToast("Could not open $appLabel: ${it.message ?: it.javaClass.simpleName}") }
                            }
                            .onFailure { CrashLog.record("NOTIFICATIONS", "launch intent lookup failed for ${row.packageName}", it); vm.setToast("Could not find an Open app shortcut for $appLabel.") }
                    },
                    onReply = { replyTo = row; replyText = "" },
                    onReadAloud = { spokenText ->
                        scope.launch {
                            runCatching { VoiceSpeechOutput.speakOnce(context, spokenText, takeAudioFocus = true) }
                                .onFailure { CrashLog.record("NOTIFICATIONS", "read aloud action failed", it); vm.setToast("Could not read that notification aloud.") }
                        }
                    },
                    onCopy = { copiedText ->
                        runCatching {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                ?: throw IllegalStateException("Clipboard service unavailable")
                            clipboard.setPrimaryClip(ClipData.newPlainText("Notification", copiedText))
                        }.onSuccess { vm.setToast("Notification text copied.") }
                            .onFailure { CrashLog.record("NOTIFICATIONS", "notification copy action failed", it); vm.setToast("Could not copy that notification.") }
                    },
                    onMarkRead = { vm.markNotificationRead(row.id) },
                    onMarkUnread = { vm.markNotificationUnread(row.id) },
                    onMoveCategory = { label -> vm.setNotificationCategoryOverride(row.packageName, label) }
                )
            }
        }
    }
    replyTo?.let { row ->
        AlertDialog(
            onDismissRequest = { replyTo = null },
            title = { Text("Reply to ${row.title.ifBlank { row.packageName }}") },
            text = { OutlinedTextField(replyText, { replyText = it }, Modifier.fillMaxWidth(), label = { Text("Reply text") }, maxLines = 4) },
            confirmButton = { TextButton(onClick = {
                val sent = NotificationReplyRegistry.reply(context, row.packageName, row.postedAt, replyText)
                vm.setToast(if (sent) "Reply sent via the notification's active reply action." else "That notification's reply action expired or is unavailable.")
                replyTo = null
            }) { Text("Send reply") } },
            dismissButton = { TextButton(onClick = { replyTo = null }) { Text("Cancel") } }
        )
    }
    val undoState by vm.notificationDeleteUndo.collectAsStateWithLifecycle()
    if (undoState != null) {
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(12.dp).fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Notifications cleared. Undo available for 10s.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onPrimaryContainer)
                TextButton(onClick = { vm.undoNotificationDelete() }) {
                    Text("Undo", fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    if (showClearReadConfirm) {
        AlertDialog(
            onDismissRequest = { showClearReadConfirm = false },
            title = { Text("Clear read notifications?") },
            text = { Text("This will remove read notifications from view. You can undo this action within 10 seconds.") },
            confirmButton = {
                Button(onClick = {
                    showClearReadConfirm = false
                    vm.clearReadNotifications()
                }) { Text("Clear read") }
            },
            dismissButton = {
                TextButton(onClick = { showClearReadConfirm = false }) { Text("Cancel") }
            }
        )
    }

    clearTarget?.let { target ->
        val all = target == "__ALL__"
        AlertDialog(
            onDismissRequest = { clearTarget = null },
            title = { Text(if (all) "Clear all saved notifications?" else "Clear $target notifications?") },
            text = { Text(if (all) "This permanently deletes the saved notification history on this phone. It does not change Android's current notifications or the live-capture setting." else "This permanently deletes saved notifications in $target only. It does not change Android's current notifications.") },
            confirmButton = { TextButton(onClick = { if (all) vm.clearNotificationHistory() else vm.clearNotificationCategory(target); clearTarget = null }) { Text("Delete saved history") } },
            dismissButton = { TextButton(onClick = { clearTarget = null }) { Text("Cancel") } }
        )
    }
}


@Composable
private fun NotificationItemCard(
    row: NotificationEntity,
    appLabel: String,
    appIcon: androidx.compose.ui.graphics.ImageBitmap?,
    canReply: Boolean,
    onOpen: () -> Unit,
    onReply: () -> Unit,
    onReadAloud: (String) -> Unit,
    onCopy: (String) -> Unit,
    onMarkRead: () -> Unit,
    onMarkUnread: () -> Unit,
    onMoveCategory: (String) -> Unit
) {
    var showText by rememberSaveable(row.id) { mutableStateOf(false) }
    var categoryExpanded by remember { mutableStateOf(false) }
    val sender = row.title.ifBlank { if (row.category == "Calls") "Caller not identified" else "Sender not identified" }
    val privateCategory = row.category == "Calls" || row.category == "Messages/SMS" || row.category == "Messages (SMS)"
    val safePreview = when (row.category) {
        "Calls" -> if (showText && row.text.isNotBlank()) "$sender: ${row.text}" else NotificationPrivacyFormatter.line(row.category, sender, row.text)
        "Messages/SMS", "Messages (SMS)" -> NotificationPrivacyFormatter.line(row.category, sender, row.text, includeMessageBody = showText)
        else -> NotificationPrivacyFormatter.line(row.category, sender, row.text)
    }.ifBlank { "(No readable text)" }
    Card(colors = CardDefaults.cardColors(containerColor = CardDark), shape = RoundedCornerShape(18.dp)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (appIcon != null) Image(appIcon, contentDescription = "$appLabel app icon", modifier = Modifier.size(38.dp))
                else androidx.compose.material3.Icon(Icons.Filled.Notifications, contentDescription = "$appLabel notification", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(38.dp).padding(6.dp))
                Column(Modifier.weight(1f)) {
                    Text(appLabel, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Text(sender, color = MutedText, fontSize = 12.sp, lineHeight = 16.sp)
                }
                if (row.isUnread) Text("NEW", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, fontSize = 10.sp)
            }
            if (row.groupName.isNotBlank()) Text("Chat · ${row.groupName}", color = MaterialTheme.colorScheme.secondary, fontSize = 12.sp)
            Text(safePreview, color = MutedText, fontSize = 13.sp, lineHeight = 18.sp)
            Text("${row.category} · ${DateUtils.getRelativeTimeSpanString(row.postedAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()} · ${if (row.isUnread) "unread" else "read"}", color = MutedText, fontSize = 11.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = onOpen, modifier = Modifier.weight(1f)) { Text("Open app") }
                if (canReply) OutlinedButton(onClick = onReply, modifier = Modifier.weight(1f)) { Text("Reply") }
                OutlinedButton(onClick = { onReadAloud(safePreview) }, modifier = Modifier.weight(1f)) { Text("Read aloud") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = { onCopy(safePreview) }, modifier = Modifier.weight(1f)) { Text("Copy") }
                OutlinedButton(onClick = onMarkUnread, modifier = Modifier.weight(1f)) { Text("Mark unread") }
                Box(Modifier.weight(1f)) {
                    OutlinedButton(onClick = { categoryExpanded = true }, modifier = Modifier.fillMaxWidth()) { Text("Move category") }
                    DropdownMenu(expanded = categoryExpanded, onDismissRequest = { categoryExpanded = false }) {
                        NotificationCategory.labels.forEach { label ->
                            DropdownMenuItem(
                                text = { Text(if (label == row.category) "✓ $label" else label) },
                                onClick = { onMoveCategory(label); categoryExpanded = false }
                            )
                        }
                    }
                }
            }
            if (privateCategory && row.text.isNotBlank()) {
                TextButton(onClick = { showText = !showText }) { Text(if (showText) "Hide text" else "Show text") }
            }
        }
    }
}
