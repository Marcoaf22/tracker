package com.marco.tracker

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.ImageButton
import android.widget.TextView
import org.osmdroid.views.MapView

class RemoteMapActivity : Activity() {

    private lateinit var mapView: MapView
    private lateinit var subtitle: TextView
    private lateinit var mapInfo: TextView
    private lateinit var renderer: MapRenderer
    private lateinit var deviceId: String
    private lateinit var dateFilter: RemoteDateFilterBar
    private lateinit var footer: RemoteLoadMoreFooter
    private lateinit var pager: RemoteListPager<LocationRecord>

    private val rows = ArrayList<LocationRecord>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MapRenderer.configureOsmdroid(this)
        setContentView(R.layout.activity_remote_map)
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

        val single = singleFromIntent()
        if (single != null) {
            findViewById<View>(R.id.dateFilterPanel).visibility = View.GONE
            findViewById<View>(R.id.loadMoreFooter).visibility = View.GONE
            renderer.showSingle(single)
            return
        }

        dateFilter = RemoteDateFilterBar(this, findViewById(R.id.dateFilterPanel))
        footer = RemoteLoadMoreFooter(findViewById(R.id.loadMoreFooter)) { pager.loadMore() }
        pager = RemoteListPager(
            activity = this,
            deviceId = deviceId,
            load = RemoteApi::loadLocations,
            onFirstLoading = {
                rows.clear()
                footer.hide()
                renderer.showAll(emptyList())
                subtitle.setText(R.string.count_loading)
                mapInfo.setText(R.string.count_loading)
            },
            onFirstSuccess = { page ->
                rows.clear()
                rows.addAll(page.items)
                renderer.showAll(rows)
                if (rows.isNotEmpty() && page.hasMore) footer.showReady() else footer.hide()
            },
            onFirstError = { message ->
                renderer.showAll(emptyList())
                subtitle.setText(R.string.receiver_empty_error_title)
                mapInfo.text = message
                footer.hide()
            },
            onMoreLoading = { footer.showLoading() },
            onMoreSuccess = { page ->
                rows.addAll(page.items)
                renderer.showAll(rows)
                if (page.hasMore) footer.showReady() else footer.hide()
            },
            onMoreError = { message -> footer.showError(message) }
        )
        dateFilter.onChanged = { pager.reload(dateFilter.currentRange()) }
        dateFilter.restore(savedInstanceState)
        pager.reload(dateFilter.currentRange())
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::dateFilter.isInitialized) dateFilter.save(outState)
    }

    override fun onResume() {
        super.onResume()
        mapView.onResume()
    }

    override fun onPause() {
        super.onPause()
        mapView.onPause()
    }

    override fun onDestroy() {
        mapView.onDetach()
        super.onDestroy()
    }

    private fun singleFromIntent(): LocationRecord? {
        if (!intent.getBooleanExtra(EXTRA_SINGLE, false)) return null
        if (!intent.hasExtra(EXTRA_SINGLE_LAT) || !intent.hasExtra(EXTRA_SINGLE_LON)) return null
        return LocationRecord(
            id = intent.getLongExtra(EXTRA_SINGLE_ID, 0L),
            ts = intent.getLongExtra(EXTRA_SINGLE_TS, 0L),
            lat = intent.getDoubleExtra(EXTRA_SINGLE_LAT, 0.0),
            lon = intent.getDoubleExtra(EXTRA_SINGLE_LON, 0.0),
            accuracy = if (intent.hasExtra(EXTRA_SINGLE_ACCURACY)) {
                intent.getDoubleExtra(EXTRA_SINGLE_ACCURACY, 0.0)
            } else {
                null
            },
            altitude = if (intent.hasExtra(EXTRA_SINGLE_ALTITUDE)) {
                intent.getDoubleExtra(EXTRA_SINGLE_ALTITUDE, 0.0)
            } else {
                null
            },
            speed = if (intent.hasExtra(EXTRA_SINGLE_SPEED)) {
                intent.getDoubleExtra(EXTRA_SINGLE_SPEED, 0.0)
            } else {
                null
            },
            provider = intent.getStringExtra(EXTRA_SINGLE_PROVIDER)
        )
    }

    companion object {
        private const val EXTRA_SINGLE = "map_single"
        private const val EXTRA_SINGLE_ID = "map_single_id"
        private const val EXTRA_SINGLE_TS = "map_single_ts"
        private const val EXTRA_SINGLE_LAT = "map_single_lat"
        private const val EXTRA_SINGLE_LON = "map_single_lon"
        private const val EXTRA_SINGLE_ACCURACY = "map_single_accuracy"
        private const val EXTRA_SINGLE_ALTITUDE = "map_single_altitude"
        private const val EXTRA_SINGLE_SPEED = "map_single_speed"
        private const val EXTRA_SINGLE_PROVIDER = "map_single_provider"

        fun newIntent(
            context: Context,
            deviceId: String,
            displayName: String,
            single: LocationRecord? = null
        ): Intent {
            val intent = Intent(context, RemoteMapActivity::class.java)
                .putExtra("remote_device_id", deviceId)
                .putExtra("remote_device_name", displayName)
            if (single != null) {
                intent.putExtra(EXTRA_SINGLE, true)
                intent.putExtra(EXTRA_SINGLE_ID, single.id)
                intent.putExtra(EXTRA_SINGLE_TS, single.ts)
                intent.putExtra(EXTRA_SINGLE_LAT, single.lat)
                intent.putExtra(EXTRA_SINGLE_LON, single.lon)
                single.accuracy?.let { intent.putExtra(EXTRA_SINGLE_ACCURACY, it) }
                single.altitude?.let { intent.putExtra(EXTRA_SINGLE_ALTITUDE, it) }
                single.speed?.let { intent.putExtra(EXTRA_SINGLE_SPEED, it) }
                single.provider?.let { intent.putExtra(EXTRA_SINGLE_PROVIDER, it) }
            }
            return intent
        }
    }
}
