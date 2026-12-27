package com.marco.tracker

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.View
import android.widget.ImageButton
import android.widget.ListView
import android.widget.TextView

class NotificationsActivity : Activity() {

    private lateinit var listView: ListView
    private lateinit var emptyView: View
    private lateinit var emptyTitle: TextView
    private lateinit var emptySubtitle: TextView
    private lateinit var subtitle: TextView
    private lateinit var filterBar: FilterBar
    private var generation = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_list)
        findViewById<ImageButton>(R.id.backButton).setOnClickListener { finish() }
        findViewById<TextView>(R.id.toolbarTitle).text = getString(R.string.title_notifications)
        subtitle = findViewById(R.id.toolbarSubtitle)
        listView = findViewById(R.id.listView)
        emptyView = findViewById(R.id.emptyView)
        emptyTitle = findViewById(R.id.emptyTitle)
        emptySubtitle = findViewById(R.id.emptySubtitle)
        listView.selector = ColorDrawable(Color.TRANSPARENT)
        filterBar = FilterBar(this, showApp = true, showSearch = true) { reload() }
        filterBar.restore(savedInstanceState)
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
        val state = filterBar.state
        val range = filterBar.currentRange()
        val filtered = state.packageName != null || range != null || state.query.isNotBlank()
        val gen = ++generation
        val appContext = applicationContext
        Thread {
            val db = DbHelper.get(appContext)
            val rows = db.filteredNotifications(state.packageName, range?.first, range?.second, state.query)
            val total = db.countNotifications()
            runOnUiThread {
                if (isFinishing || isDestroyed || gen != generation) return@runOnUiThread
                subtitle.text = if (filtered) {
                    resources.getQuantityString(R.plurals.notifications_filtered_count, total, rows.size, total)
                } else {
                    resources.getQuantityString(R.plurals.notifications_count, total, total)
                }
                emptyTitle.text = getString(
                    if (filtered) R.string.empty_filtered_title else R.string.empty_notifications
                )
                emptySubtitle.text = getString(
                    if (filtered) R.string.empty_filtered_notifications_sub else R.string.empty_notifications_sub
                )
                listView.adapter = NotificationAdapter(this, rows)
                listView.emptyView = emptyView
            }
        }.start()
    }
}
