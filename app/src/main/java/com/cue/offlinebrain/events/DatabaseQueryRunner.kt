package com.cue.offlinebrain.events

import android.database.Cursor
import androidx.sqlite.db.SimpleSQLiteQuery
import com.cue.offlinebrain.data.BrainDatabase

interface QueryResult : AutoCloseable {
    fun moveToFirst(): Boolean
    fun moveToNext(): Boolean
    fun getInt(columnIndex: Int): Int
    fun getLong(columnIndex: Int): Long
    fun getString(columnIndex: Int): String?
    fun getColumnIndex(columnName: String): Int
}

class AndroidCursorQueryResult(private val cursor: Cursor) : QueryResult {
    override fun moveToFirst() = cursor.moveToFirst()
    override fun moveToNext() = cursor.moveToNext()
    override fun getInt(columnIndex: Int) = cursor.getInt(columnIndex)
    override fun getLong(columnIndex: Int) = cursor.getLong(columnIndex)
    override fun getString(columnIndex: Int) = cursor.getString(columnIndex)
    override fun getColumnIndex(columnName: String) = cursor.getColumnIndex(columnName)
    override fun close() = cursor.close()
}

interface DatabaseQueryRunner {
    fun query(sql: String, args: Array<out Any?>): QueryResult
}

class RoomDatabaseQueryRunner(private val db: BrainDatabase) : DatabaseQueryRunner {
    override fun query(sql: String, args: Array<out Any?>): QueryResult {
        val cursor = db.openHelper.readableDatabase.query(SimpleSQLiteQuery(sql, args))
        return AndroidCursorQueryResult(cursor)
    }
}
