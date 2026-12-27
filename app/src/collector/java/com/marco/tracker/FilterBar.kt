package com.marco.tracker

import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

enum class DatePreset { ALL, TODAY, YESTERDAY, LAST7, CUSTOM }

data class FilterState(
    val packageName: String? = null,
    val appLabel: String? = null,
    val preset: DatePreset = DatePreset.ALL,
    val customFromDay: Long? = null,
    val customToDay: Long? = null,
    val query: String = ""
)

class FilterBar(
    private val activity: Activity,
    private val showApp: Boolean,
    private val showSearch: Boolean,
    private val onChanged: () -> Unit
) {

    var state = FilterState()
        private set

    private val searchView: EditText = activity.findViewById(R.id.filterSearch)
    private val filterScroll: HorizontalScrollView = activity.findViewById(R.id.filterScroll)
    private val chipApp: TextView = activity.findViewById(R.id.chipApp)
    private val chipTodo: TextView = activity.findViewById(R.id.chipTodo)
    private val chipToday: TextView = activity.findViewById(R.id.chipToday)
    private val chipYesterday: TextView = activity.findViewById(R.id.chipYesterday)
    private val chipLast7: TextView = activity.findViewById(R.id.chipLast7)
    private val chipRange: TextView = activity.findViewById(R.id.chipRange)
    private val chipClear: TextView = activity.findViewById(R.id.chipClear)

    private val dayFormat = SimpleDateFormat("d MMM", Locale.getDefault())
    private val searchHandler = Handler(Looper.getMainLooper())
    private val searchRunnable = Runnable {
        if (!activity.isFinishing && !activity.isDestroyed) onChanged()
    }
    private var suppressSearch = false

    private val searchWatcher = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit

        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit

        override fun afterTextChanged(s: Editable?) {
            if (suppressSearch) return
            val q = s?.toString().orEmpty()
            if (q == state.query) return
            state = state.copy(query = q)
            syncUi()
            searchHandler.removeCallbacks(searchRunnable)
            searchHandler.postDelayed(searchRunnable, 250)
        }
    }

    init {
        chipApp.setOnClickListener { openAppPicker() }
        chipTodo.setOnClickListener { selectPreset(DatePreset.ALL) }
        chipToday.setOnClickListener { selectPreset(DatePreset.TODAY) }
        chipYesterday.setOnClickListener { selectPreset(DatePreset.YESTERDAY) }
        chipLast7.setOnClickListener { selectPreset(DatePreset.LAST7) }
        chipRange.setOnClickListener { pickRange() }
        chipClear.setOnClickListener { clearFilters() }
        searchView.addTextChangedListener(searchWatcher)
        syncUi()
    }

    fun currentRange(): Pair<Long, Long>? {
        val todayStart = startOfDay(System.currentTimeMillis())
        return when (state.preset) {
            DatePreset.ALL -> null
            DatePreset.TODAY -> todayStart to addDays(todayStart, 1)
            DatePreset.YESTERDAY -> addDays(todayStart, -1) to todayStart
            DatePreset.LAST7 -> addDays(todayStart, -6) to addDays(todayStart, 1)
            DatePreset.CUSTOM -> {
                val from = state.customFromDay ?: todayStart
                val to = state.customToDay ?: from
                from to addDays(to, 1)
            }
        }
    }

    fun isFiltered(): Boolean =
        state.packageName != null || state.preset != DatePreset.ALL || state.query.isNotBlank()

    fun save(outState: Bundle) {
        outState.putString(KEY_PKG, state.packageName)
        outState.putString(KEY_LABEL, state.appLabel)
        outState.putString(KEY_PRESET, state.preset.name)
        state.customFromDay?.let { outState.putLong(KEY_FROM, it) }
        state.customToDay?.let { outState.putLong(KEY_TO, it) }
        outState.putString(KEY_QUERY, state.query)
    }

    fun restore(bundle: Bundle?) {
        if (bundle == null) return
        val preset = try {
            DatePreset.valueOf(bundle.getString(KEY_PRESET) ?: DatePreset.ALL.name)
        } catch (t: Throwable) {
            DatePreset.ALL
        }
        state = FilterState(
            packageName = bundle.getString(KEY_PKG),
            appLabel = bundle.getString(KEY_LABEL),
            preset = preset,
            customFromDay = if (bundle.containsKey(KEY_FROM)) bundle.getLong(KEY_FROM) else null,
            customToDay = if (bundle.containsKey(KEY_TO)) bundle.getLong(KEY_TO) else null,
            query = bundle.getString(KEY_QUERY).orEmpty()
        )
        syncUi()
        if (preset == DatePreset.CUSTOM) {
            filterScroll.post { filterScroll.fullScroll(View.FOCUS_RIGHT) }
        }
    }

    fun release() {
        searchHandler.removeCallbacks(searchRunnable)
    }

    private fun selectPreset(preset: DatePreset) {
        if (state.preset == preset) return
        state = state.copy(preset = preset)
        syncUi()
        notifyChanged()
    }

    private fun clearFilters() {
        state = FilterState()
        searchHandler.removeCallbacks(searchRunnable)
        syncUi()
        filterScroll.post { filterScroll.scrollTo(0, 0) }
        onChanged()
    }

    private fun notifyChanged() {
        searchHandler.removeCallbacks(searchRunnable)
        onChanged()
    }

    private fun openAppPicker() {
        Thread {
            val apps = try {
                DbHelper.get(activity.applicationContext).notificationApps()
            } catch (t: Throwable) {
                emptyList()
            }
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                showAppDialog(apps)
            }
        }.start()
    }

    private fun showAppDialog(apps: List<AppEntry>) {
        val labels = ArrayList<String>()
        labels.add(activity.getString(R.string.filter_all_apps))
        val labelCounts = apps.groupingBy { it.label }.eachCount()
        apps.forEach { app ->
            val label = if ((labelCounts[app.label] ?: 0) > 1) {
                "${app.label} (${app.packageName})"
            } else {
                app.label
            }
            labels.add(activity.getString(R.string.filter_app_item, label, app.count))
        }
        var selected = 0
        if (state.packageName != null) {
            val idx = apps.indexOfFirst { it.packageName == state.packageName }
            if (idx >= 0) selected = idx + 1
        }
        AlertDialog.Builder(activity)
            .setTitle(R.string.filter_app_dialog_title)
            .setSingleChoiceItems(labels.toTypedArray(), selected) { dialog, which ->
                dialog.dismiss()
                if (which == 0) {
                    state = state.copy(packageName = null, appLabel = null)
                } else {
                    val app = apps[which - 1]
                    state = state.copy(packageName = app.packageName, appLabel = app.label)
                }
                syncUi()
                notifyChanged()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun pickRange() {
        val todayStart = startOfDay(System.currentTimeMillis())
        val baseFrom = state.customFromDay ?: currentRange()?.first ?: todayStart
        val calFrom = Calendar.getInstance().apply { timeInMillis = baseFrom }
        val fromDialog = DatePickerDialog(
            activity,
            { _, year, month, day ->
                val fromDay = dayStart(year, month, day)
                val existing = currentRange()
                val baseTo = state.customToDay
                    ?: existing?.let { if (it.second - 1 > fromDay) it.second - 1 else fromDay }
                    ?: fromDay
                val calTo = Calendar.getInstance().apply { timeInMillis = baseTo }
                val toDialog = DatePickerDialog(
                    activity,
                    { _, y2, m2, d2 ->
                        var from = fromDay
                        var to = dayStart(y2, m2, d2)
                        if (from > to) {
                            val tmp = from
                            from = to
                            to = tmp
                            Toast.makeText(activity, R.string.date_range_swapped, Toast.LENGTH_SHORT).show()
                        }
                        state = state.copy(
                            preset = DatePreset.CUSTOM,
                            customFromDay = from,
                            customToDay = to
                        )
                        syncUi()
                        filterScroll.post { filterScroll.fullScroll(View.FOCUS_RIGHT) }
                        notifyChanged()
                    },
                    calTo.get(Calendar.YEAR),
                    calTo.get(Calendar.MONTH),
                    calTo.get(Calendar.DAY_OF_MONTH)
                )
                Toast.makeText(activity, R.string.date_to_prompt, Toast.LENGTH_SHORT).show()
                toDialog.show()
            },
            calFrom.get(Calendar.YEAR),
            calFrom.get(Calendar.MONTH),
            calFrom.get(Calendar.DAY_OF_MONTH)
        )
        Toast.makeText(activity, R.string.date_from_prompt, Toast.LENGTH_SHORT).show()
        fromDialog.show()
    }

    private fun syncUi() {
        if (showApp) {
            chipApp.visibility = View.VISIBLE
            val label = state.appLabel?.takeIf { it.isNotBlank() } ?: state.packageName
            chipApp.text = if (state.packageName == null) {
                activity.getString(R.string.filter_app_all_chip)
            } else {
                activity.getString(R.string.filter_app_chip, label.orEmpty())
            }
            styleChip(chipApp, state.packageName != null)
        } else {
            chipApp.visibility = View.GONE
        }

        if (showSearch) {
            searchView.visibility = View.VISIBLE
            if (searchView.text.toString() != state.query) {
                suppressSearch = true
                searchView.setText(state.query)
                searchView.setSelection(state.query.length)
                suppressSearch = false
            }
        } else {
            searchView.visibility = View.GONE
        }

        styleChip(chipTodo, state.preset == DatePreset.ALL)
        styleChip(chipToday, state.preset == DatePreset.TODAY)
        styleChip(chipYesterday, state.preset == DatePreset.YESTERDAY)
        styleChip(chipLast7, state.preset == DatePreset.LAST7)
        styleChip(chipRange, state.preset == DatePreset.CUSTOM)
        chipRange.text = if (
            state.preset == DatePreset.CUSTOM &&
            state.customFromDay != null &&
            state.customToDay != null
        ) {
            activity.getString(
                R.string.filter_range_active,
                dayFormat.format(Date(state.customFromDay!!)),
                dayFormat.format(Date(state.customToDay!!))
            )
        } else {
            activity.getString(R.string.filter_range)
        }
        chipClear.visibility = if (isFiltered()) View.VISIBLE else View.GONE
    }

    private fun styleChip(view: TextView, selected: Boolean) {
        view.background = activity.getDrawable(
            if (selected) R.drawable.bg_chip_selected else R.drawable.bg_chip
        )
        view.setTextColor(
            activity.getColor(if (selected) R.color.white else R.color.text_primary)
        )
    }

    private fun startOfDay(millis: Long): Long {
        val cal = Calendar.getInstance()
        cal.timeInMillis = millis
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    private fun dayStart(year: Int, month: Int, day: Int): Long {
        val cal = Calendar.getInstance()
        cal.set(year, month, day, 0, 0, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    private fun addDays(dayStart: Long, days: Int): Long {
        val cal = Calendar.getInstance()
        cal.timeInMillis = dayStart
        cal.add(Calendar.DAY_OF_YEAR, days)
        return cal.timeInMillis
    }

    companion object {
        private const val KEY_PKG = "filter_pkg"
        private const val KEY_LABEL = "filter_label"
        private const val KEY_PRESET = "filter_preset"
        private const val KEY_FROM = "filter_from"
        private const val KEY_TO = "filter_to"
        private const val KEY_QUERY = "filter_query"
    }
}
