package com.marco.tracker

import android.content.Context
import android.util.Log
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

object SyncScheduler {

    private const val TAG = "SyncScheduler"
    private const val INITIAL_DELAY_MS = 5_000L

    private val lock = Any()
    private var executor: ScheduledExecutorService? = null
    private var future: ScheduledFuture<*>? = null

    @Volatile
    var nextSyncAtMs: Long = 0L

    fun reschedule(context: Context) {
        val app = context.applicationContext
        val settings = SyncSettingsStore.load(app)
        synchronized(lock) {
            future?.cancel(false)
            future = null
            if (!settings.enabled || !TrackerService.isRunning) {
                nextSyncAtMs = 0L
                executor?.shutdownNow()
                executor = null
                return
            }
            val exec = executor ?: Executors.newSingleThreadScheduledExecutor { runnable ->
                Thread(runnable, "tracker-sync").apply { isDaemon = true }
            }.also { executor = it }
            val intervalMs = settings.syncIntervalMinutes.toLong() * 60_000L
            nextSyncAtMs = System.currentTimeMillis() + INITIAL_DELAY_MS
            future = exec.scheduleWithFixedDelay(
                {
                    try {
                        SyncManager.syncNow(app)
                    } catch (t: Throwable) {
                        Log.w(TAG, "Sync programado fallo: ${t.javaClass.simpleName}")
                    } finally {
                        nextSyncAtMs = System.currentTimeMillis() + intervalMs
                    }
                },
                INITIAL_DELAY_MS,
                intervalMs,
                TimeUnit.MILLISECONDS
            )
            Log.i(TAG, "Sync programado cada ${settings.syncIntervalMinutes} min")
        }
    }

    fun stop() {
        synchronized(lock) {
            nextSyncAtMs = 0L
            future?.cancel(false)
            future = null
            executor?.shutdownNow()
            executor = null
        }
    }
}
