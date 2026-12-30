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
    private lateinit var dateFilter: RemoteDateFilterBar
    private lateinit var footer: RemoteLoadMoreFooter
    private lateinit var pager: RemoteListPager<LocationRecord>

    private lateinit var deviceId: String
    private lateinit var displayName: String
    private val rows = ArrayList<LocationRecord>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_remote_list)
        deviceId = DeviceDetailActivity.deviceId(intent)
        displayName = DeviceDetailActivity.displayName(intent).ifBlank { deviceId }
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
                RemoteMapActivity.newIntent(this, deviceId, displayName, record)
            )
        }

        dateFilter = RemoteDateFilterBar(this, findViewById(R.id.dateFilterPanel))
        footer = RemoteLoadMoreFooter(findViewById(R.id.loadMoreFooter)) { pager.loadMore() }
        pager = RemoteListPager(
            activity = this,
            deviceId = deviceId,
            load = RemoteApi::loadLocations,
            onFirstLoading = {
                rows.clear()
                listView.adapter = null
                emptyView.visibility = View.GONE
                footer.hide()
                toolbarSubtitle.setText(R.string.count_loading)
            },
            onFirstSuccess = { page ->
                rows.clear()
                rows.addAll(page.items)
                if (rows.isEmpty()) {
                    listView.adapter = null
                    emptyTitle.setText(R.string.empty_locations)
                    emptySubtitle.setText(
                        if (dateFilter.isFiltered()) {
                            R.string.remote_empty_filtered_locations_sub
                        } else {
                            R.string.receiver_remote_empty_locations_sub
                        }
                    )
                    emptyView.visibility = View.VISIBLE
                    footer.hide()
                } else {
                    emptyView.visibility = View.GONE
                    listView.adapter = LocationAdapter(this, rows)
                    if (page.hasMore) footer.showReady() else footer.hide()
                }
                updateCount()
            },
            onFirstError = { message ->
                listView.adapter = null
                toolbarSubtitle.setText(R.string.receiver_empty_error_title)
                emptyTitle.setText(R.string.receiver_empty_error_title)
                emptySubtitle.text = message
                emptyView.visibility = View.VISIBLE
                footer.hide()
            },
            onMoreLoading = { footer.showLoading() },
            onMoreSuccess = { page ->
                rows.addAll(page.items)
                (listView.adapter as? LocationAdapter)?.notifyDataSetChanged()
                updateCount()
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
        dateFilter.save(outState)
    }

    private fun updateCount() {
        toolbarSubtitle.text = resources.getQuantityString(
            R.plurals.locations_count,
            rows.size,
            rows.size
        )
    }

    companion object {
        fun newIntent(context: Context, deviceId: String, displayName: String): Intent =
            Intent(context, RemoteLocationsActivity::class.java)
                .putExtra("remote_device_id", deviceId)
                .putExtra("remote_device_name", displayName)
    }
}
