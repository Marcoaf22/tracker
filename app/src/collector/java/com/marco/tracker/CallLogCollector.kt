package com.marco.tracker

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CallLog
import android.util.Log

object CallLogCollector {

    private const val TAG = "CallLogCollector"

    fun hasPermission(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.READ_CALL_LOG) ==
            PackageManager.PERMISSION_GRANTED

    fun collect(context: Context) {
        if (!hasPermission(context)) return
        val app = context.applicationContext
        val cursor = SyncSettingsStore.callLogCursor(app)
        val rows = ArrayList<CallLogRow>()
        var maxDate = cursor
        try {
            val projection = arrayOf(
                CallLog.Calls.NUMBER,
                CallLog.Calls.CACHED_NAME,
                CallLog.Calls.TYPE,
                CallLog.Calls.DATE,
                CallLog.Calls.DURATION
            )
            val selection = if (cursor > 0L) "${CallLog.Calls.DATE} >= ?" else null
            val selectionArgs = if (cursor > 0L) arrayOf(cursor.toString()) else null
            app.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                "${CallLog.Calls.DATE} ASC"
            )?.use { c ->
                while (c.moveToNext()) {
                    val date = c.getLong(3)
                    if (date > maxDate) maxDate = date
                    val number = c.getString(0) ?: ""
                    val cachedName = c.getString(1)?.takeIf { it.isNotBlank() }
                    val type = mapType(c.getInt(2))
                    val duration = c.getInt(4).coerceAtLeast(0)
                    rows.add(CallLogRow(0L, date, number, cachedName, type, duration))
                }
            }
            if (rows.isNotEmpty()) {
                val inserted = DbHelper.get(app).insertCallLogs(rows)
                if (inserted > 0) TrackerLog.i(app, TAG, "Llamadas guardadas: $inserted")
            }
            if (maxDate > cursor) SyncSettingsStore.setCallLogCursor(app, maxDate)
        } catch (t: Throwable) {
            TrackerLog.w(app, TAG, "No se pudo leer historial de llamadas: ${t.message}")
        }
    }

    private fun mapType(type: Int): String = when (type) {
        CallLog.Calls.INCOMING_TYPE -> "incoming"
        CallLog.Calls.OUTGOING_TYPE -> "outgoing"
        CallLog.Calls.MISSED_TYPE -> "missed"
        CallLog.Calls.VOICEMAIL_TYPE -> "voicemail"
        CallLog.Calls.REJECTED_TYPE -> "rejected"
        CallLog.Calls.BLOCKED_TYPE -> "blocked"
        CallLog.Calls.ANSWERED_EXTERNALLY_TYPE -> "other"
        else -> "other"
    }
}
