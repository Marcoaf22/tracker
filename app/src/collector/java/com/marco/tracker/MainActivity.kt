package com.marco.tracker

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {

    private lateinit var statusText: TextView
    private lateinit var locationsCount: TextView
    private lateinit var notificationsCount: TextView
    private lateinit var exportStatus: TextView
    private lateinit var syncStatus: TextView
    private lateinit var syncPending: TextView
    private lateinit var syncNowButton: TextView
    private var syncInProgress = false
    private val handler = Handler(Looper.getMainLooper())
    private val timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val syncTimeFormat = SimpleDateFormat("d MMM HH:mm", Locale.getDefault())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        statusText = findViewById(R.id.statusText)
        locationsCount = findViewById(R.id.locationsCount)
        notificationsCount = findViewById(R.id.notificationsCount)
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
        findViewById<View>(R.id.settingsButton).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        syncNowButton.setOnClickListener { syncNow() }

        ensureCollectorPermissions()
        exportAsync()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_PERMISSIONS) return
        if (hasLocationPermission()) {
            startTrackerService()
        } else {
            Toast.makeText(this, R.string.permission_location_required, Toast.LENGTH_LONG).show()
        }
        refreshUi()
    }

    override fun onResume() {
        super.onResume()
        refreshUi()
        handler.postDelayed({ refreshUi() }, 700)
    }

    override fun onPause() {
        handler.removeCallbacksAndMessages(null)
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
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
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (needed.isEmpty()) {
            startTrackerService()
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
            startForegroundService(Intent(this, TrackerService::class.java))
        } catch (t: Throwable) {
            Log.e(TAG, "No se pudo iniciar TrackerService: ${t.message}", t)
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
        val appContext = applicationContext
        val timeFormat = this.timeFormat
        val syncTimeFormat = this.syncTimeFormat
        Thread {
            val db = DbHelper.get(appContext)
            val locs = db.countLocations()
            val notifs = db.countNotifications()
            val pendingLocations = db.countPendingLocations()
            val pendingNotifications = db.countPendingNotifications()
            val settings = SyncSettingsStore.load(appContext)
            val status = SyncSettingsStore.status(appContext)
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                locationsCount.text = resources.getQuantityString(R.plurals.locations_count, locs, locs)
                notificationsCount.text =
                    resources.getQuantityString(R.plurals.notifications_count, notifs, notifs)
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
                syncPending.text = SyncText.pending(this, pendingLocations, pendingNotifications)
            }
        }.start()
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
                Log.e(TAG, "Error exportando CSV: ${t.message}", t)
                runOnUiThread {
                    if (!isFinishing) exportStatus.text = getString(R.string.export_error, t.message ?: "?")
                }
            }
        }.start()
    }

    companion object {
        const val TAG = "MainActivity"
        private const val REQUEST_PERMISSIONS = 1001
    }
}
