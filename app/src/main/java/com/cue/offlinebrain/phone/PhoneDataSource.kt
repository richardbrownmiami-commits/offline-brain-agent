package com.cue.offlinebrain.phone

import android.content.ContentResolver
import android.provider.CallLog
import android.provider.Telephony

data class RawSms(
    val id: Long,
    val address: String,
    val body: String,
    val date: Long,
    val type: Int
)

data class RawCall(
    val id: Long,
    val number: String,
    val cachedName: String,
    val date: Long,
    val type: Int,
    val duration: Long
)

interface PhoneDataSource {
    fun countSms(): Int
    fun countCalls(): Int
    fun querySms(lastDate: Long, lastId: Long, limit: Int = 100): List<RawSms>
    fun queryCalls(lastDate: Long, lastId: Long, limit: Int = 100): List<RawCall>
    fun resolveContact(addressOrNumber: String): String?
}

class ContentResolverPhoneDataSource(
    private val resolver: ContentResolver,
    private val hasContactsPermission: Boolean = true
) : PhoneDataSource {

    override fun countSms(): Int {
        return try {
            resolver.query(Telephony.Sms.CONTENT_URI, arrayOf(Telephony.Sms._ID), null, null, null)?.use {
                it.count
            } ?: 0
        } catch (_: Exception) {
            0
        }
    }

    override fun countCalls(): Int {
        return try {
            resolver.query(CallLog.Calls.CONTENT_URI, arrayOf(CallLog.Calls._ID), null, null, null)?.use {
                it.count
            } ?: 0
        } catch (_: Exception) {
            0
        }
    }

    override fun querySms(lastDate: Long, lastId: Long, limit: Int): List<RawSms> {
        val projection = arrayOf(
            Telephony.Sms._ID,
            Telephony.Sms.ADDRESS,
            Telephony.Sms.BODY,
            Telephony.Sms.DATE,
            Telephony.Sms.TYPE
        )
        val selection: String?
        val selectionArgs: Array<String>?
        if (lastDate > 0L) {
            selection = "(${Telephony.Sms.DATE} > ?) OR (${Telephony.Sms.DATE} = ? AND ${Telephony.Sms._ID} > ?)"
            selectionArgs = arrayOf(lastDate.toString(), lastDate.toString(), lastId.toString())
        } else {
            selection = null
            selectionArgs = null
        }
        val sortOrder = "${Telephony.Sms.DATE} ASC, ${Telephony.Sms._ID} ASC LIMIT $limit"

        val result = mutableListOf<RawSms>()
        try {
            resolver.query(Telephony.Sms.CONTENT_URI, projection, selection, selectionArgs, sortOrder)?.use { cursor ->
                val idIdx = cursor.getColumnIndexOrThrow(Telephony.Sms._ID)
                val addrIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
                val bodyIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.BODY)
                val dateIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.DATE)
                val typeIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.TYPE)

                while (cursor.moveToNext() && result.size < limit) {
                    val id = cursor.getLong(idIdx)
                    val address = cursor.getString(addrIdx) ?: ""
                    val body = cursor.getString(bodyIdx) ?: ""
                    val date = cursor.getLong(dateIdx)
                    val type = cursor.getInt(typeIdx)
                    result.add(RawSms(id, address, body, date, type))
                }
            }
        } catch (_: Exception) {
            // Handled gracefully by caller
        }
        return result
    }

    override fun queryCalls(lastDate: Long, lastId: Long, limit: Int): List<RawCall> {
        val projection = arrayOf(
            CallLog.Calls._ID,
            CallLog.Calls.NUMBER,
            CallLog.Calls.CACHED_NAME,
            CallLog.Calls.DATE,
            CallLog.Calls.TYPE,
            CallLog.Calls.DURATION
        )
        val selection: String?
        val selectionArgs: Array<String>?
        if (lastDate > 0L) {
            selection = "(${CallLog.Calls.DATE} > ?) OR (${CallLog.Calls.DATE} = ? AND ${CallLog.Calls._ID} > ?)"
            selectionArgs = arrayOf(lastDate.toString(), lastDate.toString(), lastId.toString())
        } else {
            selection = null
            selectionArgs = null
        }
        val sortOrder = "${CallLog.Calls.DATE} ASC, ${CallLog.Calls._ID} ASC LIMIT $limit"

        val result = mutableListOf<RawCall>()
        try {
            resolver.query(CallLog.Calls.CONTENT_URI, projection, selection, selectionArgs, sortOrder)?.use { cursor ->
                val idIdx = cursor.getColumnIndexOrThrow(CallLog.Calls._ID)
                val numIdx = cursor.getColumnIndexOrThrow(CallLog.Calls.NUMBER)
                val nameIdx = cursor.getColumnIndexOrThrow(CallLog.Calls.CACHED_NAME)
                val dateIdx = cursor.getColumnIndexOrThrow(CallLog.Calls.DATE)
                val typeIdx = cursor.getColumnIndexOrThrow(CallLog.Calls.TYPE)
                val durIdx = cursor.getColumnIndexOrThrow(CallLog.Calls.DURATION)

                while (cursor.moveToNext() && result.size < limit) {
                    val id = cursor.getLong(idIdx)
                    val number = cursor.getString(numIdx) ?: ""
                    val cachedName = cursor.getString(nameIdx).orEmpty()
                    val date = cursor.getLong(dateIdx)
                    val type = cursor.getInt(typeIdx)
                    val duration = cursor.getLong(durIdx)
                    result.add(RawCall(id, number, cachedName, date, type, duration))
                }
            }
        } catch (_: Exception) {
            // Handled gracefully by caller
        }
        return result
    }

    override fun resolveContact(addressOrNumber: String): String? {
        return ContactResolver.resolve(resolver, hasContactsPermission, addressOrNumber)
    }
}
