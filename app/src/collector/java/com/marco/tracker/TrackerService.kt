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
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class TrackerService : Service() {

    private lateinit var locationManager: LocationManager
    private val handler = Handler(Looper.getMainLooper())
    private val callbackExecutor = Executor { command -> handler.post(command) }
    private val captureRunnable = Runnable { performCapture() }
    private val collectorExecutor = Executors.newSingleThreadExecutor()
    private val collectionRunning = AtomicBoolean(false)
    private val collectRunnable = Runnable { triggerPassiveCollection() }

    private var started = false
    private var captureInFlight = false
    private var captureToken = 0
    private var cancellationSignal: CancellationSignal? = null
    private var legacyListener: LocationListener? = null
    private var timeoutRunnable: Runnable? = null

    override fun onCreate() {
        super.onCreate()
        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            ensureForeground()
        } catch (t: Throwable) {
            Log.e(TAG, "No se pudo iniciar en primer plano: ${t.message}", t)
            stopSelf()
            return START_NOT_STICKY
        }
        isRunning = true
        if (!started) {
            started = true
            startCapturing()
        } else if (intent?.action == ACTION_REFRESH) {
            rescheduleNextCapture()
            scheduleCollection(0L)
        }
        SyncScheduler.reschedule(this)
        return START_STICKY
    }

    private fun ensureForeground() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.deleteNotificationChannel(LEGACY_CHANNEL_ID)
            nm.deleteNotificationChannel("tracker_fgs")
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.service_channel_name),
                NotificationManager.IMPORTANCE_MIN
            ).apply {
                description = getString(R.string.service_channel_description)
                setShowBadge(false)
                enableVibration(false)
                setSound(null, null)
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            }
            nm.createNotificationChannel(channel)
        }

        val openIntent = PendingIntent.getActivity(
            this,
            0,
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
            .setContentTitle(getString(R.string.service_notification_title))
            .setSmallIcon(R.drawable.ic_service_gear)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setShowWhen(false)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun startCapturing() {
        if (!hasLocationPermission()) {
            Log.e(TAG, "Sin permiso de ubicacion")
            return
        }
        scheduleCapture(0L)
        scheduleCollection(0L)
    }

    private fun scheduleCollection(delayMs: Long) {
        handler.removeCallbacks(collectRunnable)
        if (!started) return
        handler.postDelayed(collectRunnable, delayMs)
    }

    private fun scheduleNextCollection() {
        val settings = SyncSettingsStore.load(this)
        scheduleCollection(settings.captureIntervalMinutes.toLong() * 60_000L)
    }

    private fun triggerPassiveCollection() {
        if (!started) return
        if (!collectionRunning.compareAndSet(false, true)) {
            scheduleNextCollection()
            return
        }
        val app = applicationContext
        collectorExecutor.execute {
            try {
                UsageStatsCollector.collect(app)
                CallLogCollector.collect(app)
                ContactsCollector.collect(app)
                ContextCollector.collect(app)
            } catch (t: Throwable) {
                Log.w(TAG, "Recoleccion pasiva fallo: ${t.javaClass.simpleName}: ${t.message}")
            } finally {
                collectionRunning.set(false)
                handler.post {
                    if (started) scheduleNextCollection()
                }
            }
        }
    }

    private fun scheduleCapture(delayMs: Long) {
        handler.removeCallbacks(captureRunnable)
        if (!started) return
        nextCaptureAtMs = System.currentTimeMillis() + delayMs
        handler.postDelayed(captureRunnable, delayMs)
    }

    private fun scheduleNextCapture() {
        val settings = SyncSettingsStore.load(this)
        scheduleCapture(settings.captureIntervalMinutes.toLong() * 60_000L)
    }

    private fun rescheduleNextCapture() {
        if (captureInFlight) return
        scheduleNextCapture()
    }

    private fun performCapture() {
        if (!started) return
        if (!hasLocationPermission()) {
            Log.e(TAG, "Sin permiso de ubicacion; se reintenta en el proximo intervalo")
            scheduleNextCapture()
            return
        }
        val gpsOn = try {
            locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)
        } catch (t: Throwable) {
            false
        }
        if (!gpsOn) {
            Log.e(TAG, "GPS deshabilitado; se reintenta en el proximo intervalo")
            scheduleNextCapture()
            return
        }
        if (captureInFlight) return

        captureInFlight = true
        captureToken += 1
        val token = captureToken
        val timeout = Runnable {
            Log.w(TAG, "Captura one-shot sin respuesta a tiempo")
            finishCapture(token, null)
        }
        timeoutRunnable = timeout
        handler.postDelayed(timeout, CAPTURE_TIMEOUT_MS)

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val signal = CancellationSignal()
                cancellationSignal = signal
                locationManager.getCurrentLocation(
                    LocationManager.GPS_PROVIDER,
                    signal,
                    callbackExecutor
                ) { location ->
                    finishCapture(token, location)
                }
            } else {
                startLegacyCapture(token)
            }
            Log.i(TAG, "Captura one-shot GPS solicitada")
        } catch (t: Throwable) {
            Log.e(TAG, "Error al pedir captura GPS: ${t.message}", t)
            finishCapture(token, null)
        }
    }

    @Suppress("DEPRECATION")
    private fun startLegacyCapture(token: Int) {
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                finishCapture(token, location)
            }

            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit

            override fun onProviderEnabled(provider: String) = Unit

            override fun onProviderDisabled(provider: String) {
                finishCapture(token, null)
            }
        }
        legacyListener = listener
        locationManager.requestSingleUpdate(LocationManager.GPS_PROVIDER, listener, Looper.getMainLooper())
    }

    private fun finishCapture(token: Int, location: Location?) {
        if (!captureInFlight || token != captureToken) return
        captureInFlight = false
        captureToken += 1

        timeoutRunnable?.let { handler.removeCallbacks(it) }
        timeoutRunnable = null
        cancellationSignal?.cancel()
        cancellationSignal = null
        legacyListener?.let { listener ->
            try {
                @Suppress("DEPRECATION")
                locationManager.removeUpdates(listener)
            } catch (t: Throwable) {
                Log.w(TAG, "removeUpdates: ${t.message}")
            }
        }
        legacyListener = null

        if (location != null) {
            Log.i(
                TAG,
                "location lat=${location.latitude} lon=${location.longitude} acc=${location.accuracy} t=${location.time}"
            )
            DbHelper.get(this).insertLocationAsync(location)
        } else {
            Log.w(TAG, "Captura finalizada sin ubicacion")
        }
        if (started) scheduleNextCapture()
    }

    private fun hasLocationPermission(): Boolean {
        val fine = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val coarse = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    override fun onDestroy() {
        started = false
        handler.removeCallbacksAndMessages(null)
        collectionRunning.set(false)
        collectorExecutor.shutdownNow()
        timeoutRunnable = null
        captureToken += 1
        captureInFlight = false
        cancellationSignal?.cancel()
        cancellationSignal = null
        legacyListener?.let { listener ->
            try {
                @Suppress("DEPRECATION")
                locationManager.removeUpdates(listener)
            } catch (t: Throwable) {
                Log.w(TAG, "removeUpdates destructor: ${t.message}")
            }
        }
        legacyListener = null
        SyncScheduler.stop(this)
        nextCaptureAtMs = 0L
        isRunning = false
        Log.i(TAG, "Service destruido")
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val TAG = "TrackerService"
        const val CHANNEL_ID = "tracker_service_v2"
        const val LEGACY_CHANNEL_ID = "tracker_service_v1"
        const val NOTIF_ID = 1
        const val ACTION_REFRESH = "com.marco.tracker.action.REFRESH_SERVICE"
        private const val CAPTURE_TIMEOUT_MS = 30_000L

        @Volatile
        var isRunning = false

        @Volatile
        var nextCaptureAtMs = 0L

        fun requestRefresh(context: Context) {
            if (!isRunning) return
            try {
                context.startService(
                    Intent(context, TrackerService::class.java).setAction(ACTION_REFRESH)
                )
            } catch (t: Throwable) {
                Log.w(TAG, "No se pudo refrescar el servicio: ${t.message}")
            }
        }
    }
}
