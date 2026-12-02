package com.cue.offlinebrain.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.cue.offlinebrain.OfflineBrainApplication
import com.cue.offlinebrain.phone.PhoneMirrorManager
import com.cue.offlinebrain.phone.PhoneMirrorState
import com.cue.offlinebrain.phone.PhonePermissions
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cue.offlinebrain.device.DeviceMetric
import com.cue.offlinebrain.device.DeviceStatusSnapshotProvider
import com.cue.offlinebrain.data.AppSettings
import com.cue.offlinebrain.diagnostics.CrashLog
import com.cue.offlinebrain.overlay.FloatingAssistantOverlayService
import com.cue.offlinebrain.voice.SpeechDiagnostics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun PermissionsSettingsScreen(vm: BrainViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as? OfflineBrainApplication
    val syncProgress by PhoneMirrorState.progress.collectAsStateWithLifecycle()
    var smsCount by remember { mutableStateOf(0) }
    var callCount by remember { mutableStateOf(0) }
    var permUpdateTrigger by remember { mutableStateOf(0) }

    val hasSms = PhonePermissions.hasSmsPermission(context)
    val hasCalls = PhonePermissions.hasCallLogPermission(context)
    val hasContacts = PhonePermissions.hasContactsPermission(context)
    val allGranted = hasSms && hasCalls && hasContacts

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        permUpdateTrigger++
        if (permissions.values.any { it }) {
            PhoneMirrorManager.onPermissionsGranted(context)
        }
    }

    LaunchedEffect(syncProgress.isSyncing, permUpdateTrigger) {
        if (app != null) {
            withContext(Dispatchers.IO) {
                smsCount = app.database.dao().phoneSmsRowCount()
                callCount = app.database.dao().phoneCallRowCount()
            }
        }
    }

    FeatureScaffold("Permissions and battery", onBack) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            FeatureCard("Help · optional access") {
                Text("Permissions stay off until you choose them. For example, Notification Access is only needed to save new alerts; Accessibility is only needed for the optional screen-reading tools. You can turn either off in Android settings.", color = SettingsMuted, fontSize = 13.sp, lineHeight = 18.sp)
                Button(onClick = { openSettings(context, Settings.ACTION_ACCESSIBILITY_SETTINGS, vm) }, modifier = Modifier.fillMaxWidth()) { Text("Open Accessibility settings") }
                Button(onClick = { openSettings(context, Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS, vm) }, modifier = Modifier.fillMaxWidth()) { Text("Open Notification Access") }
                Button(onClick = { openSettings(context, Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS, vm) }, modifier = Modifier.fillMaxWidth()) { Text("Review battery restrictions") }
                Button(onClick = { openSettings(context, Settings.ACTION_MANAGE_OVERLAY_PERMISSION, vm) }, modifier = Modifier.fillMaxWidth()) { Text("Review floating-button permission") }
            }
            FeatureCard("Phone mirror · SMS, Calls & Contacts") {
                Text(
                    "Mirror SMS and phone call logs locally into the encrypted database so you can search and ask questions about them completely offline. Contacts permission is used to display contact names instead of raw numbers. No data ever leaves your device.",
                    color = SettingsMuted,
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                )

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("SMS permission: " + if (hasSms) "✓ Granted" else "✗ Not granted", fontSize = 13.sp, color = if (hasSms) MaterialTheme.colorScheme.primary else SettingsMuted)
                    Text("Call log permission: " + if (hasCalls) "✓ Granted" else "✗ Not granted", fontSize = 13.sp, color = if (hasCalls) MaterialTheme.colorScheme.primary else SettingsMuted)
                    Text("Contacts permission: " + if (hasContacts) "✓ Granted" else "✗ Not granted", fontSize = 13.sp, color = if (hasContacts) MaterialTheme.colorScheme.primary else SettingsMuted)
                    Text("Mirrored in database: $smsCount SMS, $callCount calls", fontSize = 13.sp, color = SettingsMuted)

                    val lastSync = PhoneMirrorState.getLastSyncTime(context)
                    val lastSyncStr = if (lastSync > 0L) java.text.DateFormat.getDateTimeInstance().format(java.util.Date(lastSync)) else "Never"
                    Text("Last sync: $lastSyncStr", fontSize = 13.sp, color = SettingsMuted)

                    PhoneMirrorState.getLastSyncError(context)?.let { err ->
                        Text("Sync error: $err", fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                    }

                    if (syncProgress.isSyncing) {
                        Spacer(Modifier.height(4.dp))
                        Text("Syncing ${syncProgress.phase}... (${syncProgress.current}/${syncProgress.total})", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                        LinearProgressIndicator(
                            progress = { if (syncProgress.total > 0) syncProgress.current.toFloat() / syncProgress.total.toFloat() else 0f },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                if (!allGranted) {
                    Button(
                        onClick = {
                            permissionLauncher.launch(PhonePermissions.REQUIRED_PERMISSIONS)
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Grant phone history permissions")
                    }
                }

                Button(
                    onClick = {
                        if (app != null) {
                            PhoneMirrorManager.startSync(context, app.database)
                        }
                    },
                    enabled = (hasSms || hasCalls) && !syncProgress.isSyncing,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (syncProgress.isSyncing) "Syncing..." else "Sync phone history now")
                }

                OutlinedButton(
                    onClick = {
                        openSettings(context, Settings.ACTION_APPLICATION_DETAILS_SETTINGS, vm, Uri.parse("package:${context.packageName}"))
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Open app permissions in Settings")
                }
            }

            if (android.os.Build.MANUFACTURER.contains("Xiaomi", true) || android.os.Build.BRAND.contains("Redmi", true)) {
                FeatureCard("Redmi / MIUI background help") {
                    Text("For the floating button, allow Cue to display pop-up windows while running in the background and to show on the lock screen. Try Settings → Apps → Manage apps → Cue → Other permissions. Menu names can vary by MIUI version. These switches are separate from Android's regular “Display over other apps” permission.", color = SettingsMuted, fontSize = 13.sp, lineHeight = 18.sp)
                    Button(onClick = { openMiuiPermissionEditor(context, vm) }, modifier = Modifier.fillMaxWidth()) { Text("Open MIUI app permissions") }
                    Text("If the shortcut does not open the right page, use App info below, then choose Other permissions. For notification capture or delayed background work, also review battery restrictions and Background autostart.", color = SettingsMuted, fontSize = 12.sp, lineHeight = 17.sp)
                    Button(onClick = { openSettings(context, Settings.ACTION_APPLICATION_DETAILS_SETTINGS, vm, Uri.parse("package:${context.packageName}")) }, modifier = Modifier.fillMaxWidth()) { Text("Open this app's settings") }
                    OutlinedButton(onClick = { openSettings(context, Settings.ACTION_SETTINGS, vm) }, modifier = Modifier.fillMaxWidth()) { Text("Open Android settings") }
                }
            }
        }
    }
}
