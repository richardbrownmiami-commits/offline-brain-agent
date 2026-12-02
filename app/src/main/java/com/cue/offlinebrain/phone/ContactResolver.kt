package com.cue.offlinebrain.phone

import android.content.ContentResolver
import android.net.Uri
import android.provider.ContactsContract
import java.util.concurrent.ConcurrentHashMap

/**
 * Resolves contact names for phone numbers and SMS sender addresses using a fast in-memory cache.
 * Falls back to the number or address when contacts permission is unavailable or no match is found.
 */
object ContactResolver {
    private val cache = ConcurrentHashMap<String, String>()

    fun resolve(resolver: ContentResolver?, hasContactsPermission: Boolean, numberOrAddress: String): String {
        val key = numberOrAddress.trim()
        if (key.isBlank()) return ""

        cache[key]?.let { return it }

        if (resolver == null || !hasContactsPermission) {
            cache[key] = key
            return key
        }

        return try {
            val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(key))
            val projection = arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME)
            val name = resolver.query(uri, projection, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(ContactsContract.PhoneLookup.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx)?.trim() else null
                } else null
            }
            val resolved = if (!name.isNullOrBlank()) name else key
            cache[key] = resolved
            resolved
        } catch (_: Exception) {
            cache[key] = key
            key
        }
    }

    fun getCached(numberOrAddress: String): String? = cache[numberOrAddress.trim()]

    fun put(numberOrAddress: String, name: String) {
        val key = numberOrAddress.trim()
        if (key.isNotBlank()) {
            cache[key] = name.trim().ifBlank { key }
        }
    }

    fun clearCache() {
        cache.clear()
    }

    fun cacheSize(): Int = cache.size
}
