package com.marco.tracker

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

class LocationAdapter(
    private val context: Context,
    private val items: List<LocationRecord>
) : BaseAdapter() {

    private val timeFormat = SimpleDateFormat("d MMM yyyy · HH:mm:ss", Locale.getDefault())

    override fun getCount(): Int = items.size

    override fun getItem(position: Int): LocationRecord = items[position]

    override fun getItemId(position: Int): Long = items[position].id

    override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
        val view = convertView
            ?: LayoutInflater.from(context).inflate(R.layout.item_location, parent, false)
        val item = items[position]

        view.findViewById<TextView>(R.id.locCoords).text =
            String.format(Locale.US, context.getString(R.string.coords_format), item.lat, item.lon)
        view.findViewById<TextView>(R.id.locAccuracy).text =
            item.accuracy?.let { context.getString(R.string.accuracy_format, it.roundToInt()) } ?: ""
        view.findViewById<TextView>(R.id.locTime).text = timeFormat.format(Date(item.ts))

        val details = ArrayList<String>()
        details.add(item.provider ?: "gps")
        item.altitude?.let { details.add(context.getString(R.string.altitude_format, it.roundToInt())) }
        item.speed?.let {
            details.add(String.format(Locale.getDefault(), context.getString(R.string.speed_format), it * 3.6))
        }
        view.findViewById<TextView>(R.id.locDetails).text = details.joinToString("  ·  ")
        return view
    }
}
