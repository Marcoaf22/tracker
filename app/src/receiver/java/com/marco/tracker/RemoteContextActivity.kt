package com.marco.tracker

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageButton
import android.widget.ListView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class RemoteContextActivity : Activity() {

    private lateinit var listView: ListView
    private lateinit var toolbarSubtitle: TextView
    private lateinit var emptyView: View
    private lateinit var emptyTitle: TextView
    private lateinit var emptySubtitle: TextView
    private lateinit var dateFilter: RemoteDateFilterBar
    private lateinit var footer: RemoteLoadMoreFooter
    private lateinit var pager: RemoteListPager<DeviceContextRow>

    private val rows = ArrayList<DeviceContextRow>()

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
        findViewById<TextView>(R.id.toolbarTitle).setText(R.string.title_context)
        toolbarSubtitle.text = displayName

        dateFilter = RemoteDateFilterBar(this, findViewById(R.id.dateFilterPanel))
        footer = RemoteLoadMoreFooter(findViewById(R.id.loadMoreFooter)) { pager.loadMore() }
        pager = RemoteListPager(
            activity = this,
            deviceId = deviceId,
            load = RemoteApi::loadContext,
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
                    emptyTitle.setText(R.string.empty_context)
                    emptySubtitle.setText(
                        if (dateFilter.isFiltered()) {
                            R.string.remote_empty_filtered_context_sub
                        } else {
                            R.string.receiver_remote_empty_context_sub
                        }
                    )
                    emptyView.visibility = View.VISIBLE
                    footer.hide()
                } else {
                    emptyView.visibility = View.GONE
                    listView.adapter = ContextAdapter(rows)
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
                (listView.adapter as? ContextAdapter)?.notifyDataSetChanged()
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
            R.plurals.receiver_context_qty,
            rows.size,
            rows.size
        )
    }

    private fun batteryText(row: DeviceContextRow): String {
        val chargeState = getString(
            if (row.charging) R.string.state_charging else R.string.state_not_charging
        )
        val base = if (row.batteryPct != null) {
            getString(R.string.battery_format, row.batteryPct)
        } else {
            getString(R.string.battery_unknown)
        }
        return "$base · $chargeState"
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

    private fun networkText(row: DeviceContextRow): String {
        val label = transportLabel(row.transport)
        val ssid = row.ssid
        return if (!ssid.isNullOrBlank()) {
            getString(R.string.context_ssid_format, label, ssid)
        } else {
            label
        }
    }

    private fun ipText(row: DeviceContextRow): String {
        val parts = ArrayList<String>()
        if (!row.publicIp.isNullOrBlank()) {
            parts.add(getString(R.string.context_ip_format, row.publicIp))
        }
        if (!row.bssid.isNullOrBlank()) {
            parts.add("BSSID ${row.bssid}")
        }
        return parts.joinToString(" · ")
    }

    private inner class ContextAdapter(
        private val items: List<DeviceContextRow>
    ) : BaseAdapter() {

        private val timeFormat = SimpleDateFormat("d MMM yyyy · HH:mm", Locale.getDefault())

        override fun getCount(): Int = items.size

        override fun getItem(position: Int): DeviceContextRow = items[position]

        override fun getItemId(position: Int): Long = items[position].id

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val view = convertView
                ?: LayoutInflater.from(this@RemoteContextActivity)
                    .inflate(R.layout.item_context, parent, false)
            val row = items[position]
            view.findViewById<TextView>(R.id.contextBattery).text = batteryText(row)
            view.findViewById<TextView>(R.id.contextTime).text = timeFormat.format(Date(row.ts))
            view.findViewById<TextView>(R.id.contextNetwork).text = networkText(row)
            val ipView = view.findViewById<TextView>(R.id.contextIp)
            val ip = ipText(row)
            ipView.text = ip
            ipView.visibility = if (ip.isBlank()) View.GONE else View.VISIBLE
            return view
        }
    }

    companion object {
        fun newIntent(context: Context, deviceId: String, displayName: String): Intent =
            Intent(context, RemoteContextActivity::class.java)
                .putExtra("remote_device_id", deviceId)
                .putExtra("remote_device_name", displayName)
    }
}
