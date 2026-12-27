package com.marco.tracker

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.View
import android.widget.ImageButton
import android.widget.ListView
import android.widget.TextView

class LocationHistoryActivity : Activity() {

    private lateinit var listView: ListView
    private lateinit var emptyView: View
    private lateinit var emptyTitle: TextView
    private lateinit var emptySubtitle: TextView
    private lateinit var subtitle: TextView
    private lateinit var filterBar: FilterBar
    private lateinit var mapButton: ImageButton
    private var generation = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_list)
        findViewById<ImageButton>(R.id.backButton).setOnClickListener { finish() }
        findViewById<TextView>(R.id.toolbarTitle).text = getString(R.string.title_locations)
        subtitle = findViewById(R.id.toolbarSubtitle)
        listView = findViewById(R.id.listView)
        emptyView = findViewById(R.id.emptyView)
        emptyTitle = findViewById(R.id.emptyTitle)
        emptySubtitle = findViewById(R.id.emptySubtitle)
        listView.selector = ColorDrawable(Color.TRANSPARENT)
        filterBar = FilterBar(this, showApp = false, showSearch = false) { reload() }
        filterBar.restore(savedInstanceState)
        mapButton = findViewById(R.id.mapButton)
        mapButton.visibility = View.VISIBLE
        mapButton.isEnabled = false
        mapButton.alpha = 0.4f
        mapButton.setOnClickListener { openMapForFilter() }
        listView.setOnItemClickListener { _, _, position, _ ->
            val record = (listView.adapter as? LocationAdapter)?.getItem(position) ?: return@setOnItemClickListener
            startActivity(
                Intent(this, LocationMapActivity::class.java)
                    .putExtra(LocationMapActivity.EXTRA_LOCATION_ID, record.id)
            )
        }
    }

    private fun openMapForFilter() {
        val range = filterBar.currentRange()
        val intent = Intent(this, LocationMapActivity::class.java)
        if (range != null) {
            intent.putExtra(LocationMapActivity.EXTRA_FROM, range.first)
            intent.putExtra(LocationMapActivity.EXTRA_TO, range.second)
        }
        startActivity(intent)
    }

    override fun onResume() {
        super.onResume()
        reload()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        filterBar.save(outState)
    }

    override fun onDestroy() {
        filterBar.release()
        super.onDestroy()
    }

    private fun reload() {
        val range = filterBar.currentRange()
        val filtered = range != null
        val gen = ++generation
        val appContext = applicationContext
        Thread {
            val db = DbHelper.get(appContext)
            val rows = db.filteredLocations(range?.first, range?.second)
            val total = db.countLocations()
            runOnUiThread {
                if (isFinishing || isDestroyed || gen != generation) return@runOnUiThread
                subtitle.text = if (filtered) {
                    resources.getQuantityString(R.plurals.locations_filtered_count, total, rows.size, total)
                } else {
                    resources.getQuantityString(R.plurals.locations_count, total, total)
                }
                emptyTitle.text = getString(
                    if (filtered) R.string.empty_filtered_title else R.string.empty_locations
                )
                emptySubtitle.text = getString(
                    if (filtered) R.string.empty_filtered_locations_sub else R.string.empty_locations_sub
                )
                listView.adapter = LocationAdapter(this, rows)
                listView.emptyView = emptyView
                mapButton.isEnabled = rows.isNotEmpty()
                mapButton.alpha = if (rows.isNotEmpty()) 1f else 0.4f
            }
        }.start()
    }
}
