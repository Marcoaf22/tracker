package com.marco.tracker

data class LocationRecord(
    val id: Long,
    val ts: Long,
    val lat: Double,
    val lon: Double,
    val accuracy: Double?,
    val altitude: Double?,
    val speed: Double?,
    val provider: String?
)

data class NotificationRow(
    val key: String,
    val packageName: String,
    val appLabel: String,
    val title: String?,
    val text: String?,
    val bigText: String?,
    val textLines: String?,
    val subText: String?,
    val category: String?,
    val postTime: Long,
    val loggedAt: Long,
    val ongoing: Boolean
)
