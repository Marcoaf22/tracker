package com.marco.tracker

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast

class ReceiverActivity : Activity() {

    private lateinit var listView: ListView
    private lateinit var subtitle: TextView
    private lateinit var refreshButton: ImageButton
    private lateinit var emptyView: LinearLayout
    private lateinit var emptyTitle: TextView
    private lateinit var emptySubtitle: TextView
    private lateinit var emptyRetryButton: TextView
    private lateinit var emptySettingsButton: TextView

    private var loading = false
    private var hasItems = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_receiver)
        listView = findViewById(R.id.deviceList)
        subtitle = findViewById(R.id.receiverSubtitle)
        refreshButton = findViewById(R.id.refreshButton)
        emptyView = findViewById(R.id.emptyView)
        emptyTitle = findViewById(R.id.emptyTitle)
        emptySubtitle = findViewById(R.id.emptySubtitle)
        emptyRetryButton = findViewById(R.id.emptyRetryButton)
        emptySettingsButton = findViewById(R.id.emptySettingsButton)

        refreshButton.setOnClickListener { refresh() }
        findViewById<View>(R.id.settingsButton).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        emptyRetryButton.setOnClickListener { refresh() }
        emptySettingsButton.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        listView.setOnItemClickListener { _, _, position, _ ->
            val device = listView.adapter?.getItem(position) as? RemoteDevice ?: return@setOnItemClickListener
            startActivity(
                DeviceDetailActivity.newIntent(this, device.deviceId, device.displayName)
            )
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        if (loading) return
        loading = true
        refreshButton.isEnabled = false
        refreshButton.alpha = 0.5f
        subtitle.setText(R.string.receiver_subtitle_loading)
        val appContext = applicationContext
        Thread {
            val result = RemoteApi.loadDevices(appContext)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                loading = false
                refreshButton.isEnabled = true
                refreshButton.alpha = 1f
                when (result) {
                    is RemoteResult.Success -> showDevices(result.value)
                    is RemoteResult.Error -> showError(result.message)
                }
            }
        }.start()
    }

    private fun showDevices(devices: List<RemoteDevice>) {
        hasItems = devices.isNotEmpty()
        subtitle.text = resources.getQuantityString(
            R.plurals.receiver_devices_count,
            devices.size,
            devices.size
        )
        listView.adapter = RemoteDeviceAdapter(this, devices)
        if (devices.isEmpty()) {
            showEmpty(
                getString(R.string.receiver_empty_title),
                getString(R.string.receiver_empty_sub),
                showSettings = true
            )
        } else {
            emptyView.visibility = View.GONE
        }
    }

    private fun showError(message: String) {
        if (hasItems) {
            subtitle.setText(R.string.receiver_empty_error_title)
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
            return
        }
        subtitle.setText(R.string.receiver_empty_error_title)
        showEmpty(
            getString(R.string.receiver_empty_error_title),
            message,
            showSettings = true
        )
    }

    private fun showEmpty(title: String, message: String, showSettings: Boolean) {
        emptyTitle.text = title
        emptySubtitle.text = message
        emptyRetryButton.visibility = View.VISIBLE
        emptySettingsButton.visibility = if (showSettings) View.VISIBLE else View.GONE
        emptyView.visibility = View.VISIBLE
    }
}
