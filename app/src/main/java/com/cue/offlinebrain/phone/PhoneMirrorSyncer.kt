package com.cue.offlinebrain.phone

import android.content.Context
import com.cue.offlinebrain.data.ActivityLog
import com.cue.offlinebrain.data.BrainDatabase
import com.cue.offlinebrain.data.EventValueIndexer
import com.cue.offlinebrain.data.PhoneCallEntity
import com.cue.offlinebrain.data.PhoneSmsEntity
import com.cue.offlinebrain.diagnostics.CrashLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class SyncResult(
    val smsCount: Int,
    val callsCount: Int,
    val error: String? = null
)

object PhoneMirrorSyncer {

    suspend fun sync(
        context: Context,
        database: BrainDatabase,
        dataSource: PhoneDataSource? = null,
        isFirstSync: Boolean = false
    ): SyncResult = withContext(Dispatchers.IO) {
        val hasSms = PhonePermissions.hasSmsPermission(context)
        val hasCalls = PhonePermissions.hasCallLogPermission(context)
        val hasContacts = PhonePermissions.hasContactsPermission(context)

        if (!hasSms && !hasCalls) {
            val err = "SMS and Call log permissions not granted"
            PhoneMirrorState.setLastSyncError(context, err)
            PhoneMirrorState.updateProgress(isSyncing = false, phase = "error", errorMessage = err)
            ActivityLog.log(database.dao(), "Sync", ActivityLog.SOURCE_SMS, ActivityLog.STATUS_WARNING, err)
            return@withContext SyncResult(0, 0, err)
        }

        val source = dataSource ?: ContentResolverPhoneDataSource(context.contentResolver, hasContacts)

        var importedSmsCount = 0
        var importedCallsCount = 0

        try {
            val totalSms = if (hasSms) source.countSms() else 0
            val totalCalls = if (hasCalls) source.countCalls() else 0
            val grandTotal = totalSms + totalCalls

            PhoneMirrorState.updateProgress(
                isSyncing = true,
                phase = if (hasSms) "sms" else "calls",
                current = 0,
                total = grandTotal
            )

            // 1. Sync SMS
            if (hasSms) {
                var (lastSmsDate, lastSmsId) = PhoneMirrorState.getLastSmsCursor(context)
                while (true) {
                    val rawList = source.querySms(lastSmsDate, lastSmsId, limit = 100)
                    if (rawList.isEmpty()) break

                    val entities = rawList.map { raw ->
                        val contactName = source.resolveContact(raw.address) ?: raw.address
                        PhoneSmsEntity(
                            id = raw.id,
                            address = raw.address,
                            name = contactName,
                            body = raw.body,
                            date = raw.date,
                            type = raw.type
                        )
                    }

                    database.dao().insertPhoneSms(entities)
                    for (entity in entities) {
                        EventValueIndexer.indexSms(database.dao(), entity)
                    }

                    importedSmsCount += entities.size
                    val last = rawList.last()
                    lastSmsDate = last.date
                    lastSmsId = last.id
                    PhoneMirrorState.setLastSmsCursor(context, lastSmsDate, lastSmsId)

                    PhoneMirrorState.updateProgress(
                        isSyncing = true,
                        phase = "sms",
                        current = importedSmsCount,
                        total = grandTotal
                    )
                }
            }

            // 2. Sync Calls
            if (hasCalls) {
                PhoneMirrorState.updateProgress(
                    isSyncing = true,
                    phase = "calls",
                    current = importedSmsCount,
                    total = grandTotal
                )

                var (lastCallDate, lastCallId) = PhoneMirrorState.getLastCallCursor(context)
                while (true) {
                    val rawList = source.queryCalls(lastCallDate, lastCallId, limit = 100)
                    if (rawList.isEmpty()) break

                    val entities = rawList.map { raw ->
                        val name = if (raw.cachedName.isNotBlank()) {
                            raw.cachedName
                        } else {
                            source.resolveContact(raw.number) ?: raw.number
                        }
                        PhoneCallEntity(
                            id = raw.id,
                            number = raw.number,
                            name = name,
                            date = raw.date,
                            type = raw.type,
                            duration = raw.duration
                        )
                    }

                    database.dao().insertPhoneCalls(entities)
                    for (entity in entities) {
                        EventValueIndexer.indexCall(database.dao(), entity)
                    }

                    importedCallsCount += entities.size
                    val last = rawList.last()
                    lastCallDate = last.date
                    lastCallId = last.id
                    PhoneMirrorState.setLastCallCursor(context, lastCallDate, lastCallId)

                    PhoneMirrorState.updateProgress(
                        isSyncing = true,
                        phase = "calls",
                        current = importedSmsCount + importedCallsCount,
                        total = grandTotal
                    )
                }
            }

            val now = System.currentTimeMillis()
            PhoneMirrorState.setLastSyncTime(context, now)
            PhoneMirrorState.setLastSyncError(context, null)
            PhoneMirrorState.setFirstSyncCompleted(context, true)

            PhoneMirrorState.updateProgress(
                isSyncing = false,
                phase = "complete",
                current = importedSmsCount + importedCallsCount,
                total = grandTotal
            )

            if (importedSmsCount > 0 || isFirstSync) {
                ActivityLog.log(
                    database.dao(),
                    "Sync",
                    ActivityLog.SOURCE_SMS,
                    ActivityLog.STATUS_OK,
                    "Imported $importedSmsCount SMS messages"
                )
            }
            if (importedCallsCount > 0 || isFirstSync) {
                ActivityLog.log(
                    database.dao(),
                    "Sync",
                    ActivityLog.SOURCE_CALLS,
                    ActivityLog.STATUS_OK,
                    "Imported $importedCallsCount phone calls"
                )
            }

            SyncResult(importedSmsCount, importedCallsCount)
        } catch (e: Exception) {
            val errorMsg = e.message ?: e.javaClass.simpleName
            PhoneMirrorState.setLastSyncError(context, errorMsg)
            PhoneMirrorState.updateProgress(
                isSyncing = false,
                phase = "error",
                errorMessage = errorMsg
            )
            CrashLog.record("PHONE_SYNC", "Phone mirror sync failed", e)
            ActivityLog.log(
                database.dao(),
                "Sync",
                ActivityLog.SOURCE_SMS,
                ActivityLog.STATUS_ERROR,
                errorMsg.take(500)
            )
            SyncResult(importedSmsCount, importedCallsCount, errorMsg)
        }
    }
}
