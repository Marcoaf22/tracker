package com.marco.tracker

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageButton
import android.widget.ListView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class RemoteUsageActivity : Activity() {

    private lateinit var listView: ListView
    private lateinit var toolbarSubtitle: TextView
    private lateinit var emptyView: View
    private lateinit var emptyTitle: TextView
    private lateinit var emptySubtitle: TextView
    private lateinit var dateFilter: RemoteDateFilterBar
    private lateinit var footer: RemoteLoadMoreFooter
    private lateinit var pager: RemoteListPager<UsageEventRow>

    private val rows = ArrayList<UsageEventRow>()
    private val timelineItems = ArrayList<TimelineItem>()
    private var adapter: UsageAdapter? = null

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
        findViewById<TextView>(R.id.toolbarTitle).setText(R.string.title_usage)
        toolbarSubtitle.text = displayName

        dateFilter = RemoteDateFilterBar(this, findViewById(R.id.dateFilterPanel))
        footer = RemoteLoadMoreFooter(findViewById(R.id.loadMoreFooter)) { pager.loadMore() }
        pager = RemoteListPager(
            activity = this,
            deviceId = deviceId,
            load = RemoteApi::loadUsage,
            onFirstLoading = {
                rows.clear()
                timelineItems.clear()
                adapter = null
                listView.adapter = null
                emptyView.visibility = View.GONE
                footer.hide()
                toolbarSubtitle.setText(R.string.count_loading)
            },
            onFirstSuccess = { page ->
                rows.clear()
                rows.addAll(page.items)
                updateTimeline(page.hasMore)
            },
            onFirstError = { message ->
                adapter = null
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
                updateTimeline(page.hasMore)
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

    private fun updateTimeline(hasMore: Boolean) {
        val items = buildItems(rows)
        timelineItems.clear()
        timelineItems.addAll(items)
        val sessions = items.count { it is TimelineItem.Session }
        toolbarSubtitle.text = resources.getQuantityString(
            R.plurals.receiver_usage_sessions_qty,
            sessions,
            sessions
        )
        val hasContent = items.any { it !is TimelineItem.Day }
        if (!hasContent) {
            adapter = null
            listView.adapter = null
            emptyTitle.setText(R.string.empty_usage)
            emptySubtitle.setText(
                if (dateFilter.isFiltered()) {
                    R.string.remote_empty_filtered_usage_sub
                } else {
                    R.string.receiver_remote_empty_usage_sub
                }
            )
            emptyView.visibility = View.VISIBLE
            if (hasMore) footer.showReady() else footer.hide()
        } else {
            emptyView.visibility = View.GONE
            val current = adapter
            if (current == null) {
                val created = UsageAdapter(timelineItems)
                adapter = created
                listView.adapter = created
            } else {
                current.notifyDataSetChanged()
            }
            if (hasMore) footer.showReady() else footer.hide()
        }
    }

    private fun buildItems(events: List<UsageEventRow>): List<TimelineItem> {
        val sorted = events.sortedWith(compareBy<UsageEventRow> { it.ts }.thenBy { it.id })
        val open = HashMap<String, Pair<Long, String?>>()
        val pending = ArrayList<Pair<Long, TimelineItem>>()
        sorted.forEach { event ->
            when (event.type) {
                "activity_resumed" -> {
                    if (event.packageName.isNotEmpty() && !open.containsKey(event.packageName)) {
                        open[event.packageName] = event.ts to event.appLabel
                    }
                }
                "activity_paused", "activity_stopped" -> {
                    val opener = open.remove(event.packageName) ?: return@forEach
                    val start = opener.first
                    val end = event.ts.coerceAtLeast(start)
                    val label = opener.second?.takeIf { it.isNotBlank() }
                        ?: event.packageName
                    pending.add(
                        start to TimelineItem.Session(
                            packageName = event.packageName,
                            label = label,
                            startTs = start,
                            endTs = end,
                            important = IMPORTANT_PACKAGES.contains(event.packageName),
                            keptOpen = false
                        )
                    )
                }
                "screen_on", "screen_off", "keyguard_shown", "keyguard_hidden" -> {
                    pending.add(event.ts to TimelineItem.Marker(event.type, event.ts))
                }
            }
        }
        if (open.isNotEmpty()) {
            val now = System.currentTimeMillis()
            open.forEach { (pkg, opener) ->
                val start = opener.first
                val label = opener.second?.takeIf { it.isNotBlank() } ?: pkg
                pending.add(
                    start to TimelineItem.Session(
                        packageName = pkg,
                        label = label,
                        startTs = start,
                        endTs = now.coerceAtLeast(start),
                        important = IMPORTANT_PACKAGES.contains(pkg),
                        keptOpen = true
                    )
                )
            }
        }
        pending.sortBy { it.first }

        val dayFormat = SimpleDateFormat("EEEE d MMM", Locale.getDefault())
        val dayBuckets = LinkedHashMap<Long, MutableList<TimelineItem>>()
        pending.forEach { (ts, item) ->
            val key = dayKey(ts)
            dayBuckets.getOrPut(key) { ArrayList() }.add(item)
        }
        val out = ArrayList<TimelineItem>()
        dayBuckets.keys.sortedDescending().forEach { day ->
            out.add(TimelineItem.Day(dayLabel(day, dayFormat)))
            dayBuckets[day]?.forEach { out.add(it) }
        }
        return out
    }

    private fun dayKey(ts: Long): Long {
        val cal = Calendar.getInstance()
        cal.timeInMillis = ts
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    private fun dayLabel(dayStartMs: Long, format: SimpleDateFormat): String {
        val today = dayKey(System.currentTimeMillis())
        val yesterday = dayKey(today - 24L * 60L * 60L * 1000L)
        return when (dayStartMs) {
            today -> getString(R.string.usage_day_today)
            yesterday -> getString(R.string.usage_day_yesterday)
            else -> {
                val raw = format.format(Date(dayStartMs))
                raw.replaceFirstChar { ch ->
                    if (ch.isLowerCase()) ch.titlecase(Locale.getDefault()) else ch.toString()
                }
            }
        }
    }

    private fun durationText(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val hours = totalSec / 3600L
        val minutes = (totalSec % 3600L) / 60L
        val seconds = totalSec % 60L
        return when {
            hours > 0L && minutes > 0L -> "${hours} h ${minutes} min"
            hours > 0L -> "${hours} h"
            minutes > 0L -> "${minutes} min"
            else -> "${seconds} s"
        }
    }

    private fun markerLabel(type: String): Int = when (type) {
        "screen_on" -> R.string.usage_marker_screen_on
        "screen_off" -> R.string.usage_marker_screen_off
        "keyguard_shown" -> R.string.usage_marker_keyguard_shown
        else -> R.string.usage_marker_keyguard_hidden
    }

    private sealed class TimelineItem {
        data class Day(val label: String) : TimelineItem()
        data class Session(
            val packageName: String,
            val label: String,
            val startTs: Long,
            val endTs: Long,
            val important: Boolean,
            val keptOpen: Boolean
        ) : TimelineItem()
        data class Marker(val type: String, val ts: Long) : TimelineItem()
    }

    private inner class UsageAdapter(
        private val items: MutableList<TimelineItem>
    ) : BaseAdapter() {

        private val timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault())

        override fun getCount(): Int = items.size

        override fun getItem(position: Int): TimelineItem = items[position]

        override fun getItemId(position: Int): Long = position.toLong()

        override fun getViewTypeCount(): Int = 2

        override fun getItemViewType(position: Int): Int =
            if (items[position] is TimelineItem.Day) 0 else 1

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            return when (val item = items[position]) {
                is TimelineItem.Day -> {
                    val view = convertView
                        ?: LayoutInflater.from(this@RemoteUsageActivity)
                            .inflate(R.layout.item_usage_day, parent, false)
                    view.findViewById<TextView>(R.id.usageDay).text = item.label
                    view
                }
                is TimelineItem.Session -> {
                    val view = convertView
                        ?: LayoutInflater.from(this@RemoteUsageActivity)
                            .inflate(R.layout.item_usage_event, parent, false)
                    val labelView = view.findViewById<TextView>(R.id.usageLabel)
                    labelView.text = item.label
                    labelView.setTextColor(getColor(if (item.important) R.color.primary else R.color.text_primary))
                    labelView.setTypeface(null, if (item.important) Typeface.BOLD else Typeface.NORMAL)
                    val detail = getString(
                        R.string.usage_session_detail_format,
                        durationText(item.endTs - item.startTs)
                    ) + if (item.keptOpen) " · " + getString(R.string.usage_kept_open) else ""
                    val detailView = view.findViewById<TextView>(R.id.usageDetail)
                    detailView.visibility = View.VISIBLE
                    detailView.text = detail
                    val timeView = view.findViewById<TextView>(R.id.usageTime)
                    timeView.setTextColor(getColor(R.color.text_body))
                    timeView.text = getString(
                        R.string.usage_time_range,
                        timeFormat.format(Date(item.startTs)),
                        timeFormat.format(Date(item.endTs))
                    )
                    view
                }
                is TimelineItem.Marker -> {
                    val view = convertView
                        ?: LayoutInflater.from(this@RemoteUsageActivity)
                            .inflate(R.layout.item_usage_event, parent, false)
                    val labelView = view.findViewById<TextView>(R.id.usageLabel)
                    labelView.text = getString(markerLabel(item.type))
                    labelView.setTextColor(getColor(R.color.text_muted))
                    labelView.setTypeface(null, Typeface.NORMAL)
                    val detailView = view.findViewById<TextView>(R.id.usageDetail)
                    detailView.text = ""
                    detailView.visibility = View.GONE
                    val timeView = view.findViewById<TextView>(R.id.usageTime)
                    timeView.text = timeFormat.format(Date(item.ts))
                    timeView.setTextColor(getColor(R.color.text_muted))
                    view
                }
            }
        }
    }

    companion object {
        private val IMPORTANT_PACKAGES = setOf(
            "com.whatsapp",
            "com.whatsapp.w4b",
            "com.zhiliaoapp.musically",
            "com.ss.android.ugc.trill",
            "com.instagram.android",
            "org.telegram.messenger",
            "com.google.android.youtube",
            "com.facebook.katana",
            "com.facebook.orca"
        )

        fun newIntent(context: Context, deviceId: String, displayName: String): Intent =
            Intent(context, RemoteUsageActivity::class.java)
                .putExtra("remote_device_id", deviceId)
                .putExtra("remote_device_name", displayName)
    }
}
