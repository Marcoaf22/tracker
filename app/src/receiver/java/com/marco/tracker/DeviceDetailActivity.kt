package com.marco.tracker

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

class DeviceDetailActivity : Activity() {

    private lateinit var deviceId: String
    private lateinit var deviceName: String
    private lateinit var detailLastSeen: TextView
    private lateinit var detailCreated: TextView
    private lateinit var detailCounts: TextView
    private lateinit var detailLatest: TextView
    private lateinit var detailContext: TextView

    private var loading = false
    private val timeFormat = SimpleDateFormat("d MMM yyyy · HH:mm", Locale.getDefault())
    private val pointTimeFormat = SimpleDateFormat("d MMM yyyy · HH:mm:ss", Locale.getDefault())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_device_detail)
        deviceId = intent.getStringExtra(EXTRA_DEVICE_ID).orEmpty()
        deviceName = intent.getStringExtra(EXTRA_DISPLAY_NAME).orEmpty()
        if (deviceId.isBlank()) {
            finish()
            return
        }

        detailLastSeen = findViewById(R.id.detailLastSeen)
        detailCreated = findViewById(R.id.detailCreated)
        detailCounts = findViewById(R.id.detailCounts)
        detailLatest = findViewById(R.id.detailLatest)
        detailContext = findViewById(R.id.detailContext)
        findViewById<ImageButton>(R.id.backButton).setOnClickListener { finish() }

        val title = if (deviceName.isBlank()) deviceId else deviceName
        findViewById<TextView>(R.id.detailTitle).text = title
        findViewById<TextView>(R.id.detailSubtitle).text =
            getString(R.string.receiver_detail_id_format, deviceId)

        findViewById<View>(R.id.detailMapButton).setOnClickListener {
            startActivity(RemoteMapActivity.newIntent(this, deviceId, title))
        }
        findViewById<View>(R.id.detailLocationsButton).setOnClickListener {
            startActivity(RemoteLocationsActivity.newIntent(this, deviceId, title))
        }
        findViewById<View>(R.id.detailNotificationsButton).setOnClickListener {
            startActivity(RemoteNotificationsActivity.newIntent(this, deviceId, title))
        }
        findViewById<View>(R.id.detailPhotosButton).setOnClickListener {
            startActivity(RemotePhotosActivity.newIntent(this, deviceId, title))
        }
        findViewById<View>(R.id.detailUsageButton).setOnClickListener {
            startActivity(RemoteUsageActivity.newIntent(this, deviceId, title))
        }
        findViewById<View>(R.id.detailCallsButton).setOnClickListener {
            startActivity(RemoteCallsActivity.newIntent(this, deviceId, title))
        }
        findViewById<View>(R.id.detailContactsButton).setOnClickListener {
            startActivity(RemoteContactsActivity.newIntent(this, deviceId, title))
        }
        findViewById<View>(R.id.detailContextButton).setOnClickListener {
            startActivity(RemoteContextActivity.newIntent(this, deviceId, title))
        }
        findViewById<View>(R.id.detailConfigButton).setOnClickListener {
            startActivity(RemoteDeviceConfigActivity.newIntent(this, deviceId, title))
        }
    }

    override fun onResume() {
        super.onResume()
        loadDetail()
    }

    private fun loadDetail() {
        if (loading) return
        loading = true
        detailLastSeen.setText(R.string.count_loading)
        detailCreated.text = ""
        detailCounts.text = ""
        detailLatest.setText(R.string.count_loading)
        detailContext.text = ""
        val appContext = applicationContext
        val targetId = deviceId
        Thread {
            val result = RemoteApi.loadDevices(appContext)
            val contextResult = RemoteApi.loadContext(
                appContext,
                targetId,
                RemoteQuery(limit = 1)
            )
            val latestContext = (contextResult as? RemoteResult.Success)?.value?.items?.firstOrNull()
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                loading = false
                when (result) {
                    is RemoteResult.Success -> {
                        val device = result.value.firstOrNull { it.deviceId == targetId }
                        if (device == null) {
                            showError(getString(R.string.remote_error_device_not_found))
                        } else {
                            renderDevice(device, latestContext)
                        }
                    }
                    is RemoteResult.Error -> showError(result.message)
                }
            }
        }.start()
    }

    private fun renderDevice(device: RemoteDevice, latestContext: DeviceContextRow?) {
        detailLastSeen.text = if (device.lastSeenAt > 0L) {
            getString(
                R.string.receiver_detail_last_seen,
                timeFormat.format(Date(device.lastSeenAt))
            )
        } else {
            getString(R.string.receiver_device_never_seen)
        }
        detailCreated.text = if (device.createdAt > 0L) {
            getString(
                R.string.receiver_detail_created,
                timeFormat.format(Date(device.createdAt))
            )
        } else {
            ""
        }
        detailCounts.text = getString(
            R.string.receiver_counts_with_photos_format,
            resources.getQuantityString(
                R.plurals.receiver_locations_qty,
                device.locations,
                device.locations
            ),
            resources.getQuantityString(
                R.plurals.receiver_notifications_qty,
                device.notifications,
                device.notifications
            ),
            resources.getQuantityString(
                R.plurals.receiver_photos_qty,
                device.photos,
                device.photos
            )
        )
        val latest = device.latestLocation
        detailLatest.text = if (latest == null) {
            getString(R.string.receiver_detail_no_latest)
        } else {
            formatLatest(latest)
        }
        detailContext.text = if (latestContext == null) {
            ""
        } else {
            formatContext(latestContext)
        }
    }

    private fun transportLabel(transport: String?): String = when (transport) {
        "wifi" -> getString(R.string.transport_wifi)
        "cellular" -> getString(R.string.transport_cellular)
        "ethernet" -> getString(R.string.transport_ethernet)
        "vpn" -> getString(R.string.transport_vpn)
        "bluetooth" -> getString(R.string.transport_bluetooth)
        "none" -> getString(R.string.transport_none)
        null -> getString(R.string.context_no_network)
        else -> getString(R.string.transport_other)
    }

    private fun formatContext(row: DeviceContextRow): String {
        val battery = if (row.batteryPct != null) {
            getString(R.string.battery_format, row.batteryPct)
        } else {
            getString(R.string.battery_unknown)
        }
        val charge = getString(if (row.charging) R.string.state_charging else R.string.state_not_charging)
        val parts = ArrayList<String>()
        parts.add(battery)
        parts.add(charge)
        val ssid = row.ssid
        if (!ssid.isNullOrBlank()) {
            parts.add(getString(R.string.context_ssid_format, transportLabel(row.transport), ssid))
        } else {
            parts.add(transportLabel(row.transport))
        }
        row.publicIp?.takeIf { it.isNotBlank() }?.let {
            parts.add(getString(R.string.context_ip_format, it))
        }
        parts.add(timeFormat.format(Date(row.ts)))
        return getString(R.string.receiver_detail_last_context, parts.joinToString(" · "))
    }

    private fun formatLatest(latest: LocationRecord): String {
        val coords = getString(R.string.coords_format, latest.lat, latest.lon)
        val time = pointTimeFormat.format(Date(latest.ts))
        val parts = ArrayList<String>()
        latest.accuracy?.let {
            parts.add(getString(R.string.accuracy_format, it.roundToInt()))
        }
        parts.add(latest.provider ?: "gps")
        return buildString {
            append(coords)
            append('\n')
            append(time)
            append("  ·  ")
            append(parts.joinToString("  ·  "))
        }
    }

    private fun showError(message: String) {
        detailLastSeen.text = message
        detailCreated.text = ""
        detailCounts.text = ""
        detailLatest.setText(R.string.receiver_detail_no_latest)
        detailContext.text = ""
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    companion object {
        private const val EXTRA_DEVICE_ID = "remote_device_id"
        private const val EXTRA_DISPLAY_NAME = "remote_device_name"

        fun newIntent(context: Context, deviceId: String, displayName: String): Intent =
            Intent(context, DeviceDetailActivity::class.java)
                .putExtra(EXTRA_DEVICE_ID, deviceId)
                .putExtra(EXTRA_DISPLAY_NAME, displayName)

        fun deviceId(intent: Intent): String = intent.getStringExtra(EXTRA_DEVICE_ID).orEmpty()

        fun displayName(intent: Intent): String =
            intent.getStringExtra(EXTRA_DISPLAY_NAME).orEmpty()
    }
}
