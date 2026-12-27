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

class NotificationAdapter(
    private val context: Context,
    private val items: List<Pair<Long, NotificationRow>>
) : BaseAdapter() {

    private val timeFormat = SimpleDateFormat("d MMM · HH:mm:ss", Locale.getDefault())

    override fun getCount(): Int = items.size

    override fun getItem(position: Int): Pair<Long, NotificationRow> = items[position]

    override fun getItemId(position: Int): Long = items[position].first

    override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
        val view = convertView
            ?: LayoutInflater.from(context).inflate(R.layout.item_notification, parent, false)
        val n = items[position].second

        view.findViewById<TextView>(R.id.notifApp).text =
            n.appLabel.ifBlank { context.getString(R.string.unknown_app) }
        view.findViewById<TextView>(R.id.notifTime).text = timeFormat.format(Date(n.postTime))

        val titleView = view.findViewById<TextView>(R.id.notifTitle)
        if (n.title.isNullOrBlank()) {
            titleView.visibility = View.GONE
        } else {
            titleView.visibility = View.VISIBLE
            titleView.text = n.title
        }

        val bodyView = view.findViewById<TextView>(R.id.notifText)
        val body = n.text?.takeIf { it.isNotBlank() }
            ?: n.bigText?.takeIf { it.isNotBlank() }
            ?: n.textLines?.takeIf { it.isNotBlank() }
        if (body == null) {
            bodyView.visibility = View.GONE
        } else {
            bodyView.visibility = View.VISIBLE
            bodyView.text = body
        }

        val meta = ArrayList<String>()
        meta.add(n.packageName)
        n.category?.let { meta.add(it) }
        view.findViewById<TextView>(R.id.notifMeta).text = meta.joinToString("  ·  ")
        return view
    }
}
