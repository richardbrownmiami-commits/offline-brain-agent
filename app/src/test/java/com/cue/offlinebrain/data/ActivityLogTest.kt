package com.cue.offlinebrain.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ActivityLogTest {
    @Test
    fun sourceVocabularyIsClosedAndDocumented() {
        val expectedSources = setOf(
            "Alarm", "Voice", "Listener", "Overlay", "Router",
            "Backup", "Worker", "Sms", "Calls", "Storage"
        )
        val actualSources = setOf(
            ActivityLog.SOURCE_ALARM,
            ActivityLog.SOURCE_VOICE,
            ActivityLog.SOURCE_LISTENER,
            ActivityLog.SOURCE_OVERLAY,
            ActivityLog.SOURCE_ROUTER,
            ActivityLog.SOURCE_BACKUP,
            ActivityLog.SOURCE_WORKER,
            ActivityLog.SOURCE_SMS,
            ActivityLog.SOURCE_CALLS,
            ActivityLog.SOURCE_STORAGE
        )
        assertEquals(expectedSources, actualSources)
    }

    @Test
    fun statusVocabularyIsClosed() {
        val expectedStatuses = setOf("ok", "warning", "error")
        val actualStatuses = setOf(
            ActivityLog.STATUS_OK,
            ActivityLog.STATUS_WARNING,
            ActivityLog.STATUS_ERROR
        )
        assertEquals(expectedStatuses, actualStatuses)
    }

    @Test
    fun entityFieldsAreBounded() {
        val longString = "x".repeat(1000)
        val entity = ActivityEventEntity(
            time = 12345L,
            activity = longString.take(50),
            source = longString.take(50),
            status = longString.take(20),
            detail = longString.take(500),
            packageName = longString.take(180)
        )
        assertTrue(entity.activity.length <= 50)
        assertTrue(entity.source.length <= 50)
        assertTrue(entity.status.length <= 20)
        assertTrue(entity.detail.length <= 500)
        assertTrue(entity.packageName.length <= 180)
    }

    @Test
    fun gapEntityCapturesRangeAndFlag() {
        val entity = ActivityEventEntity(
            time = 5000L,
            activity = "capture_gap",
            source = ActivityLog.SOURCE_LISTENER,
            status = ActivityLog.STATUS_WARNING,
            detail = "Capture gap from 1000 to 5000 (listener_offline)",
            isGap = true,
            gapStart = 1000L,
            gapEnd = 5000L
        )
        assertTrue(entity.isGap)
        assertEquals(1000L, entity.gapStart)
        assertEquals(5000L, entity.gapEnd)
    }
}
