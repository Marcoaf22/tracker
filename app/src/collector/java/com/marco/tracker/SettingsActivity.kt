package com.marco.tracker

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.EditText
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class SettingsActivity : Activity() {

    private lateinit var switchEnabled: Switch
    private lateinit var editBaseUrl: EditText
    private lateinit var editToken: EditText
    private lateinit var editDeviceName: EditText
    private lateinit var editCaptureInterval: EditText
    private lateinit var editCollectionInterval: EditText
    private lateinit var editInterval: EditText
    private lateinit var editPhotoInterval: EditText
    private lateinit var photoIntervalHelp: TextView
    private lateinit var radioPhotoCamera: RadioGroup
    private lateinit var radioCameraBoth: RadioButton
    private lateinit var radioCameraBack: RadioButton
    private lateinit var radioCameraFront: RadioButton
    private lateinit var captureIntervalHelp: TextView
    private lateinit var collectionIntervalHelp: TextView
    private lateinit var intervalHelp: TextView
    private lateinit var deviceIdText: TextView
    private lateinit var settingsSyncStatus: TextView
    private lateinit var saveButton: TextView
    private lateinit var testButton: TextView

    private var testing = false
    private val timeFormat = SimpleDateFormat("d MMM HH:mm", Locale.getDefault())
    private val handler = Handler(Looper.getMainLooper())
    private val refreshRunnable = object : Runnable {
        override fun run() {
            refreshStatus()
            handler.postDelayed(this, 2000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        findViewById<View>(R.id.backButton).setOnClickListener { finish() }
        switchEnabled = findViewById(R.id.switchEnabled)
        editBaseUrl = findViewById(R.id.editBaseUrl)
        editToken = findViewById(R.id.editToken)
        editDeviceName = findViewById(R.id.editDeviceName)
        editCaptureInterval = findViewById(R.id.editCaptureInterval)
        editCollectionInterval = findViewById(R.id.editCollectionInterval)
        editInterval = findViewById(R.id.editInterval)
        editPhotoInterval = findViewById(R.id.editPhotoInterval)
        photoIntervalHelp = findViewById(R.id.photoIntervalHelp)
        radioPhotoCamera = findViewById(R.id.radioPhotoCamera)
        radioCameraBoth = findViewById(R.id.radioCameraBoth)
        radioCameraBack = findViewById(R.id.radioCameraBack)
        radioCameraFront = findViewById(R.id.radioCameraFront)
        captureIntervalHelp = findViewById(R.id.captureIntervalHelp)
        collectionIntervalHelp = findViewById(R.id.collectionIntervalHelp)
        intervalHelp = findViewById(R.id.intervalHelp)
        deviceIdText = findViewById(R.id.deviceIdText)
        settingsSyncStatus = findViewById(R.id.settingsSyncStatus)
        saveButton = findViewById(R.id.settingsSaveButton)
        testButton = findViewById(R.id.settingsTestButton)

        captureIntervalHelp.text = getString(
            R.string.settings_capture_interval_help,
            SyncSettingsStore.MIN_CAPTURE_INTERVAL_MINUTES,
            SyncSettingsStore.MAX_CAPTURE_INTERVAL_MINUTES
        )
        collectionIntervalHelp.text = getString(
            R.string.settings_collection_interval_help,
            SyncSettingsStore.MIN_COLLECTION_INTERVAL_MINUTES,
            SyncSettingsStore.MAX_COLLECTION_INTERVAL_MINUTES
        )
        intervalHelp.text = getString(
            R.string.settings_interval_help,
            SyncSettingsStore.MIN_SYNC_INTERVAL_MINUTES,
            SyncSettingsStore.MAX_SYNC_INTERVAL_MINUTES
        )
        photoIntervalHelp.text = getString(
            R.string.settings_photo_interval_help,
            SyncSettingsStore.MIN_PHOTO_INTERVAL_MINUTES,
            SyncSettingsStore.MAX_PHOTO_INTERVAL_MINUTES
        )
        deviceIdText.text = SyncSettingsStore.deviceId(this)
        loadFields()
        saveButton.setOnClickListener { save() }
        testButton.setOnClickListener { testConnection() }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_CAMERA) return
        if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            if (!PhotoCaptureService.syncState(this, refresh = true)) {
                Toast.makeText(this, R.string.photo_service_start_error, Toast.LENGTH_LONG).show()
            }
        } else {
            Toast.makeText(this, R.string.permission_camera_required, Toast.LENGTH_LONG).show()
        }
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
        handler.removeCallbacks(refreshRunnable)
        handler.postDelayed(refreshRunnable, 2000)
    }

    override fun onPause() {
        handler.removeCallbacks(refreshRunnable)
        super.onPause()
    }

    private fun loadFields() {
        val settings = SyncSettingsStore.load(this)
        switchEnabled.isChecked = settings.enabled
        editBaseUrl.setText(settings.baseUrl)
        editToken.setText(settings.token)
        editDeviceName.setText(settings.deviceName)
        editCaptureInterval.setText(settings.captureIntervalMinutes.toString())
        editCollectionInterval.setText(settings.collectionIntervalMinutes.toString())
        editInterval.setText(settings.syncIntervalMinutes.toString())
        editPhotoInterval.setText(settings.photoIntervalMinutes.toString())
        when (settings.photoCamera) {
            SyncSettingsStore.CAMERA_FRONT -> radioCameraFront.isChecked = true
            SyncSettingsStore.CAMERA_BACK -> radioCameraBack.isChecked = true
            else -> radioCameraBoth.isChecked = true
        }
    }

    private fun validate(): SyncSettings? {
        val rawUrl = editBaseUrl.text.toString()
        if (!SyncSettingsStore.isValidBaseUrl(rawUrl)) {
            editBaseUrl.error = getString(R.string.settings_error_url)
            editBaseUrl.requestFocus()
            Toast.makeText(this, R.string.settings_error_url, Toast.LENGTH_LONG).show()
            return null
        }
        val token = editToken.text.toString().trim()
        if (token.isEmpty()) {
            editToken.error = getString(R.string.settings_error_token)
            editToken.requestFocus()
            Toast.makeText(this, R.string.settings_error_token, Toast.LENGTH_LONG).show()
            return null
        }
        val deviceName = editDeviceName.text.toString().trim()
        if (deviceName.isEmpty()) {
            editDeviceName.error = getString(R.string.settings_error_device_name)
            editDeviceName.requestFocus()
            Toast.makeText(this, R.string.settings_error_device_name, Toast.LENGTH_LONG).show()
            return null
        }
        val captureInterval = editCaptureInterval.text.toString().trim().toIntOrNull()
        if (captureInterval == null ||
            captureInterval < SyncSettingsStore.MIN_CAPTURE_INTERVAL_MINUTES ||
            captureInterval > SyncSettingsStore.MAX_CAPTURE_INTERVAL_MINUTES
        ) {
            val message = getString(
                R.string.settings_error_capture_interval,
                SyncSettingsStore.MIN_CAPTURE_INTERVAL_MINUTES,
                SyncSettingsStore.MAX_CAPTURE_INTERVAL_MINUTES
            )
            editCaptureInterval.error = message
            editCaptureInterval.requestFocus()
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
            return null
        }
        val collectionInterval = editCollectionInterval.text.toString().trim().toIntOrNull()
        if (collectionInterval == null ||
            collectionInterval < SyncSettingsStore.MIN_COLLECTION_INTERVAL_MINUTES ||
            collectionInterval > SyncSettingsStore.MAX_COLLECTION_INTERVAL_MINUTES
        ) {
            val message = getString(
                R.string.settings_error_collection_interval,
                SyncSettingsStore.MIN_COLLECTION_INTERVAL_MINUTES,
                SyncSettingsStore.MAX_COLLECTION_INTERVAL_MINUTES
            )
            editCollectionInterval.error = message
            editCollectionInterval.requestFocus()
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
            return null
        }
        val syncInterval = editInterval.text.toString().trim().toIntOrNull()
        if (syncInterval == null ||
            syncInterval < SyncSettingsStore.MIN_SYNC_INTERVAL_MINUTES ||
            syncInterval > SyncSettingsStore.MAX_SYNC_INTERVAL_MINUTES
        ) {
            val message = getString(
                R.string.settings_error_interval,
                SyncSettingsStore.MIN_SYNC_INTERVAL_MINUTES,
                SyncSettingsStore.MAX_SYNC_INTERVAL_MINUTES
            )
            editInterval.error = message
            editInterval.requestFocus()
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
            return null
        }
        val photoInterval = editPhotoInterval.text.toString().trim().toIntOrNull()
        if (photoInterval == null ||
            photoInterval < SyncSettingsStore.MIN_PHOTO_INTERVAL_MINUTES ||
            photoInterval > SyncSettingsStore.MAX_PHOTO_INTERVAL_MINUTES
        ) {
            val message = getString(
                R.string.settings_error_photo_interval,
                SyncSettingsStore.MIN_PHOTO_INTERVAL_MINUTES,
                SyncSettingsStore.MAX_PHOTO_INTERVAL_MINUTES
            )
            editPhotoInterval.error = message
            editPhotoInterval.requestFocus()
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
            return null
        }
        val camera = when (radioPhotoCamera.checkedRadioButtonId) {
            R.id.radioCameraFront -> SyncSettingsStore.CAMERA_FRONT
            R.id.radioCameraBack -> SyncSettingsStore.CAMERA_BACK
            else -> SyncSettingsStore.CAMERA_BOTH
        }
        return SyncSettings(
            enabled = switchEnabled.isChecked,
            baseUrl = SyncSettingsStore.normalizeBaseUrl(rawUrl),
            token = token,
            captureIntervalMinutes = captureInterval,
            collectionIntervalMinutes = collectionInterval,
            syncIntervalMinutes = syncInterval,
            deviceName = deviceName.take(80),
            photoIntervalMinutes = photoInterval,
            photoCamera = camera
        )
    }

    private fun save() {
        val next = validate() ?: return
        val previous = SyncSettingsStore.load(this)
        if (previous.baseUrl != next.baseUrl) {
            AlertDialog.Builder(this)
                .setTitle(R.string.settings_url_changed_title)
                .setMessage(R.string.settings_url_changed_message)
                .setPositiveButton(R.string.settings_resend_all) { _, _ ->
                    commit(next, resetHistory = true)
                }
                .setNegativeButton(R.string.settings_only_new) { _, _ ->
                    commit(next, resetHistory = false)
                }
                .setNeutralButton(R.string.settings_cancel, null)
                .show()
        } else {
            commit(next, resetHistory = false)
        }
    }

    private fun commit(settings: SyncSettings, resetHistory: Boolean) {
        val appContext = applicationContext
        Thread {
            if (resetHistory) {
                DbHelper.get(appContext).resetSyncState()
            }
            SyncSettingsStore.save(appContext, settings)
            SyncScheduler.reschedule(appContext)
            TrackerService.requestRefresh(appContext)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                editBaseUrl.setText(settings.baseUrl)
                editToken.setText(settings.token)
                editDeviceName.setText(settings.deviceName)
                editCaptureInterval.setText(settings.captureIntervalMinutes.toString())
                editCollectionInterval.setText(settings.collectionIntervalMinutes.toString())
                editInterval.setText(settings.syncIntervalMinutes.toString())
                editPhotoInterval.setText(settings.photoIntervalMinutes.toString())
                if (!PhotoCaptureService.hasCameraPermission(this)) {
                    requestPermissions(arrayOf(Manifest.permission.CAMERA), REQUEST_CAMERA)
                } else if (!PhotoCaptureService.syncState(this, refresh = true)) {
                    Toast.makeText(this, R.string.photo_service_start_error, Toast.LENGTH_LONG).show()
                }
                Toast.makeText(
                    this,
                    if (resetHistory) R.string.settings_saved_resent else R.string.settings_saved,
                    Toast.LENGTH_SHORT
                ).show()
                refreshStatus()
            }
        }.start()
    }

    private fun testConnection() {
        if (testing) return
        val rawUrl = editBaseUrl.text.toString()
        if (!SyncSettingsStore.isValidBaseUrl(rawUrl)) {
            editBaseUrl.error = getString(R.string.settings_error_url)
            Toast.makeText(this, R.string.settings_error_url, Toast.LENGTH_LONG).show()
            return
        }
        val token = editToken.text.toString().trim()
        if (token.isEmpty()) {
            editToken.error = getString(R.string.settings_error_token)
            Toast.makeText(this, R.string.settings_error_token, Toast.LENGTH_LONG).show()
            return
        }
        val baseUrl = SyncSettingsStore.normalizeBaseUrl(rawUrl)
        val deviceId = SyncSettingsStore.deviceId(this)
        testing = true
        testButton.isEnabled = false
        testButton.alpha = 0.5f
        Toast.makeText(this, R.string.settings_test_running, Toast.LENGTH_SHORT).show()
        Thread {
            val result = try {
                val connection = URL(SyncSettingsStore.devicesUrl(baseUrl))
                    .openConnection() as HttpURLConnection
                try {
                    connection.requestMethod = "GET"
                    connection.connectTimeout = 5_000
                    connection.readTimeout = 8_000
                    connection.setRequestProperty("User-Agent", SyncSettingsStore.USER_AGENT)
                    connection.setRequestProperty("X-Device-Id", deviceId)
                    connection.setRequestProperty("Authorization", "Bearer $token")
                    connection.setRequestProperty("Accept", "application/json")
                    val code = connection.responseCode
                    val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                    stream?.use { input ->
                        val buffer = ByteArray(1024)
                        var total = 0
                        while (total < 16 * 1024) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            total += read
                        }
                    }
                    when {
                        code in 200..299 -> getString(R.string.settings_test_ok, code)
                        code == HttpURLConnection.HTTP_UNAUTHORIZED ->
                            getString(R.string.settings_test_unauthorized)
                        else -> getString(R.string.settings_test_http, code)
                    }
                } finally {
                    connection.disconnect()
                }
            } catch (t: Throwable) {
                val message = (t.message ?: t.javaClass.simpleName).take(120)
                getString(R.string.settings_test_error, message)
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                testing = false
                testButton.isEnabled = true
                testButton.alpha = 1f
                AlertDialog.Builder(this)
                    .setTitle(R.string.settings_test_title)
                    .setMessage(result)
                    .setPositiveButton(android.R.string.ok, null)
                    .show()
            }
        }.start()
    }

    private fun confirmResend() {
        AlertDialog.Builder(this)
            .setTitle(R.string.settings_resend_title)
            .setMessage(R.string.settings_resend_message)
            .setPositiveButton(R.string.settings_resend_confirm) { _, _ -> resendAll() }
            .setNegativeButton(R.string.settings_cancel, null)
            .show()
    }

    private fun resendAll() {
        val appContext = applicationContext
        Thread {
            DbHelper.get(appContext).resetSyncState()
            val settings = SyncSettingsStore.load(appContext)
            SyncScheduler.reschedule(appContext)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                Toast.makeText(
                    this,
                    if (settings.enabled) R.string.settings_resend_done
                    else R.string.settings_resend_done_disabled,
                    Toast.LENGTH_SHORT
                ).show()
                refreshStatus()
            }
        }.start()
    }

    private fun refreshStatus() {
        val appContext = applicationContext
        Thread {
            val settings = SyncSettingsStore.load(appContext)
            val status = SyncSettingsStore.status(appContext)
            val db = DbHelper.get(appContext)
            val pendingLocations = db.countPendingLocations()
            val pendingNotifications = db.countPendingNotifications()
            val pendingPhotos = db.countPendingPhotos()
            val text = buildString {
                append(getString(if (settings.enabled) R.string.sync_active_label else R.string.sync_disabled))
                append('\n')
                append(getString(R.string.sync_capture_interval_format, settings.captureIntervalMinutes))
                append('\n')
                append(getString(R.string.sync_collection_interval_format, settings.collectionIntervalMinutes))
                append('\n')
                append(getString(R.string.sync_interval_format, settings.syncIntervalMinutes))
                append('\n')
                when {
                    status.lastError != null -> append(getString(R.string.sync_last_error, status.lastError))
                    status.lastSuccessAt != null -> append(
                        SyncText.lastOk(
                            this@SettingsActivity,
                            timeFormat.format(Date(status.lastSuccessAt)),
                            status.lastLocations,
                            status.lastNotifications
                        )
                    )
                    else -> append(getString(R.string.sync_no_attempt))
                }
                append('\n')
                append(SyncText.pending(this@SettingsActivity, pendingLocations, pendingNotifications))
                append('\n')
                append(getString(R.string.sync_photos_pending_format, pendingPhotos))
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                settingsSyncStatus.text = text
            }
        }.start()
    }

    companion object {
        private const val REQUEST_CAMERA = 2001
    }
}
