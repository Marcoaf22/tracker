package com.marco.tracker

import android.app.Activity
import android.os.Bundle
import android.widget.ImageButton
import android.widget.TextView
import org.osmdroid.views.MapView

class LocationMapActivity : Activity() {

    private lateinit var mapView: MapView
    private lateinit var subtitle: TextView
    private lateinit var mapInfo: TextView
    private lateinit var renderer: MapRenderer

    private var from: Long? = null
    private var to: Long? = null
    private var locationId: Long? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MapRenderer.configureOsmdroid(this)
        setContentView(R.layout.activity_map)
        findViewById<ImageButton>(R.id.backButton).setOnClickListener { finish() }
        subtitle = findViewById(R.id.toolbarSubtitle)
        mapInfo = findViewById(R.id.mapInfo)
        mapView = findViewById(R.id.mapView)
        renderer = MapRenderer(this, mapView, subtitle, mapInfo)
        renderer.setup()

        val intent = intent
        locationId = if (intent.hasExtra(EXTRA_LOCATION_ID)) {
            intent.getLongExtra(EXTRA_LOCATION_ID, 0L).takeIf { it > 0L }
        } else {
            null
        }
        from = if (intent.hasExtra(EXTRA_FROM)) intent.getLongExtra(EXTRA_FROM, 0L) else null
        to = if (intent.hasExtra(EXTRA_TO)) intent.getLongExtra(EXTRA_TO, 0L) else null

        subtitle.setText(R.string.count_loading)
        mapInfo.text = getString(R.string.count_loading)
        loadData()
    }

    private fun loadData() {
        val appContext = applicationContext
        val id = locationId
        val rangeFrom = from
        val rangeTo = to
        Thread {
            val db = DbHelper.get(appContext)
            if (id != null) {
                val record = db.locationById(id)
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    if (record == null) {
                        subtitle.setText(R.string.map_subtitle_empty)
                        mapInfo.setText(R.string.map_not_found)
                    } else {
                        renderer.showSingle(record)
                    }
                }
            } else {
                val rows = db.filteredLocations(rangeFrom, rangeTo)
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    renderer.showAll(rows)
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
        const val EXTRA_FROM = "map_from"
        const val EXTRA_TO = "map_to"
        const val EXTRA_LOCATION_ID = "map_location_id"
    }
}
