package com.marco.tracker

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {

    private lateinit var statusText: TextView
    private lateinit var notificationWarning: TextView
    private lateinit var usageWarning: TextView
    private lateinit var callContactsWarning: TextView
    private lateinit var locationsCount: TextView
    private lateinit var notificationsCount: TextView
    private lateinit var photosCount: TextView
    private lateinit var locationsCountdown: TextView
    private lateinit var photosCountdown: TextView
    private lateinit var syncCountdown: TextView
    private lateinit var exportStatus: TextView
    private lateinit var syncStatus: TextView
    private lateinit var syncPending: TextView
    private lateinit var syncNowButton: TextView
    private var syncInProgress = false
    private var cameraPermissionRequested = false
    private var callContactsRequested = false
    private val handler = Handler(Looper.getMainLooper())
    private val timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val syncTimeFormat = SimpleDateFormat("d MMM HH:mm", Locale.getDefault())
    private val countdownRunnable = object : Runnable {
        override fun run() {
            updateCountdowns()
            handler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        statusText = findViewById(R.id.statusText)
        notificationWarning = findViewById(R.id.notificationWarning)
        usageWarning = findViewById(R.id.usageWarning)
        callContactsWarning = findViewById(R.id.callContactsWarning)
        usageWarning.setOnClickListener {
            openSettingsSafe(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        }
        callContactsWarning.setOnClickListener { requestCallContactsPermissions(force = true) }
        locationsCount = findViewById(R.id.locationsCount)
        notificationsCount = findViewById(R.id.notificationsCount)
        photosCount = findViewById(R.id.photosCount)
        locationsCountdown = findViewById(R.id.locationsCountdown)
        photosCountdown = findViewById(R.id.photosCountdown)
        syncCountdown = findViewById(R.id.syncCountdown)
        exportStatus = findViewById(R.id.exportStatus)
        syncStatus = findViewById(R.id.syncStatus)
        syncPending = findViewById(R.id.syncPending)
        syncNowButton = findViewById(R.id.syncNowButton)

        findViewById<View>(R.id.cardLocations).setOnClickListener {
            startActivity(Intent(this, LocationHistoryActivity::class.java))
        }
        findViewById<View>(R.id.cardNotifications).setOnClickListener {
            startActivity(Intent(this, NotificationsActivity::class.java))
        }
        findViewById<View>(R.id.cardPhotos).setOnClickListener {
            startActivity(Intent(this, PhotosActivity::class.java))
        }
        findViewById<View>(R.id.settingsButton).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        findViewById<View>(R.id.logsButton).setOnClickListener {
            startActivity(Intent(this, LogsActivity::class.java))
        }
        syncNowButton.setOnClickListener { syncNow() }

        TrackerLog.i(this, TAG, "MainActivity.onCreate pid=${android.os.Process.myPid()}")
        ensureCollectorPermissions()
        if (hasLocationPermission()) requestCallContactsPermissions()
        exportAsync()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        TrackerLog.i(
            this,
            TAG,
            "onRequestPermissionsResult requestCode=$requestCode permisos=${permissions.joinToString()} resultados=${grantResults.joinToString()}"
        )
        if (requestCode == REQUEST_CAMERA) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                reconcilePhotoService()
            } else {
                Toast.makeText(this, R.string.permission_camera_required, Toast.LENGTH_LONG).show()
            }
            refreshUi()
            updateCountdowns()
            return
        }
        if (requestCode == REQUEST_CALL_CONTACTS) {
            val callsOk = CallLogCollector.hasPermission(this)
            val contactsOk = ContactsCollector.hasPermission(this)
            if (!callsOk && !contactsOk &&
                !shouldShowRequestPermissionRationale(Manifest.permission.READ_CALL_LOG) &&
                !shouldShowRequestPermissionRationale(Manifest.permission.READ_CONTACTS)
            ) {
                openAppDetailsSettings()
            }
            renderPermissionWarnings()
            refreshUi()
            return
        }
        if (requestCode != REQUEST_PERMISSIONS) return
        if (hasLocationPermission()) {
            startTrackerService()
        } else {
            Toast.makeText(this, R.string.permission_location_required, Toast.LENGTH_LONG).show()
        }
        requestCallContactsPermissions()
        reconcilePhotoService()
        refreshUi()
    }

    override fun onResume() {
        super.onResume()
        TrackerLog.i(this, TAG, "onResume estado: ${TrackerLog.snapshot(this)}")
        reconcilePhotoService()
        refreshUi()
        updateCountdowns()
        handler.postDelayed({
            refreshUi()
            updateCountdowns()
        }, 700)
        handler.postDelayed(countdownRunnable, 1000L)
    }

    private fun reconcilePhotoService() {
        val settings = SyncSettingsStore.load(this)
        if (!settings.photosEnabled) return
        if (!PhotoCaptureService.hasCameraPermission(this)) {
            if (!cameraPermissionRequested) {
                cameraPermissionRequested = true
                requestPermissions(arrayOf(Manifest.permission.CAMERA), REQUEST_CAMERA)
            }
            return
        }
        if (!PhotoCaptureService.isRunning) {
            if (!PhotoCaptureService.syncState(this)) {
                TrackerLog.w(this, TAG, "No se pudo iniciar PhotoCaptureService al abrir la app")
            }
        }
    }

    private fun updateCountdowns() {
        val now = System.currentTimeMillis()
        bindCountdown(locationsCountdown, TrackerService.isRunning, TrackerService.nextCaptureAtMs, now)
        bindPhotoState(now)
        bindCountdown(syncCountdown, TrackerService.isRunning && SyncScheduler.nextSyncAtMs > 0L, SyncScheduler.nextSyncAtMs, now)
    }

    private fun bindPhotoState(nowMs: Long) {
        val settings = SyncSettingsStore.load(this)
        if (PhotoCaptureService.isRunning && PhotoCaptureService.nextCaptureAtMs > 0L) {
            bindCountdown(photosCountdown, true, PhotoCaptureService.nextCaptureAtMs, nowMs)
            return
        }
        val label = when {
            !settings.photosEnabled -> null
            !PhotoCaptureService.hasCameraPermission(this) ->
                getString(R.string.photo_state_permission)
            else -> getString(R.string.photo_state_pending)
        }
        if (label == null) {
            photosCountdown.visibility = View.GONE
        } else {
            photosCountdown.text = label
            photosCountdown.visibility = View.VISIBLE
        }
    }

    private fun bindCountdown(view: TextView, running: Boolean, targetMs: Long, nowMs: Long) {
        if (!running || targetMs <= 0L) {
            view.visibility = View.GONE
            return
        }
        val remainingSec = ((targetMs - nowMs) / 1000L).coerceAtLeast(0L)
        val hours = remainingSec / 3600L
        val minutes = (remainingSec % 3600L) / 60L
        val seconds = remainingSec % 60L
        view.text = if (hours > 0L) {
            String.format(Locale.getDefault(), "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.getDefault(), "%02d:%02d", minutes, seconds)
        }
        view.visibility = View.VISIBLE
    }

    override fun onPause() {
        handler.removeCallbacksAndMessages(null)
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        reconcilePhotoService()
        updateCountdowns()
        exportAsync()
    }

    private fun ensureCollectorPermissions() {
        val needed = ArrayList<String>()
        if (!hasLocationPermission()) {
            needed.add(Manifest.permission.ACCESS_FINE_LOCATION)
            needed.add(Manifest.permission.ACCESS_COARSE_LOCATION)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            TrackerLog.w(this, TAG, "POST_NOTIFICATIONS no concedido; se vuelve a solicitar")
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val settings = SyncSettingsStore.load(this)
        if (settings.photosEnabled && !PhotoCaptureService.hasCameraPermission(this)) {
            needed.add(Manifest.permission.CAMERA)
            cameraPermissionRequested = true
        }
        if (needed.isEmpty()) {
            startTrackerService()
            PhotoCaptureService.syncState(this)
        } else {
            requestPermissions(needed.toTypedArray(), REQUEST_PERMISSIONS)
        }
    }

    private fun hasLocationPermission(): Boolean {
        val fine = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val coarse = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    private fun startTrackerService() {
        if (!hasLocationPermission()) return
        try {
            TrackerLog.i(this, TAG, "Solicitando inicio de TrackerService")
            startForegroundService(Intent(this, TrackerService::class.java))
        } catch (t: Throwable) {
            TrackerLog.e(this, TAG, "No se pudo iniciar TrackerService: ${t.message}", t)
            Toast.makeText(this, R.string.service_start_error, Toast.LENGTH_LONG).show()
        }
    }

    private fun refreshUi() {
        val gpsOn = try {
            (getSystemService(Context.LOCATION_SERVICE) as LocationManager)
                .isProviderEnabled(LocationManager.GPS_PROVIDER)
        } catch (t: Throwable) {
            false
        }
        statusText.text = when {
            !hasLocationPermission() -> getString(R.string.status_location_permission)
            TrackerService.isRunning && gpsOn -> getString(R.string.status_running)
            TrackerService.isRunning -> getString(R.string.status_running_gps_off)
            else -> getString(R.string.status_stopped)
        }
        renderNotificationWarning(NotificationCaptureStatus.check(this))
        renderPermissionWarnings()
        val appContext = applicationContext
        val timeFormat = this.timeFormat
        val syncTimeFormat = this.syncTimeFormat
        Thread {
            val db = DbHelper.get(appContext)
            val locs = db.countLocations()
            val notifs = db.countNotifications()
            val photos = db.countPhotos()
            val pendingLocations = db.countPendingLocations()
            val pendingNotifications = db.countPendingNotifications()
            val pendingPhotos = db.countPendingPhotos()
            val settings = SyncSettingsStore.load(appContext)
            val status = SyncSettingsStore.status(appContext)
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                locationsCount.text = resources.getQuantityString(R.plurals.locations_count, locs, locs)
                notificationsCount.text =
                    resources.getQuantityString(R.plurals.notifications_count, notifs, notifs)
                photosCount.text =
                    resources.getQuantityString(R.plurals.photos_count, photos, photos)
                if (!syncInProgress) {
                    syncStatus.text = when {
                        !settings.enabled -> getString(R.string.sync_disabled)
                        status.lastError != null ->
                            getString(R.string.sync_last_error, status.lastError)
                        status.lastSuccessAt != null ->
                            SyncText.lastOk(
                                this,
                                syncTimeFormat.format(Date(status.lastSuccessAt)),
                                status.lastLocations,
                                status.lastNotifications
                            )
                        else -> getString(R.string.sync_no_attempt)
                    }
                }
                val pendingBase = SyncText.pending(this, pendingLocations, pendingNotifications)
                syncPending.text = if (settings.photosEnabled || pendingPhotos > 0) {
                    "$pendingBase\n${getString(R.string.sync_photos_pending_format, pendingPhotos)}"
                } else {
                    pendingBase
                }
            }
        }.start()
    }

    private fun renderNotificationWarning(state: NotificationCaptureState) {
        when (state) {
            NotificationCaptureState.OK -> {
                notificationWarning.visibility = View.GONE
                notificationWarning.setOnClickListener(null)
            }
            NotificationCaptureState.LISTENER_DISABLED -> {
                notificationWarning.text = getString(R.string.warning_notif_listener_off)
                notificationWarning.visibility = View.VISIBLE
                notificationWarning.setOnClickListener {
                    openSettingsSafe(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                }
            }
            NotificationCaptureState.APPLOCK_MASKED -> {
                notificationWarning.text = getString(R.string.warning_notif_applock_masked)
                notificationWarning.visibility = View.VISIBLE
                notificationWarning.setOnClickListener {
                    AlertDialog.Builder(this)
                        .setTitle(R.string.warning_notif_applock_title)
                        .setMessage(R.string.warning_notif_applock_message)
                        .setPositiveButton(R.string.warning_notif_open_settings) { _, _ ->
                            openSettingsSafe(Intent(Settings.ACTION_SETTINGS))
                        }
                        .setNegativeButton(R.string.settings_cancel, null)
                        .show()
                }
            }
        }
    }

    private fun renderPermissionWarnings() {
        usageWarning.visibility =
            if (UsageStatsCollector.hasAccess(this)) View.GONE else View.VISIBLE
        val callsOk = CallLogCollector.hasPermission(this)
        val contactsOk = ContactsCollector.hasPermission(this)
        callContactsWarning.visibility =
            if (callsOk && contactsOk) View.GONE else View.VISIBLE
    }

    private fun requestCallContactsPermissions(force: Boolean = false) {
        if (callContactsRequested && !force) return
        val needed = ArrayList<String>()
        if (!CallLogCollector.hasPermission(this)) needed.add(Manifest.permission.READ_CALL_LOG)
        if (!ContactsCollector.hasPermission(this)) needed.add(Manifest.permission.READ_CONTACTS)
        if (needed.isEmpty()) return
        callContactsRequested = true
        requestPermissions(needed.toTypedArray(), REQUEST_CALL_CONTACTS)
    }

    private fun openAppDetailsSettings() {
        try {
            startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", packageName, null)
                )
            )
        } catch (t: Throwable) {
            openSettingsSafe(Intent(Settings.ACTION_SETTINGS))
        }
    }

    private fun openSettingsSafe(intent: Intent) {
        try {
            startActivity(intent)
        } catch (t: Throwable) {
            TrackerLog.w(this, TAG, "No se pudo abrir Ajustes: ${t.message}")
            try {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            } catch (_: Throwable) {
            }
        }
    }

    private fun syncNow() {
        if (syncInProgress) return
        val settings = SyncSettingsStore.load(this)
        if (!settings.enabled) {
            Toast.makeText(this, R.string.sync_disabled_toast, Toast.LENGTH_SHORT).show()
            return
        }
        setSyncBusy(true)
        val appContext = applicationContext
        Thread {
            val result = SyncManager.syncNow(appContext)
            TrackerLog.i(
                appContext,
                TAG,
                "Sync manual resultado ok=${result.ok} skipped=${result.skipped} loc=${result.locations} notif=${result.notifications} error=${result.error ?: "-"}"
            )
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                setSyncBusy(false)
                val message = when {
                    result.ok -> SyncText.resultOk(this, result.locations, result.notifications)
                    result.skipped -> if (result.error?.contains("curso") == true) {
                        getString(R.string.sync_in_progress)
                    } else {
                        getString(R.string.sync_result_error, result.error ?: "?")
                    }
                    else -> getString(R.string.sync_result_error, result.error ?: "?")
                }
                Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
                refreshUi()
            }
        }.start()
    }

    private fun setSyncBusy(busy: Boolean) {
        syncInProgress = busy
        syncNowButton.isEnabled = !busy
        syncNowButton.alpha = if (busy) 0.5f else 1f
        syncNowButton.text = getString(if (busy) R.string.sync_running else R.string.sync_now)
    }

    private fun exportAsync() {
        Thread {
            try {
                CsvExporter.export(applicationContext)
                runOnUiThread {
                    if (!isFinishing) exportStatus.text = getString(R.string.export_ok, timeFormat.format(Date()))
                }
            } catch (t: Throwable) {
                TrackerLog.e(applicationContext, TAG, "Error exportando CSV: ${t.message}", t)
                runOnUiThread {
                    if (!isFinishing) exportStatus.text = getString(R.string.export_error, t.message ?: "?")
                }
            }
        }.start()
    }

    companion object {
        const val TAG = "MainActivity"
        private const val REQUEST_PERMISSIONS = 1001
        private const val REQUEST_CAMERA = 1002
        private const val REQUEST_CALL_CONTACTS = 1003
    }
}
