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

class RemoteCallsActivity : Activity() {

    private lateinit var listView: ListView
    private lateinit var toolbarSubtitle: TextView
    private lateinit var emptyView: View
    private lateinit var emptyTitle: TextView
    private lateinit var emptySubtitle: TextView
    private lateinit var dateFilter: RemoteDateFilterBar
    private lateinit var footer: RemoteLoadMoreFooter
    private lateinit var pager: RemoteListPager<CallLogRow>

    private val rows = ArrayList<CallLogRow>()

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
        findViewById<TextView>(R.id.toolbarTitle).setText(R.string.title_calls)
        toolbarSubtitle.text = displayName

        dateFilter = RemoteDateFilterBar(this, findViewById(R.id.dateFilterPanel))
        footer = RemoteLoadMoreFooter(findViewById(R.id.loadMoreFooter)) { pager.loadMore() }
        pager = RemoteListPager(
            activity = this,
            deviceId = deviceId,
            load = RemoteApi::loadCalls,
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
                    emptyTitle.setText(R.string.empty_calls)
                    emptySubtitle.setText(
                        if (dateFilter.isFiltered()) {
                            R.string.remote_empty_filtered_calls_sub
                        } else {
                            R.string.receiver_remote_empty_calls_sub
                        }
                    )
                    emptyView.visibility = View.VISIBLE
                    footer.hide()
                } else {
                    emptyView.visibility = View.GONE
                    listView.adapter = CallAdapter(rows)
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
                (listView.adapter as? CallAdapter)?.notifyDataSetChanged()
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
            R.plurals.receiver_calls_qty,
            rows.size,
            rows.size
        )
    }

    private fun typeLabel(type: String): Int = when (type) {
        "incoming" -> R.string.call_type_incoming
        "outgoing" -> R.string.call_type_outgoing
        "missed" -> R.string.call_type_missed
        "rejected" -> R.string.call_type_rejected
        "blocked" -> R.string.call_type_blocked
        "voicemail" -> R.string.call_type_voicemail
        else -> R.string.call_type_other
    }

    private fun durationText(seconds: Int): String {
        val total = seconds.coerceAtLeast(0)
        val hours = total / 3600
        val minutes = (total % 3600) / 60
        val secs = total % 60
        return when {
            hours > 0 -> "${hours} h ${minutes} min"
            minutes > 0 -> "${minutes} min ${secs} s"
            else -> "${secs} s"
        }
    }

    private inner class CallAdapter(
        private val items: List<CallLogRow>
    ) : BaseAdapter() {

        private val timeFormat = SimpleDateFormat("d MMM yyyy · HH:mm", Locale.getDefault())

        override fun getCount(): Int = items.size

        override fun getItem(position: Int): CallLogRow = items[position]

        override fun getItemId(position: Int): Long = items[position].id

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val view = convertView
                ?: LayoutInflater.from(this@RemoteCallsActivity)
                    .inflate(R.layout.item_call, parent, false)
            val call = items[position]
            val display = call.cachedName?.takeIf { it.isNotBlank() }
                ?: call.number.takeIf { it.isNotBlank() }
                ?: getString(R.string.call_unknown_number)
            view.findViewById<TextView>(R.id.callName).text = display
            val typeView = view.findViewById<TextView>(R.id.callType)
            typeView.text = getString(typeLabel(call.type))
            typeView.setTextColor(
                getColor(if (call.type == "missed") R.color.call_missed else R.color.text_muted)
            )
            view.findViewById<TextView>(R.id.callTime).text = timeFormat.format(Date(call.ts))
            val durationView = view.findViewById<TextView>(R.id.callDuration)
            durationView.text = if (call.durationSeconds > 0 && call.type != "missed") {
                getString(R.string.call_duration_format, durationText(call.durationSeconds))
            } else {
                ""
            }
            return view
        }
    }

    companion object {
        fun newIntent(context: Context, deviceId: String, displayName: String): Intent =
            Intent(context, RemoteCallsActivity::class.java)
                .putExtra("remote_device_id", deviceId)
                .putExtra("remote_device_name", displayName)
    }
}
