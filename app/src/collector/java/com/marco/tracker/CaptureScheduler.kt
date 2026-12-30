package com.marco.tracker

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock

object CaptureScheduler {

    private const val TAG = "CaptureScheduler"
    private const val REQUEST_CODE = 3002
    const val ACTION_CAPTURE_ALARM = "com.marco.tracker.action.CAPTURE_ALARM"

    fun schedule(context: Context, delayMs: Long): Boolean {
        val app = context.applicationContext
        val alarmManager = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val triggerAt = SystemClock.elapsedRealtime() + delayMs
        return try {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                triggerAt,
                pendingIntent(app)
            )
            true
        } catch (t: Throwable) {
            TrackerLog.w(app, TAG, "No se pudo programar alarma de captura: ${t.message}")
            false
        }
    }

    fun cancel(context: Context) {
        val app = context.applicationContext
        try {
            val alarmManager = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            alarmManager.cancel(pendingIntent(app))
        } catch (t: Throwable) {
            TrackerLog.w(app, TAG, "No se pudo cancelar alarma de captura: ${t.message}")
        }
    }

    private fun pendingIntent(app: Context): PendingIntent {
        val intent = Intent(app, CaptureAlarmReceiver::class.java).setAction(ACTION_CAPTURE_ALARM)
        return PendingIntent.getBroadcast(
            app,
            REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
