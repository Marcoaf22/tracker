package com.marco.tracker

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.util.Log

class SyncAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != SyncScheduler.ACTION_SYNC) return
        val pendingResult = goAsync()
        val app = context.applicationContext
        val wakeLock = try {
            (app.getSystemService(Context.POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG)
                .apply {
                    setReferenceCounted(false)
                    acquire(WAKE_LOCK_TIMEOUT_MS)
                }
        } catch (t: Throwable) {
            Log.w(TAG, "No se pudo obtener wake lock: ${t.message}")
            null
        }
        Thread {
            try {
                val result = SyncManager.syncNow(app)
                SyncScheduler.scheduleNext(app, result)
            } catch (t: Throwable) {
                Log.w(TAG, "Sync por alarma fallo: ${t.javaClass.simpleName}")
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
