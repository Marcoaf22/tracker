package com.marco.tracker

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.ImageButton
import android.widget.ListView
import android.widget.TextView

class RemoteLocationsActivity : Activity() {

    private lateinit var listView: ListView
    private lateinit var toolbarSubtitle: TextView
    private lateinit var emptyView: View
    private lateinit var emptyTitle: TextView
    private lateinit var emptySubtitle: TextView

    private var loading = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_remote_list)
        val deviceId = DeviceDetailActivity.deviceId(intent)
        val displayName = DeviceDetailActivity.displayName(intent).ifBlank { deviceId }
        if (deviceId.isBlank()) {
            finish()
            return
        }
        listView = findViewById(R.id.remoteListView)
        toolbarSubtitle = findViewById(R.id.toolbarSubtitle)
        emptyView = findViewById(R.id.emptyView)
        emptyTitle = findViewById(R.id.emptyTitle)
        emptySubtitle = findViewById(R.id.emptySubtitle)
        findViewById<ImageButton>(R.id.backButton).setOnClickListener { finish() }
        findViewById<TextView>(R.id.toolbarTitle).setText(R.string.title_locations)
        toolbarSubtitle.text = displayName
        listView.setOnItemClickListener { _, _, position, _ ->
            val record = (listView.adapter as? LocationAdapter)?.getItem(position)
                ?: return@setOnItemClickListener
            startActivity(
                RemoteMapActivity.newIntent(this, deviceId, displayName)
                    .putExtra(RemoteMapActivity.EXTRA_LOCATION_ID, record.id)
            )
        }
        load(deviceId)
    }

    private fun load(deviceId: String) {
        if (loading) return
        loading = true
        toolbarSubtitle.setText(R.string.count_loading)
        val appContext = applicationContext
        Thread {
            val result = RemoteApi.loadLocations(appContext, deviceId)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                loading = false
                when (result) {
                    is RemoteResult.Success -> {
                        val rows = result.value
                        toolbarSubtitle.text = resources.getQuantityString(
                            R.plurals.locations_count,
                            rows.size,
                            rows.size
                        )
                        if (rows.isEmpty()) {
                            listView.adapter = null
                            emptyTitle.setText(R.string.empty_locations)
                            emptySubtitle.setText(R.string.receiver_remote_empty_locations_sub)
                            emptyView.visibility = View.VISIBLE
                        } else {
                            emptyView.visibility = View.GONE
                            listView.adapter = LocationAdapter(this, rows)
                        }
                    }
                    is RemoteResult.Error -> {
                        toolbarSubtitle.setText(R.string.receiver_empty_error_title)
                        listView.adapter = null
                        emptyTitle.setText(R.string.receiver_empty_error_title)
                        emptySubtitle.text = result.message
                        emptyView.visibility = View.VISIBLE
                    }
                }
            }
        }.start()
    }

    companion object {
        fun newIntent(context: Context, deviceId: String, displayName: String): Intent =
            Intent(context, RemoteLocationsActivity::class.java)
                .putExtra("remote_device_id", deviceId)
                .putExtra("remote_device_name", displayName)
    }
}
