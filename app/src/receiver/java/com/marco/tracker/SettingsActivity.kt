package com.marco.tracker

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.Toast

class SettingsActivity : Activity() {

    private lateinit var editBaseUrl: EditText
    private lateinit var editToken: EditText
    private lateinit var saveButton: View
    private lateinit var testButton: View
    private var testing = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        editBaseUrl = findViewById(R.id.editBaseUrl)
        editToken = findViewById(R.id.editToken)
        saveButton = findViewById(R.id.settingsSaveButton)
        testButton = findViewById(R.id.settingsTestButton)
        findViewById<View>(R.id.backButton).setOnClickListener { finish() }

        val settings = SyncSettingsStore.load(this)
        editBaseUrl.setText(settings.baseUrl)
        editToken.setText(settings.token)
        saveButton.setOnClickListener { save() }
        testButton.setOnClickListener { testConnection() }
    }

    private fun validate(): Pair<String, String>? {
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
        return SyncSettingsStore.normalizeBaseUrl(rawUrl) to token
    }

    private fun save() {
        val (url, token) = validate() ?: return
        val current = SyncSettingsStore.load(this)
        SyncSettingsStore.save(
            this,
            current.copy(baseUrl = url, token = token)
        )
        editBaseUrl.setText(url)
        editToken.setText(token)
        Toast.makeText(this, R.string.settings_saved, Toast.LENGTH_SHORT).show()
    }

    private fun testConnection() {
        if (testing) return
        val (url, token) = validate() ?: return
        testing = true
        testButton.isEnabled = false
        testButton.alpha = 0.5f
        Toast.makeText(this, R.string.settings_test_running, Toast.LENGTH_SHORT).show()
        val appContext = applicationContext
        Thread {
            val result = RemoteApi.testConnection(appContext, url, token)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                testing = false
                testButton.isEnabled = true
                testButton.alpha = 1f
                val message = when (result) {
                    is RemoteResult.Success ->
                        getString(R.string.settings_test_ok, result.value)
                    is RemoteResult.Error -> when (result.code) {
                        null -> getString(R.string.settings_test_error, result.message)
                        else -> result.message
                    }
                }
                AlertDialog.Builder(this)
                    .setTitle(R.string.settings_test_title)
                    .setMessage(message)
                    .setPositiveButton(android.R.string.ok, null)
                    .show()
            }
        }.start()
    }
}
