package com.marco.tracker

import android.content.Context

object SyncText {
    fun locations(context: Context, count: Int): String =
        context.resources.getQuantityString(R.plurals.sync_locations_qty, count, count)

    fun notifications(context: Context, count: Int): String =
        context.resources.getQuantityString(R.plurals.sync_notifications_qty, count, count)

    fun pending(context: Context, locations: Int, notifications: Int): String =
        context.getString(R.string.sync_pending_prefix) +
            locations(context, locations) +
            " · " +
            notifications(context, notifications)

    fun lastOk(
        context: Context,
        timeText: String,
        locations: Int,
        notifications: Int
    ): String = context.getString(
        R.string.sync_last_ok,
        timeText,
        locations(context, locations),
        notifications(context, notifications)
    )

    fun resultOk(context: Context, locations: Int, notifications: Int): String =
        context.getString(
            R.string.sync_result_ok,
            locations(context, locations),
            notifications(context, notifications)
        )
}
