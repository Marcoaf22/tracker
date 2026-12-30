package com.marco.tracker

import android.app.Activity
import android.app.DatePickerDialog
import android.os.Bundle
import android.view.View
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class RemoteDateFilterBar(
    private val activity: Activity,
    root: View
) {
    enum class Preset { ALL, TODAY, YESTERDAY, LAST7, CUSTOM }

    var onChanged: (() -> Unit)? = null

    private val chipTodo: TextView = root.findViewById(R.id.dateChipTodo)
    private val chipToday: TextView = root.findViewById(R.id.dateChipToday)
    private val chipYesterday: TextView = root.findViewById(R.id.dateChipYesterday)
    private val chipLast7: TextView = root.findViewById(R.id.dateChipLast7)
    private val chipRange: TextView = root.findViewById(R.id.dateChipRange)
    private val chipClear: TextView = root.findViewById(R.id.dateChipClear)

    private var preset = Preset.ALL
    private var customFromDay: Long? = null
    private var customToDay: Long? = null
    private val dayFormat = SimpleDateFormat("d MMM", Locale.getDefault())

    init {
        chipTodo.setOnClickListener { selectPreset(Preset.ALL) }
        chipToday.setOnClickListener { selectPreset(Preset.TODAY) }
        chipYesterday.setOnClickListener { selectPreset(Preset.YESTERDAY) }
        chipLast7.setOnClickListener { selectPreset(Preset.LAST7) }
        chipRange.setOnClickListener { pickRange() }
        chipClear.setOnClickListener { selectPreset(Preset.ALL) }
        syncUi()
    }

    fun currentRange(): Pair<Long, Long>? {
        val todayStart = startOfDay(System.currentTimeMillis())
        return when (preset) {
            Preset.ALL -> null
            Preset.TODAY -> todayStart to addDays(todayStart, 1)
            Preset.YESTERDAY -> addDays(todayStart, -1) to todayStart
            Preset.LAST7 -> addDays(todayStart, -6) to addDays(todayStart, 1)
            Preset.CUSTOM -> {
                val from = customFromDay ?: todayStart
                val to = customToDay ?: from
                from to addDays(to, 1)
            }
        }
    }

    fun isFiltered(): Boolean = preset != Preset.ALL

    fun save(outState: Bundle) {
        outState.putString(KEY_PRESET, preset.name)
        customFromDay?.let { outState.putLong(KEY_FROM, it) }
        customToDay?.let { outState.putLong(KEY_TO, it) }
    }

    fun restore(bundle: Bundle?) {
        if (bundle == null) return
        preset = try {
            Preset.valueOf(bundle.getString(KEY_PRESET) ?: Preset.ALL.name)
        } catch (_: Throwable) {
            Preset.ALL
        }
        customFromDay = if (bundle.containsKey(KEY_FROM)) bundle.getLong(KEY_FROM) else null
        customToDay = if (bundle.containsKey(KEY_TO)) bundle.getLong(KEY_TO) else null
        syncUi()
    }

    private fun selectPreset(target: Preset) {
        if (preset == target) return
        preset = target
        syncUi()
        onChanged?.invoke()
    }

    private fun pickRange() {
        val todayStart = startOfDay(System.currentTimeMillis())
        val baseFrom = customFromDay ?: currentRange()?.first ?: todayStart
        val calFrom = Calendar.getInstance().apply { timeInMillis = baseFrom }
        val fromDialog = DatePickerDialog(
            activity,
            { _, year, month, day ->
                val fromDay = dayStart(year, month, day)
                val existing = currentRange()
                val baseTo = customToDay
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
                        customFromDay = from
                        customToDay = to
                        preset = Preset.CUSTOM
                        syncUi()
                        onChanged?.invoke()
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
        styleChip(chipTodo, preset == Preset.ALL)
        styleChip(chipToday, preset == Preset.TODAY)
        styleChip(chipYesterday, preset == Preset.YESTERDAY)
        styleChip(chipLast7, preset == Preset.LAST7)
        styleChip(chipRange, preset == Preset.CUSTOM)
        chipRange.text = if (preset == Preset.CUSTOM && customFromDay != null && customToDay != null) {
            activity.getString(
                R.string.filter_range_active,
                dayFormat.format(Date(customFromDay!!)),
                dayFormat.format(Date(customToDay!!))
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
        view.setTextColor(activity.getColor(if (selected) R.color.white else R.color.text_primary))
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
        private const val KEY_PRESET = "remote_date_preset"
        private const val KEY_FROM = "remote_date_from"
        private const val KEY_TO = "remote_date_to"
    }
}
