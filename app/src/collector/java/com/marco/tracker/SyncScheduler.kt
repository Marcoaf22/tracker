package com.marco.tracker

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock

object SyncScheduler {

    private const val TAG = "SyncScheduler"
    private const val INITIAL_DELAY_MS = 5_000L
    private const val REQUEST_CODE = 3001
    const val ACTION_SYNC = "com.marco.tracker.action.SYNC_ALARM"

    @Volatile
    var nextSyncAtMs: Long = 0L

    fun reschedule(context: Context) {
        val app = context.applicationContext
        val settings = SyncSettingsStore.load(app)
        if (!settings.enabled || !TrackerService.isRunning) {
            TrackerLog.i(
                app,
                TAG,
                "reschedule omitido: enabled=${settings.enabled} servicio=${TrackerService.isRunning}"
            )
            cancel(app)
            return
        }
        SyncSettingsStore.resetSyncFailures(app)
        schedule(app, INITIAL_DELAY_MS)
        TrackerLog.i(
            app,
            TAG,
            "Sync programado en ${INITIAL_DELAY_MS} ms y luego cada ${settings.syncIntervalMinutes} min"
        )
    }

    fun scheduleNext(context: Context, result: SyncManager.Result) {
        val app = context.applicationContext
        val settings = SyncSettingsStore.load(app)
        if (!settings.enabled || !TrackerService.isRunning) {
            TrackerLog.i(
                app,
                TAG,
                "scheduleNext cancelado: enabled=${settings.enabled} servicio=${TrackerService.isRunning}"
            )
            cancel(app)
            return
        }
        val intervalMs = settings.syncIntervalMinutes.toLong() * 60_000L
        val delayMs = when {
            result.ok -> {
                SyncSettingsStore.resetSyncFailures(app)
                intervalMs
            }
            result.skipped -> intervalMs
            else -> {
                val failures = SyncSettingsStore.recordSyncFailure(app)
                TrackerLog.i(app, TAG, "Sync fallo consecutivo $failures")
                val backoff = 60_000L shl (failures - 1).coerceIn(0, 10)
                backoff.coerceAtMost(intervalMs)
            }
        }
        schedule(app, delayMs)
    }

    fun stop(context: Context) {
        cancel(context.applicationContext)
    }

    private fun schedule(app: Context, delayMs: Long) {
        val alarmManager = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val triggerAt = SystemClock.elapsedRealtime() + delayMs
        nextSyncAtMs = System.currentTimeMillis() + delayMs
        TrackerLog.i(
            app,
            TAG,
            "Alarma sync programada: delay=${delayMs} ms objetivo=${TrackerLog.clock(nextSyncAtMs)}"
        )
        try {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                triggerAt,
                pendingIntent(app)
            )
        } catch (t: Throwable) {
            TrackerLog.w(app, TAG, "No se pudo programar alarma de sync: ${t.message}")
            nextSyncAtMs = 0L
        }
    }

    private fun cancel(app: Context) {
        val hadTarget = nextSyncAtMs
        nextSyncAtMs = 0L
        TrackerLog.i(
            app,
            TAG,
            "Alarma sync cancelada (objetivo previo=${if (hadTarget > 0L) TrackerLog.clock(hadTarget) else "ninguno"})"
        )
        try {
            val alarmManager = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            alarmManager.cancel(pendingIntent(app))
        } catch (t: Throwable) {
            TrackerLog.w(app, TAG, "No se pudo cancelar alarma de sync: ${t.message}")
        }
    }

    private fun pendingIntent(app: Context): PendingIntent {
        val intent = Intent(app, SyncAlarmReceiver::class.java).setAction(ACTION_SYNC)
        return PendingIntent.getBroadcast(
            app,
            REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
