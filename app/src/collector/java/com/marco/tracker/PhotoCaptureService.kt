package com.marco.tracker

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import java.util.concurrent.Executors

class PhotoCaptureService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private val captureExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "tracker-photo").apply { isDaemon = true }
    }
    private val captureRunnable = Runnable { performCapture() }
    private var started = false
    private var captureInFlight = false

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        val settings = SyncSettingsStore.load(this)
        if (!settings.photosEnabled || !hasCameraPermission(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            ensureForeground(settings)
        } catch (t: Throwable) {
            Log.e(TAG, "No se pudo iniciar servicio de fotos: ${t.message}", t)
            stopSelf()
            return START_NOT_STICKY
        }
        isRunning = true
        if (!started) {
            started = true
            handler.removeCallbacks(captureRunnable)
            handler.postDelayed(captureRunnable, INITIAL_DELAY_MS)
        } else if (intent?.action == ACTION_REFRESH) {
            rescheduleNextCapture(settings)
        }
        return START_NOT_STICKY
    }

    private fun ensureForeground(settings: SyncSettings) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.photo_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.photo_channel_description)
                setShowBadge(false)
                enableVibration(false)
                setSound(null, null)
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            }
            nm.createNotificationChannel(channel)
        }
        val cameraLabel = getString(
            when (settings.photoCamera) {
                SyncSettingsStore.CAMERA_FRONT -> R.string.photo_camera_front
                SyncSettingsStore.CAMERA_BACK -> R.string.photo_camera_back
                else -> R.string.photo_camera_both
            }
        )
        val openIntent = PendingIntent.getActivity(
            this,
            1,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val notification = builder
            .setContentTitle(getString(R.string.photo_notification_title))
            .setContentText(
                getString(
                    R.string.photo_notification_text,
                    settings.photoIntervalMinutes,
                    cameraLabel
                )
            )
            .setSmallIcon(R.drawable.ic_service_gear)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setShowWhen(false)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun performCapture() {
        val settings = SyncSettingsStore.load(this)
        if (!settings.photosEnabled || !hasCameraPermission(this)) {
            stopSelf()
            return
        }
        if (captureInFlight) {
            rescheduleNextCapture(settings)
            return
        }
        captureInFlight = true
        val appContext = applicationContext
        val targets = when (settings.photoCamera) {
            SyncSettingsStore.CAMERA_BACK -> listOf(SyncSettingsStore.CAMERA_BACK)
            SyncSettingsStore.CAMERA_FRONT -> listOf(SyncSettingsStore.CAMERA_FRONT)
            else -> listOf(SyncSettingsStore.CAMERA_BACK, SyncSettingsStore.CAMERA_FRONT)
        }
        captureExecutor.execute {
            try {
                var capturedAny = false
                for (cam in targets) {
                    val photo = PhotoCapturer.captureLowQuality(appContext, cam)
                    if (photo != null) capturedAny = true
                }
                if (capturedAny && settings.enabled && settings.token.isNotBlank()) {
                    SyncManager.syncNow(appContext)
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Error en captura periodica: ${t.message}")
            } finally {
                captureInFlight = false
                handler.post {
                    if (isRunning) {
                        rescheduleNextCapture(SyncSettingsStore.load(appContext))
                    }
                }
            }
        }
    }

    private fun rescheduleNextCapture(settings: SyncSettings) {
        handler.removeCallbacks(captureRunnable)
        if (!settings.photosEnabled) {
            stopSelf()
            return
        }
        val intervalMs = settings.photoIntervalMinutes.toLong() * 60_000L
        handler.postDelayed(captureRunnable, intervalMs)
    }

    override fun onDestroy() {
        isRunning = false
        handler.removeCallbacks(captureRunnable)
        captureExecutor.shutdownNow()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val TAG = "PhotoCaptureService"
        private const val CHANNEL_ID = "photo_capture_v1"
        private const val NOTIF_ID = 2
        private const val INITIAL_DELAY_MS = 3_000L
        const val ACTION_REFRESH = "com.marco.tracker.PHOTO_REFRESH"
        const val ACTION_STOP = "com.marco.tracker.PHOTO_STOP"

        @Volatile
        var isRunning: Boolean = false

        fun hasCameraPermission(context: Context): Boolean =
            context.checkSelfPermission(Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED

        fun syncState(context: Context, refresh: Boolean = false): Boolean {
            val settings = SyncSettingsStore.load(context)
            if (!settings.photosEnabled || !hasCameraPermission(context)) {
                stop(context)
                return false
            }
            return try {
                val intent = Intent(context, PhotoCaptureService::class.java).apply {
                    if (refresh) action = ACTION_REFRESH
                }
                context.startForegroundService(intent)
                true
            } catch (t: Throwable) {
                Log.e(TAG, "No se pudo iniciar PhotoCaptureService: ${t.message}", t)
                false
            }
        }

        fun stop(context: Context) {
            if (!isRunning) return
            try {
                context.stopService(Intent(context, PhotoCaptureService::class.java))
            } catch (_: Throwable) {
            }
        }
    }
}
