package com.marco.tracker

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.ImageButton
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast

class RemoteDeviceConfigActivity : Activity() {

    private lateinit var deviceId: String
    private lateinit var editCaptureInterval: EditText
    private lateinit var editCollectionInterval: EditText
    private lateinit var editSyncInterval: EditText
    private lateinit var editPhotoInterval: EditText
    private lateinit var radioPhotoCamera: RadioGroup
    private lateinit var radioCameraBoth: RadioButton
    private lateinit var radioCameraBack: RadioButton
    private lateinit var radioCameraFront: RadioButton
    private lateinit var saveButton: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_remote_config)
        deviceId = DeviceDetailActivity.deviceId(intent)
        val displayName = DeviceDetailActivity.displayName(intent).ifBlank { deviceId }
        if (deviceId.isBlank()) {
            finish()
            return
        }

        findViewById<ImageButton>(R.id.backButton).setOnClickListener { finish() }
        findViewById<TextView>(R.id.configSubtitle).text = displayName
        editCaptureInterval = findViewById(R.id.editCaptureInterval)
        editCollectionInterval = findViewById(R.id.editCollectionInterval)
        editSyncInterval = findViewById(R.id.editSyncInterval)
        editPhotoInterval = findViewById(R.id.editPhotoInterval)
        radioPhotoCamera = findViewById(R.id.radioPhotoCamera)
        radioCameraBoth = findViewById(R.id.radioCameraBoth)
        radioCameraBack = findViewById(R.id.radioCameraBack)
        radioCameraFront = findViewById(R.id.radioCameraFront)
        saveButton = findViewById(R.id.saveConfigButton)

        saveButton.setOnClickListener { save() }
        load()
    }

    private fun load() {
        val appContext = applicationContext
        val targetId = deviceId
        saveButton.isEnabled = false
        saveButton.alpha = 0.5f
        Thread {
            val result = RemoteApi.loadDeviceConfig(appContext, targetId)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                saveButton.isEnabled = true
                saveButton.alpha = 1f
                when (result) {
                    is RemoteResult.Success -> applyToForm(result.value)
                    is RemoteResult.Error -> Toast.makeText(this, result.message, Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun applyToForm(cfg: RemotePhotoConfig) {
        editCaptureInterval.setText(cfg.captureIntervalMinutes?.toString().orEmpty())
        editCollectionInterval.setText(cfg.collectionIntervalMinutes?.toString().orEmpty())
        editSyncInterval.setText(cfg.syncIntervalMinutes?.toString().orEmpty())
        editPhotoInterval.setText(cfg.photoIntervalMinutes?.toString().orEmpty())
        when (cfg.photoCamera) {
            SyncSettingsStore.CAMERA_FRONT -> radioCameraFront.isChecked = true
            SyncSettingsStore.CAMERA_BACK -> radioCameraBack.isChecked = true
            else -> radioCameraBoth.isChecked = true
        }
    }

    private fun parseOptionalInterval(field: EditText, errorRes: Int): Pair<Boolean, Int?> {
        val raw = field.text.toString().trim()
        if (raw.isEmpty()) return true to null
        val value = raw.toIntOrNull()
        if (value == null || value < 1 || value > 1440) {
            val msg = getString(errorRes, 1, 1440)
            field.error = msg
            field.requestFocus()
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
            return false to null
        }
        return true to value
    }

    private fun save() {
        val (okCap, capVal) = parseOptionalInterval(editCaptureInterval, R.string.settings_error_capture_interval)
        if (!okCap) return
        val (okCollection, collectionVal) = parseOptionalInterval(
            editCollectionInterval,
            R.string.settings_error_collection_interval
        )
        if (!okCollection) return
        val (okSync, syncVal) = parseOptionalInterval(editSyncInterval, R.string.settings_error_interval)
        if (!okSync) return
        val (okPhoto, photoVal) = parseOptionalInterval(editPhotoInterval, R.string.settings_error_photo_interval)
        if (!okPhoto) return

        val camera = when (radioPhotoCamera.checkedRadioButtonId) {
            R.id.radioCameraFront -> SyncSettingsStore.CAMERA_FRONT
            R.id.radioCameraBack -> SyncSettingsStore.CAMERA_BACK
            else -> SyncSettingsStore.CAMERA_BOTH
        }
        val patch = RemotePhotoConfig(
            captureIntervalMinutes = capVal,
            collectionIntervalMinutes = collectionVal,
            syncIntervalMinutes = syncVal,
            photoIntervalMinutes = photoVal,
            photoCamera = camera,
            configUpdatedAt = null
        )

        val appContext = applicationContext
        val targetId = deviceId
        saveButton.isEnabled = false
        saveButton.alpha = 0.5f
        Thread {
            val result = RemoteApi.updateDeviceConfig(appContext, targetId, patch)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                saveButton.isEnabled = true
                saveButton.alpha = 1f
                when (result) {
                    is RemoteResult.Success -> {
                        applyToForm(result.value)
                        Toast.makeText(this, R.string.remote_config_saved, Toast.LENGTH_LONG).show()
                    }
                    is RemoteResult.Error -> Toast.makeText(this, result.message, Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    companion object {
        fun newIntent(context: Context, deviceId: String, displayName: String): Intent =
            Intent(context, RemoteDeviceConfigActivity::class.java)
                .putExtra("remote_device_id", deviceId)
                .putExtra("remote_device_name", displayName)
    }
}
