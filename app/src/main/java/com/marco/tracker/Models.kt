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

data class PhotoRow(
    val id: Long,
    val ts: Long,
    val camera: String,
    val filePath: String,
    val width: Int?,
    val height: Int?,
    val sizeBytes: Int,
    val isDark: Boolean = false,
    val luma: Float? = null
)

data class RemotePhoto(
    val id: Long,
    val ts: Long,
    val camera: String,
    val width: Int?,
    val height: Int?,
    val sizeBytes: Int,
    val signedUrl: String?
)

data class UsageEventRow(
    val id: Long,
    val ts: Long,
    val type: String,
    val packageName: String,
    val appLabel: String?,
    val className: String?
)

data class CallLogRow(
    val id: Long,
    val ts: Long,
    val number: String,
    val cachedName: String?,
    val type: String,
    val durationSeconds: Int
)

data class ContactRow(
    val phone: String,
    val displayName: String
)

data class DeviceContextRow(
    val id: Long,
    val ts: Long,
    val batteryPct: Int?,
    val charging: Boolean,
    val transport: String?,
    val ssid: String?,
    val bssid: String?,
    val publicIp: String?
)
