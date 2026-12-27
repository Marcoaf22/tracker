package com.marco.tracker

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.preference.PreferenceManager
import android.widget.TextView
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

class MapRenderer(
    private val activity: Activity,
    private val mapView: MapView,
    private val subtitle: TextView,
    private val mapInfo: TextView
) {

    private val timeFormat = SimpleDateFormat("d MMM yyyy · HH:mm:ss", Locale.getDefault())

    fun setup() {
        mapView.setTileSource(TileSourceFactory.MAPNIK)
        mapView.setMultiTouchControls(true)
        mapView.setBuiltInZoomControls(false)
        mapView.setHorizontalMapRepetitionEnabled(false)
        mapView.setVerticalMapRepetitionEnabled(false)
    }

    fun showSingle(record: LocationRecord) {
        subtitle.setText(R.string.map_subtitle_single)
        mapView.overlays.clear()
        val point = GeoPoint(record.lat, record.lon)
        val marker = Marker(mapView).apply {
            position = point
            title = activity.getString(R.string.map_point)
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
            setDefaultIcon()
        }
        mapView.overlays.add(marker)
        mapView.controller.setZoom(17.0)
        mapView.controller.setCenter(point)
        mapView.invalidate()
        mapInfo.text = formatPointInfo(record)
    }

    fun showAll(rows: List<LocationRecord>) {
        mapView.overlays.clear()
        if (rows.isEmpty()) {
            subtitle.setText(R.string.map_subtitle_empty)
            mapInfo.setText(R.string.map_info_empty)
            mapView.controller.setZoom(4.0)
            mapView.controller.setCenter(GeoPoint(0.0, 0.0))
            mapView.invalidate()
            return
        }
        val ordered = rows.sortedBy { it.ts }
        subtitle.text = activity.getString(R.string.map_subtitle_all, ordered.size)
        val points = ordered.map { GeoPoint(it.lat, it.lon) }
        if (ordered.size == 1) {
            val marker = Marker(mapView).apply {
                position = points.first()
                title = activity.getString(R.string.map_point)
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                setDefaultIcon()
            }
            mapView.overlays.add(marker)
            mapView.controller.setZoom(17.0)
            mapView.controller.setCenter(points.first())
        } else {
            val polyline = Polyline(mapView).apply {
                setPoints(points)
                outlinePaint.color = Color.parseColor("#1E3A8A")
                outlinePaint.strokeWidth = 6f
                outlinePaint.isAntiAlias = true
            }
            mapView.overlays.add(polyline)
            mapView.overlays.add(
                Marker(mapView).apply {
                    position = points.first()
                    title = activity.getString(R.string.map_start)
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                    setDefaultIcon()
                }
            )
            mapView.overlays.add(
                Marker(mapView).apply {
                    position = points.last()
                    title = activity.getString(R.string.map_end)
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                    setDefaultIcon()
                }
            )
            val bounds = BoundingBox.fromGeoPoints(points)
            val center = bounds.center
            val lonSpan = maxOf(bounds.longitudeSpan, MIN_FIT_LON_SPAN)
            val latSpan = maxOf(bounds.latitudeSpan, MIN_FIT_LAT_SPAN)
            val fitBounds = BoundingBox(
                center.latitude + latSpan / 2,
                center.longitude + lonSpan / 2,
                center.latitude - latSpan / 2,
                center.longitude - lonSpan / 2
            )
            mapView.controller.setCenter(center)
            mapView.post {
                mapView.zoomToBoundingBox(fitBounds, true, 80)
                mapView.invalidate()
            }
        }
        mapView.invalidate()
        mapInfo.text = activity.getString(
            R.string.map_info_all,
            ordered.size,
            timeFormat.format(Date(ordered.first().ts)),
            timeFormat.format(Date(ordered.last().ts))
        )
    }

    private fun formatPointInfo(record: LocationRecord): String {
        val parts = ArrayList<String>()
        record.accuracy?.let { parts.add(activity.getString(R.string.accuracy_format, it.roundToInt())) }
        record.altitude?.let { parts.add(activity.getString(R.string.altitude_format, it.roundToInt())) }
        record.speed?.let {
            parts.add(String.format(Locale.getDefault(), activity.getString(R.string.speed_format), it * 3.6))
        }
        parts.add(record.provider ?: "gps")
        return activity.getString(
            R.string.map_info_single,
            timeFormat.format(Date(record.ts)),
            activity.getString(R.string.coords_format, record.lat, record.lon),
            parts.joinToString("  ·  ")
        )
    }

    companion object {
        private const val MIN_FIT_LON_SPAN = 0.006
        private const val MIN_FIT_LAT_SPAN = 0.004

        fun configureOsmdroid(context: Context) {
            val appContext = context.applicationContext
            val config = Configuration.getInstance()
            config.load(appContext, PreferenceManager.getDefaultSharedPreferences(appContext))
            val baseDir = File(appContext.filesDir, "osmdroid").apply { mkdirs() }
            val tileCache = File(baseDir, "tiles").apply { mkdirs() }
            config.setOsmdroidBasePath(baseDir)
            config.setOsmdroidTileCache(tileCache)
            config.setUserAgentValue(SyncSettingsStore.USER_AGENT)
        }
    }
}
