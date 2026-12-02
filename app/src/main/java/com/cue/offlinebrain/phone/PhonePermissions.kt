package com.cue.offlinebrain.phone

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat

object PhonePermissions {
    val REQUIRED_PERMISSIONS = arrayOf(
        Manifest.permission.READ_SMS,
        Manifest.permission.READ_CALL_LOG,
        Manifest.permission.READ_CONTACTS
    )

    fun hasSmsPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED

    fun hasCallLogPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALL_LOG) == PackageManager.PERMISSION_GRANTED

    fun hasContactsPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    fun allPermissionsGranted(context: Context): Boolean =
        hasSmsPermission(context) && hasCallLogPermission(context) && hasContactsPermission(context)

    fun anyPermissionGranted(context: Context): Boolean =
        hasSmsPermission(context) || hasCallLogPermission(context) || hasContactsPermission(context)

    fun appSettingsIntent(context: Context): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    fun isMiuiDevice(): Boolean =
        Build.MANUFACTURER.contains("Xiaomi", ignoreCase = true) ||
            Build.BRAND.contains("Redmi", ignoreCase = true) ||
            Build.BRAND.contains("POCO", ignoreCase = true)
}
