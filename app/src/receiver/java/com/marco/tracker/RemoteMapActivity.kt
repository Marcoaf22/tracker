package com.marco.tracker

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.ImageButton
import android.widget.TextView
import org.osmdroid.views.MapView

class RemoteMapActivity : Activity() {

    private lateinit var mapView: MapView
    private lateinit var subtitle: TextView
    private lateinit var mapInfo: TextView
    private lateinit var renderer: MapRenderer
    private lateinit var deviceId: String
    private var loading = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MapRenderer.configureOsmdroid(this)
        setContentView(R.layout.activity_map)
        mapView = findViewById(R.id.mapView)
        subtitle = findViewById(R.id.toolbarSubtitle)
        mapInfo = findViewById(R.id.mapInfo)
        deviceId = DeviceDetailActivity.deviceId(intent)
        val displayName = DeviceDetailActivity.displayName(intent).ifBlank { deviceId }
        if (deviceId.isBlank()) {
            finish()
            return
        }
        findViewById<ImageButton>(R.id.backButton).setOnClickListener { finish() }
        findViewById<TextView>(R.id.toolbarTitle).setText(R.string.receiver_map_title)
        subtitle.text = displayName
        renderer = MapRenderer(this, mapView, subtitle, mapInfo)
        renderer.setup()
        load()
    }

    private fun load() {
        if (loading) return
        loading = true
        subtitle.setText(R.string.count_loading)
        mapInfo.setText(R.string.count_loading)
        val appContext = applicationContext
        val targetId = deviceId
        Thread {
            val result = RemoteApi.loadLocations(appContext, targetId)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                loading = false
                when (result) {
                    is RemoteResult.Success -> renderer.showAll(result.value)
                    is RemoteResult.Error -> {
                        renderer.showAll(emptyList())
                        subtitle.setText(R.string.receiver_empty_error_title)
                        mapInfo.text = result.message
                    }
                }
            }
        }.start()
    }

    override fun onResume() {
        super.onResume()
        mapView.onResume()
    }

    override fun onPause() {
        mapView.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        mapView.onDetach()
        super.onDestroy()
    }

    companion object {
        fun newIntent(context: Context, deviceId: String, displayName: String): Intent =
            Intent(context, RemoteMapActivity::class.java)
                .putExtra("remote_device_id", deviceId)
                .putExtra("remote_device_name", displayName)
    }
}
