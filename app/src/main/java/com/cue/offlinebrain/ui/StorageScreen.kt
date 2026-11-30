package com.cue.offlinebrain.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cue.offlinebrain.OfflineBrainApplication
import com.cue.offlinebrain.data.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.NumberFormat

data class TableStat(val name: String, val count: Int)

@Composable
fun StorageScreen(vm: BrainViewModel, settings: AppSettings, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var dbSizeBytes by remember { mutableLongStateOf(0L) }
    var tableStats by remember { mutableStateOf<List<TableStat>>(emptyList()) }
    var isCompacting by remember { mutableStateOf(false) }

    suspend fun loadStats() {
        withContext(Dispatchers.IO) {
            val dbFile = context.getDatabasePath("offline_brain.db")
            val walFile = File(dbFile.parentFile, "offline_brain.db-wal")
            val shmFile = File(dbFile.parentFile, "offline_brain.db-shm")
            val size = (if (dbFile.exists()) dbFile.length() else 0L) +
                    (if (walFile.exists()) walFile.length() else 0L) +
                    (if (shmFile.exists()) shmFile.length() else 0L)
            dbSizeBytes = size

            val app = context.applicationContext as OfflineBrainApplication
            val dao = app.database.dao()
            val stats = listOf(
                TableStat("Notifications", dao.notificationRowCount()),
                TableStat("Messages", dao.messageRowCount()),
                TableStat("Notes", dao.noteRowCount()),
                TableStat("Alarms", dao.alarmRowCount()),
                TableStat("Activity log", dao.activityEventRowCount()),
                TableStat("SMS (mirrored)", dao.phoneSmsRowCount()),
                TableStat("Calls (mirrored)", dao.phoneCallRowCount())
            )
            tableStats = stats
        }
    }

    LaunchedEffect(Unit) {
        loadStats()
    }

    FeatureScaffold("Storage and retention", onBack) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            FeatureCard("Database storage") {
                val formattedSize = formatFileSize(dbSizeBytes)
                Text("Total encrypted database size: $formattedSize", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text("Includes the primary SQLCipher database file, write-ahead log (WAL) and shared memory files.", color = SettingsMuted, fontSize = 12.sp, lineHeight = 17.sp)

                OutlinedButton(
                    onClick = {
                        isCompacting = true
                        vm.compactDatabase { _, _ ->
                            isCompacting = false
                            scope.launch { loadStats() }
                        }
                    },
                    enabled = !isCompacting,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (isCompacting) "Compacting database…" else "Compact database (VACUUM)")
                }
            }

            FeatureCard("Rows per source") {
                Text("Overview of stored items across the app:", color = SettingsMuted, fontSize = 12.sp)
                tableStats.forEach { stat ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(stat.name, fontSize = 13.sp)
                        Text(NumberFormat.getIntegerInstance().format(stat.count), fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    }
                }
            }

            FeatureCard("Largest contributors") {
                val sorted = tableStats.sortedByDescending { it.count }
                Text("Sources holding the most records on this phone:", color = SettingsMuted, fontSize = 12.sp)
                sorted.forEachIndexed { index, stat ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("${index + 1}. ${stat.name}", fontSize = 13.sp)
                        Text("${NumberFormat.getIntegerInstance().format(stat.count)} rows", color = SettingsMuted, fontSize = 13.sp)
                    }
                }
            }

            FeatureCard("Retention policies") {
                Text("Automatic cleanup is OFF by default. Everything is kept on device unless you configure a retention period or explicitly delete records.", color = SettingsMuted, fontSize = 12.sp, lineHeight = 17.sp)

                Spacer(Modifier.height(4.dp))
                Text("Notification retention: ${if (settings.notificationRetentionDays == 0) "Keep forever (default)" else "${settings.notificationRetentionDays} days"}", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val nOptions = listOf(0 to "Off", 7 to "7d", 30 to "30d", 90 to "90d", 365 to "365d")
                    nOptions.forEach { (days, label) ->
                        val selected = settings.notificationRetentionDays == days
                        OutlinedButton(
                            onClick = { vm.setNotificationRetentionDays(days) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(if (selected) "✓ $label" else label, fontSize = 11.sp)
                        }
                    }
                }

                Spacer(Modifier.height(4.dp))
                Text("Activity log retention: ${if (settings.activityLogRetentionDays == 0) "Keep forever (default)" else "${settings.activityLogRetentionDays} days"}", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val aOptions = listOf(0 to "Off", 7 to "7d", 30 to "30d", 90 to "90d", 365 to "365d")
                    aOptions.forEach { (days, label) ->
                        val selected = settings.activityLogRetentionDays == days
                        OutlinedButton(
                            onClick = { vm.setActivityLogRetentionDays(days) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(if (selected) "✓ $label" else label, fontSize = 11.sp)
                        }
                    }
                }
            }
        }
    }
}

private fun formatFileSize(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = bytes / 1024.0
    val mb = kb / 1024.0
    return if (mb >= 1.0) String.format("%.2f MB", mb) else String.format("%.1f KB", kb)
}
