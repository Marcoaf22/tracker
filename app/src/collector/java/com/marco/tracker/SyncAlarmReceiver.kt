package com.marco.tracker

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager

class SyncAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != SyncScheduler.ACTION_SYNC) return
        val pendingResult = goAsync()
        val app = context.applicationContext
        val expectedAt = SyncScheduler.nextSyncAtMs
        val now = System.currentTimeMillis()
        val lateMs = if (expectedAt > 0L) now - expectedAt else -1L
        TrackerLog.i(
            app,
            TAG,
            "Alarma sync recibida: ${if (lateMs >= 0L) "retraso=${lateMs} ms" else "sin objetivo registrado"} (esperada=${if (expectedAt > 0L) TrackerLog.clock(expectedAt) else "-"})"
        )
        val wakeLock = try {
            (app.getSystemService(Context.POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG)
                .apply {
                    setReferenceCounted(false)
                    acquire(WAKE_LOCK_TIMEOUT_MS)
                }
        } catch (t: Throwable) {
            TrackerLog.w(app, TAG, "No se pudo obtener wake lock: ${t.message}")
            null
        }
        Thread {
            val startedAt = System.currentTimeMillis()
            try {
                val result = SyncManager.syncNow(app)
                TrackerLog.i(
                    app,
                    TAG,
                    "Sync por alarma resultado ok=${result.ok} skipped=${result.skipped} loc=${result.locations} notif=${result.notifications} error=${result.error ?: "-"} demora=${System.currentTimeMillis() - startedAt} ms"
                )
                SyncScheduler.scheduleNext(app, result)
            } catch (t: Throwable) {
                TrackerLog.e(app, TAG, "Sync por alarma fallo: ${t.javaClass.simpleName}", t)
                SyncScheduler.scheduleNext(
                    app,
                    SyncManager.Result(false, 0, 0, t.message ?: t.javaClass.simpleName)
                )
            } finally {
                try {
                    wakeLock?.release()
                } catch (_: Throwable) {
                }
                pendingResult.finish()
            }
        }.start()
    }

    companion object {
        private const val TAG = "SyncAlarmReceiver"
        private const val WAKE_LOCK_TAG = "tracker:sync-alarm"
        private const val WAKE_LOCK_TIMEOUT_MS = 60_000L
    }
}
