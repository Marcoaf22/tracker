package com.marco.tracker

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.ImageButton
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class LogsActivity : Activity() {

    private lateinit var stateText: TextView
    private lateinit var logText: TextView
    private lateinit var scroll: ScrollView
    private val handler = Handler(Looper.getMainLooper())
    private var generation = 0
    private var lastRendered = ""
    private val autoRefresh = object : Runnable {
        override fun run() {
            reload(scrollToBottomIfNear = true)
            handler.postDelayed(this, 2000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_logs)
        findViewById<ImageButton>(R.id.backButton).setOnClickListener { finish() }
        stateText = findViewById(R.id.logsStateText)
        logText = findViewById(R.id.logText)
        scroll = findViewById(R.id.logsScroll)
        findViewById<TextView>(R.id.logsShareButton).setOnClickListener { share() }
        findViewById<TextView>(R.id.logsRefreshButton).setOnClickListener {
            reload(scrollToBottomIfNear = false, forceScroll = true)
        }
        findViewById<TextView>(R.id.logsClearButton).setOnClickListener {
            TrackerLog.clear(this)
            Toast.makeText(this, R.string.logs_cleared, Toast.LENGTH_SHORT).show()
            reload(scrollToBottomIfNear = false, forceScroll = true)
        }
    }

    override fun onResume() {
        super.onResume()
        reload(scrollToBottomIfNear = false, forceScroll = true)
        handler.postDelayed(autoRefresh, 2000L)
    }

    override fun onPause() {
        handler.removeCallbacks(autoRefresh)
        super.onPause()
    }

    private fun reload(scrollToBottomIfNear: Boolean, forceScroll: Boolean = false) {
        val gen = ++generation
        val appContext = applicationContext
        Thread {
            val state = stateSummary()
            val body = TrackerLog.readAll(appContext)
            val rendered = if (body.isBlank()) getString(R.string.logs_empty) else body
            runOnUiThread {
                if (isFinishing || isDestroyed || gen != generation) return@runOnUiThread
                stateText.text = state
                val atBottom = scroll.getChildAt(0) == null ||
                    scroll.getChildAt(0).bottom - scroll.height - scroll.scrollY < 120
                if (rendered != lastRendered) {
                    lastRendered = rendered
                    logText.text = rendered
                    if (forceScroll || (scrollToBottomIfNear && atBottom)) {
                        scroll.post { scroll.fullScroll(ScrollView.FOCUS_DOWN) }
                    }
                } else if (forceScroll) {
                    scroll.post { scroll.fullScroll(ScrollView.FOCUS_DOWN) }
                }
            }
        }.start()
    }

    private fun stateSummary(): String {
        val state = TrackerLog.state(this)
        val now = System.currentTimeMillis()
        val lines = ArrayList<String>()
        lines.add(
            getString(
                if (state.running) R.string.logs_state_service_on else R.string.logs_state_service_off
            )
        )
        lines.add(getString(R.string.logs_state_heartbeat, formatSignal(state.heartbeatAt, state.heartbeatDetail, now)))
        lines.add(
            getString(
                R.string.logs_state_start,
                if (state.startedAt > 0L) TrackerLog.full(state.startedAt) else getString(R.string.logs_never)
            )
        )
        lines.add(
            if (state.stoppedAt > 0L) {
                getString(
                    R.string.logs_state_stop,
                    TrackerLog.full(state.stoppedAt),
                    state.stopReason ?: "?"
                )
            } else {
                getString(R.string.logs_state_stop_none)
            }
        )
        lines.add(
            getString(
                R.string.logs_state_listener,
                if (state.listenerConnectedAt > 0L) {
                    TrackerLog.full(state.listenerConnectedAt)
                } else {
                    getString(R.string.logs_never)
                }
            )
        )
        return lines.joinToString("\n")
    }

    private fun formatSignal(at: Long, detail: String?, now: Long): String {
        if (at <= 0L) return getString(R.string.logs_never)
        val diff = (now - at).coerceAtLeast(0L)
        val ago = when {
            diff < 60_000L -> "${diff / 1000L}s"
            diff < 3_600_000L -> "${diff / 60_000L}m"
            diff < 86_400_000L -> "${diff / 3_600_000L}h"
            else -> "${diff / 86_400_000L}d"
        }
        val base = getString(R.string.logs_ago_format, TrackerLog.full(at), ago)
        return if (detail.isNullOrBlank()) base else "$base - $detail"
    }

    private fun share() {
        val body = TrackerLog.readAll(this)
        if (body.isBlank()) {
            Toast.makeText(this, R.string.logs_empty, Toast.LENGTH_SHORT).show()
            return
        }
        val text = stateSummary() + "\n\n" + body.takeLast(MAX_SHARE_CHARS)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, getString(R.string.logs_title))
            putExtra(Intent.EXTRA_TEXT, text)
        }
        try {
            startActivity(Intent.createChooser(intent, getString(R.string.logs_share)))
        } catch (t: Throwable) {
            Toast.makeText(this, t.message ?: "?", Toast.LENGTH_SHORT).show()
        }
    }

    companion object {
        private const val MAX_SHARE_CHARS = 200_000
    }
}
