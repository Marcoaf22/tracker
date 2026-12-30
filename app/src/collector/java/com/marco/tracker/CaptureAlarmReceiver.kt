package com.marco.tracker

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager

class CaptureAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != CaptureScheduler.ACTION_CAPTURE_ALARM) return
        val app = context.applicationContext
        val expectedAt = TrackerService.nextCaptureAtMs
        val lateMs = if (expectedAt > 0L) System.currentTimeMillis() - expectedAt else -1L
        TrackerLog.i(
            app,
            TAG,
            "Alarma de captura recibida: ${if (lateMs >= 0L) "retraso=$lateMs ms" else "sin objetivo registrado"} (esperada=${if (expectedAt > 0L) TrackerLog.clock(expectedAt) else "-"})"
        )
        val service = TrackerService.active()
        if (service == null) {
            TrackerLog.w(app, TAG, "Alarma de captura omitida: servicio no activo")
            return
        }
        try {
            (app.getSystemService(Context.POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG)
                .apply {
                    setReferenceCounted(false)
                    acquire(WAKE_LOCK_TIMEOUT_MS)
                }
        } catch (t: Throwable) {
            TrackerLog.w(app, TAG, "No se pudo obtener wake lock de alarma: ${t.message}")
        }
        service.requestScheduledCapture()
    }

    companion object {
        private const val TAG = "CaptureAlarmReceiver"
        private const val WAKE_LOCK_TAG = "tracker:capture-alarm"
        private const val WAKE_LOCK_TIMEOUT_MS = 3_000L
    }
}
