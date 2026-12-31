package com.marco.tracker

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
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
import android.os.PowerManager
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class TrackerService : Service() {

    private lateinit var locationManager: LocationManager
    private val handler = Handler(Looper.getMainLooper())
    private val callbackExecutor = Executor { command -> handler.post(command) }
    private val captureRunnable = Runnable {
        CaptureScheduler.cancel(this)
        performCapture()
    }
    private val collectorExecutor = Executors.newSingleThreadExecutor()
    private val collectionRunning = AtomicBoolean(false)
    private val collectRunnable = Runnable { triggerPassiveCollection() }
    private val providerChangeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            if (action != LocationManager.PROVIDERS_CHANGED_ACTION &&
                action != LocationManager.MODE_CHANGED_ACTION
            ) {
                return
            }
            handleProviderChange(action)
        }
    }

    private var started = false
    private var captureInFlight = false
    private var captureToken = 0
    private var cancellationSignal: CancellationSignal? = null
    private var legacyListener: LocationListener? = null
    private var timeoutRunnable: Runnable? = null
    private var captureStartedAtMs = 0L
    private var stopReason = "onDestroy"
    private var providerReceiverRegistered = false
    private var captureRetryCount = 0
    private var lastGpsEnableHandledAtMs = 0L
    private var knownGpsEnabled: Boolean? = null
    private var captureWakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        registerProviderReceiver()
        TrackerLog.serviceCreated(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        TrackerLog.i(
            this,
            TAG,
            "onStartCommand action=${intent?.action ?: "sin_accion"} flags=$flags startId=$startId"
        )
        try {
            ensureForeground()
        } catch (t: Throwable) {
            TrackerLog.e(this, TAG, "No se pudo iniciar en primer plano: ${t.message}", t)
            stopReason = "fallo al iniciar en primer plano: ${t.message}"
            stopSelf()
            return START_NOT_STICKY
        }
        isRunning = true
        if (!started) {
            started = true
            TrackerLog.i(this, TAG, "Servicio en primer plano pid=${android.os.Process.myPid()}")
            TrackerLog.i(this, TAG, "Estado: ${TrackerLog.snapshot(this)}")
            startCapturing()
        } else if (intent?.action == ACTION_REFRESH) {
            TrackerLog.i(this, TAG, "Refresco solicitado: recaptura y recoleccion inmediata")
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
            TrackerLog.e(this, TAG, "Sin permiso de ubicacion; no se inicia la captura")
            return
        }
        knownGpsEnabled = isGpsEnabled()
        scheduleCapture(0L)
        scheduleCollection(0L)
    }

    private fun scheduleCollection(delayMs: Long) {
        handler.removeCallbacks(collectRunnable)
        if (!started) return
        TrackerLog.i(
            this,
            TAG,
            "Recoleccion pasiva programada en ${delayMs} ms (${TrackerLog.clock(System.currentTimeMillis() + delayMs)})"
        )
        handler.postDelayed(collectRunnable, delayMs)
    }

    private fun scheduleNextCollection() {
        val settings = SyncSettingsStore.load(this)
        scheduleCollection(settings.collectionIntervalMinutes.toLong() * 60_000L)
    }

    private fun triggerPassiveCollection() {
        if (!started) return
        if (!collectionRunning.compareAndSet(false, true)) {
            TrackerLog.w(this, TAG, "Recoleccion pasiva omitida: la anterior sigue en curso")
            scheduleNextCollection()
            return
        }
        val app = applicationContext
        collectorExecutor.execute {
            val startedAt = System.currentTimeMillis()
            var step = "uso"
            TrackerLog.i(app, TAG, "Recoleccion pasiva iniciada")
            try {
                UsageStatsCollector.collect(app)
                TrackerLog.i(app, TAG, "Recoleccion uso OK (${System.currentTimeMillis() - startedAt} ms)")
                step = "llamadas"
                CallLogCollector.collect(app)
                TrackerLog.i(app, TAG, "Recoleccion llamadas OK (${System.currentTimeMillis() - startedAt} ms)")
                step = "contactos"
                ContactsCollector.collect(app)
                TrackerLog.i(app, TAG, "Recoleccion contactos OK (${System.currentTimeMillis() - startedAt} ms)")
                step = "contexto"
                ContextCollector.collect(app)
                TrackerLog.i(app, TAG, "Recoleccion contexto OK (${System.currentTimeMillis() - startedAt} ms)")
                TrackerLog.heartbeat(app, "recoleccion pasiva")
            } catch (t: Throwable) {
                TrackerLog.w(app, TAG, "Recoleccion pasiva fallo en $step: ${t.javaClass.simpleName}: ${t.message}")
            } finally {
                collectionRunning.set(false)
                handler.post {
                    if (started) scheduleNextCollection()
                }
            }
        }
    }

    private fun scheduleCapture(delayMs: Long) {
        if (!started) return
        val targetAt = System.currentTimeMillis() + delayMs
        handler.removeCallbacks(captureRunnable)
        handler.postDelayed(captureRunnable, delayMs)
        if (!CaptureScheduler.schedule(this, delayMs)) {
            TrackerLog.w(this, TAG, "Alarma de captura de respaldo no programada")
        }
        nextCaptureAtMs = targetAt
        TrackerLog.i(
            this,
            TAG,
            "Proxima captura GPS en ${delayMs} ms (${TrackerLog.clock(nextCaptureAtMs)})"
        )
    }

    private fun cancelScheduledCapture() {
        handler.removeCallbacks(captureRunnable)
        CaptureScheduler.cancel(this)
    }

    private fun scheduleNextCapture() {
        val settings = SyncSettingsStore.load(this)
        scheduleCapture(settings.captureIntervalMinutes.toLong() * 60_000L)
    }

    private fun rescheduleNextCapture() {
        if (captureInFlight) return
        captureRetryCount = 0
        scheduleNextCapture()
    }

    private fun isGpsEnabled(): Boolean = try {
        locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)
    } catch (t: Throwable) {
        false
    }

    private fun performCapture() {
        if (!started) return
        if (!hasLocationPermission()) {
            captureRetryCount = 0
            TrackerLog.w(this, TAG, "Captura omitida: sin permiso de ubicacion; se reintenta en el proximo intervalo")
            scheduleNextCapture()
            return
        }
        if (!isGpsEnabled()) {
            captureRetryCount = 0
            TrackerLog.w(this, TAG, "Captura omitida: GPS deshabilitado; se reintenta en el proximo intervalo")
            scheduleNextCapture()
            return
        }
        if (captureInFlight) {
            TrackerLog.w(this, TAG, "Captura omitida: ya hay una captura en curso")
            return
        }

        captureInFlight = true
        captureStartedAtMs = System.currentTimeMillis()
        captureToken += 1
        val token = captureToken
        acquireCaptureWakeLock()
        val timeout = Runnable {
            TrackerLog.w(this, TAG, "Captura one-shot sin respuesta a tiempo (${CAPTURE_TIMEOUT_MS} ms)")
            finishCapture(token, null, "timeout")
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
            TrackerLog.i(this, TAG, "Captura one-shot GPS solicitada")
        } catch (t: Throwable) {
            TrackerLog.e(this, TAG, "Error al pedir captura GPS: ${t.message}", t)
            finishCapture(token, null, "error")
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
                finishCapture(token, null, "GPS deshabilitado")
            }
        }
        legacyListener = listener
        locationManager.requestSingleUpdate(LocationManager.GPS_PROVIDER, listener, Looper.getMainLooper())
    }

    private fun finishCapture(token: Int, location: Location?, reason: String? = null) {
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
                TrackerLog.w(this, TAG, "removeUpdates: ${t.message}")
            }
        }
        legacyListener = null
        releaseCaptureWakeLock()

        val elapsed = if (captureStartedAtMs > 0L) System.currentTimeMillis() - captureStartedAtMs else 0L
        val reasonSuffix = if (reason != null) " ($reason)" else ""
        if (location != null) {
            captureRetryCount = 0
            TrackerLog.i(
                this,
                TAG,
                "Ubicacion capturada lat=${location.latitude} lon=${location.longitude} acc=${location.accuracy} t=${location.time} demora=${elapsed} ms"
            )
            DbHelper.get(this).insertLocationAsync(location)
            TrackerLog.heartbeat(this, "captura GPS OK")
            if (started) scheduleNextCapture()
            return
        }

        val gpsOn = isGpsEnabled()
        if (started && gpsOn && captureRetryCount < MAX_CAPTURE_RETRIES) {
            captureRetryCount += 1
            TrackerLog.w(
                this,
                TAG,
                "Captura finalizada sin ubicacion tras ${elapsed} ms$reasonSuffix; reintento $captureRetryCount/$MAX_CAPTURE_RETRIES en ${CAPTURE_RETRY_DELAY_MS / 1000} s"
            )
            TrackerLog.heartbeat(this, "captura GPS sin ubicacion")
            scheduleCapture(CAPTURE_RETRY_DELAY_MS)
            return
        }

        captureRetryCount = 0
        TrackerLog.w(this, TAG, "Captura finalizada sin ubicacion tras ${elapsed} ms$reasonSuffix")
        TrackerLog.heartbeat(this, "captura GPS sin ubicacion")
        if (started) scheduleNextCapture()
    }

    private fun handleProviderChange(action: String) {
        val gpsOn = isGpsEnabled()
        val previous = knownGpsEnabled
        knownGpsEnabled = gpsOn
        TrackerLog.i(
            this,
            TAG,
            "Cambio de proveedor de ubicacion: accion=$action gps=$gpsOn (anterior=$previous) started=$started"
        )
        if (!started) return
        if (previous == gpsOn) return
        if (gpsOn) {
            onGpsEnabled()
        } else {
            onGpsDisabled()
        }
    }

    private fun onGpsEnabled() {
        val now = System.currentTimeMillis()
        if (now - lastGpsEnableHandledAtMs < GPS_ENABLE_DEBOUNCE_MS) {
            TrackerLog.i(this, TAG, "GPS habilitado: captura inmediata omitida por debounce")
            return
        }
        lastGpsEnableHandledAtMs = now
        if (captureInFlight) {
            TrackerLog.i(this, TAG, "GPS habilitado: ya hay una captura en curso")
            return
        }
        captureRetryCount = 0
        cancelScheduledCapture()
        TrackerLog.i(this, TAG, "GPS habilitado: captura inmediata solicitada")
        performCapture()
    }

    private fun onGpsDisabled() {
        captureRetryCount = 0
        if (captureInFlight) {
            TrackerLog.i(this, TAG, "GPS deshabilitado: se cancela la captura en curso")
            finishCapture(captureToken, null, "GPS deshabilitado")
        }
    }

    private fun registerProviderReceiver() {
        if (providerReceiverRegistered) return
        try {
            val filter = IntentFilter().apply {
                addAction(LocationManager.PROVIDERS_CHANGED_ACTION)
                addAction(LocationManager.MODE_CHANGED_ACTION)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(providerChangeReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                registerReceiver(providerChangeReceiver, filter)
            }
            providerReceiverRegistered = true
        } catch (t: Throwable) {
            TrackerLog.w(this, TAG, "No se pudo registrar receiver de ubicacion: ${t.message}")
        }
    }

    private fun unregisterProviderReceiver() {
        if (!providerReceiverRegistered) return
        providerReceiverRegistered = false
        try {
            unregisterReceiver(providerChangeReceiver)
        } catch (t: Throwable) {
            TrackerLog.w(this, TAG, "unregisterReceiver ubicacion: ${t.message}")
        }
    }

    private fun acquireCaptureWakeLock() {
        try {
            captureWakeLock?.let { if (it.isHeld) it.release() }
            captureWakeLock = (getSystemService(Context.POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, CAPTURE_WAKE_LOCK_TAG)
                .apply {
                    setReferenceCounted(false)
                    acquire(CAPTURE_WAKE_LOCK_TIMEOUT_MS)
                }
        } catch (t: Throwable) {
            TrackerLog.w(this, TAG, "No se pudo obtener wake lock de captura: ${t.message}")
            captureWakeLock = null
        }
    }

    private fun releaseCaptureWakeLock() {
        try {
            captureWakeLock?.let { if (it.isHeld) it.release() }
        } catch (t: Throwable) {
            TrackerLog.w(this, TAG, "No se pudo liberar wake lock de captura: ${t.message}")
        }
        captureWakeLock = null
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
                TrackerLog.w(this, TAG, "removeUpdates destructor: ${t.message}")
            }
        }
        legacyListener = null
        releaseCaptureWakeLock()
        unregisterProviderReceiver()
        CaptureScheduler.cancel(this)
        providerReceiverRegistered = false
        if (instance === this) instance = null
        SyncScheduler.stop(this)
        nextCaptureAtMs = 0L
        isRunning = false
        TrackerLog.serviceStopped(this, stopReason)
        super.onDestroy()
    }

    fun requestScheduledCapture() {
        handler.removeCallbacks(captureRunnable)
        handler.post { performCapture() }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        TrackerLog.w(this, TAG, "onTaskRemoved: app eliminada de recientes")
        super.onTaskRemoved(rootIntent)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val TAG = "TrackerService"
        const val CHANNEL_ID = "tracker_service_v2"
        const val LEGACY_CHANNEL_ID = "tracker_service_v1"
        const val NOTIF_ID = 1
        const val ACTION_REFRESH = "com.marco.tracker.action.REFRESH_SERVICE"
        private const val CAPTURE_TIMEOUT_MS = 30_000L
        private const val CAPTURE_RETRY_DELAY_MS = 20_000L
        private const val MAX_CAPTURE_RETRIES = 2
        private const val GPS_ENABLE_DEBOUNCE_MS = 10_000L
        private const val CAPTURE_WAKE_LOCK_TAG = "tracker:capture"
        private const val CAPTURE_WAKE_LOCK_TIMEOUT_MS = CAPTURE_TIMEOUT_MS + 5_000L

        @Volatile
        private var instance: TrackerService? = null

        @Volatile
        var isRunning = false

        @Volatile
        var nextCaptureAtMs = 0L

        fun active(): TrackerService? = instance

        fun requestRefresh(context: Context) {
            if (!isRunning) return
            try {
                context.startService(
                    Intent(context, TrackerService::class.java).setAction(ACTION_REFRESH)
                )
            } catch (t: Throwable) {
                TrackerLog.w(context, TAG, "No se pudo refrescar el servicio: ${t.message}")
            }
        }
    }
}
