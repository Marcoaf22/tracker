package com.marco.tracker

import android.content.Context
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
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
    private val mutedColor = context.getColor(R.color.text_muted)

    override fun getCount(): Int = items.size

    override fun getItem(position: Int): Pair<Long, NotificationRow> = items[position]

    override fun getItemId(position: Int): Long = items[position].first

    override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
        val view = convertView
            ?: LayoutInflater.from(context).inflate(R.layout.item_notification, parent, false)
        val n = items[position].second

        val label = n.appLabel.ifBlank { context.getString(R.string.unknown_app) }
        val header = SpannableStringBuilder(label)
        if (n.packageName.isNotBlank() && n.packageName != label) {
            val start = header.length
            header.append("  ·  ").append(n.packageName)
            val end = header.length
            header.setSpan(ForegroundColorSpan(mutedColor), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            header.setSpan(StyleSpan(Typeface.NORMAL), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            header.setSpan(AbsoluteSizeSpan(11, true), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        view.findViewById<TextView>(R.id.notifApp).text = header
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

        val metaView = view.findViewById<TextView>(R.id.notifMeta)
        val category = n.category?.takeIf { it.isNotBlank() }
        if (category == null) {
            metaView.visibility = View.GONE
        } else {
            metaView.visibility = View.VISIBLE
            metaView.text = category
        }
        return view
    }
}
