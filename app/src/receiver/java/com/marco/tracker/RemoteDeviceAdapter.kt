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

class RemoteDeviceAdapter(
    private val context: Context,
    private val items: List<RemoteDevice>
) : BaseAdapter() {

    private val timeFormat = SimpleDateFormat("d MMM HH:mm", Locale.getDefault())

    override fun getCount(): Int = items.size

    override fun getItem(position: Int): RemoteDevice = items[position]

    override fun getItemId(position: Int): Long = position.toLong()

    override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
        val view = convertView
            ?: LayoutInflater.from(context).inflate(R.layout.item_remote_device, parent, false)
        val device = items[position]

        view.findViewById<TextView>(R.id.deviceName).text =
            device.displayName.ifBlank { device.deviceId }
        view.findViewById<TextView>(R.id.deviceId).text =
            context.getString(R.string.receiver_detail_id_format, device.deviceId)
        view.findViewById<TextView>(R.id.deviceLastSeen).text =
            if (device.lastSeenAt > 0L) {
                context.getString(
                    R.string.receiver_device_last_seen,
                    timeFormat.format(Date(device.lastSeenAt))
                )
            } else {
                context.getString(R.string.receiver_device_never_seen)
            }
        view.findViewById<TextView>(R.id.deviceCounts).text =
            context.getString(
                R.string.receiver_counts_format,
                context.resources.getQuantityString(
                    R.plurals.receiver_locations_qty,
                    device.locations,
                    device.locations
                ),
                context.resources.getQuantityString(
                    R.plurals.receiver_notifications_qty,
                    device.notifications,
                    device.notifications
                )
            )
        val latest = device.latestLocation
        view.findViewById<TextView>(R.id.deviceLatest).text =
            if (latest == null) {
                context.getString(R.string.receiver_no_locations)
            } else {
                context.getString(
                    R.string.receiver_latest_format,
                    context.getString(R.string.coords_format, latest.lat, latest.lon),
                    timeFormat.format(Date(latest.ts))
                )
            }
        return view
    }
}
