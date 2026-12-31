package com.marco.tracker

import android.content.Context
import android.net.Uri
import android.os.Build
import java.util.UUID

data class SyncSettings(
    val enabled: Boolean,
    val baseUrl: String,
    val token: String,
    val captureIntervalMinutes: Int,
    val collectionIntervalMinutes: Int = SyncSettingsStore.DEFAULT_COLLECTION_INTERVAL_MINUTES,
    val syncIntervalMinutes: Int,
    val deviceName: String,
    val photoIntervalMinutes: Int = SyncSettingsStore.DEFAULT_PHOTO_INTERVAL_MINUTES,
    val photoCamera: String = SyncSettingsStore.CAMERA_BOTH
)

data class SyncStatus(
    val lastAttemptAt: Long?,
    val lastSuccessAt: Long?,
    val lastError: String?,
    val lastLocations: Int,
    val lastNotifications: Int
)

object SyncSettingsStore {

    private const val PREFS = "sync_settings"
    private const val STATE_PREFS = "sync_state"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_BASE_URL = "base_url"
    private const val KEY_TOKEN = "token"
    private const val KEY_SYNC_INTERVAL = "interval_minutes"
    private const val KEY_CAPTURE_INTERVAL = "capture_interval_minutes"
    private const val KEY_COLLECTION_INTERVAL = "collection_interval_minutes"
    private const val KEY_DEVICE_NAME = "device_name"
    private const val KEY_DEVICE_ID = "device_id"
    private const val KEY_PHOTO_INTERVAL = "photo_interval_minutes"
    private const val KEY_PHOTO_CAMERA = "photo_camera"
    private const val KEY_LAST_ATTEMPT = "last_attempt_at"
    private const val KEY_LAST_SUCCESS = "last_success_at"
    private const val KEY_LAST_ERROR = "last_error"
    private const val KEY_LAST_LOCATIONS = "last_locations"
    private const val KEY_LAST_NOTIFICATIONS = "last_notifications"
    private const val KEY_SENT_DEVICE_NAME = "sent_device_name"
    private const val KEY_APPLIED_CONFIG_AT = "applied_config_at"
    private const val KEY_SYNC_FAILURES = "consecutive_sync_failures"
    private const val KEY_USAGE_CURSOR = "usage_cursor_ms"
    private const val KEY_CALL_LOG_CURSOR = "call_log_cursor_ms"
    private const val KEY_CONTACTS_HASH = "contacts_hash"
    private const val KEY_CONTACTS_DIRTY = "contacts_dirty"

    const val DEFAULT_URL = "https://tracker-back.vercel.app"
    const val DEFAULT_TOKEN = "0f7ab87b5a4cd1cc348b84945e577e45d8c254ec14cad5b1"
    const val DEFAULT_CAPTURE_INTERVAL_MINUTES = 5
    const val MIN_CAPTURE_INTERVAL_MINUTES = 1
    const val MAX_CAPTURE_INTERVAL_MINUTES = 1440
    const val DEFAULT_COLLECTION_INTERVAL_MINUTES = 5
    const val MIN_COLLECTION_INTERVAL_MINUTES = 1
    const val MAX_COLLECTION_INTERVAL_MINUTES = 1440
    const val DEFAULT_SYNC_INTERVAL_MINUTES = 10
    const val MIN_SYNC_INTERVAL_MINUTES = 1
    const val MAX_SYNC_INTERVAL_MINUTES = 1440
    const val DEFAULT_PHOTO_INTERVAL_MINUTES = 5
    const val MIN_PHOTO_INTERVAL_MINUTES = 1
    const val MAX_PHOTO_INTERVAL_MINUTES = 1440
    const val CAMERA_BACK = "back"
    const val CAMERA_FRONT = "front"
    const val CAMERA_BOTH = "both"
    const val USER_AGENT = "Tracker/1.0 (com.marco.tracker)"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun statePrefs(context: Context) =
        context.applicationContext.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE)

    fun normalizeCamera(raw: String?): String = when (raw) {
        CAMERA_FRONT -> CAMERA_FRONT
        CAMERA_BACK -> CAMERA_BACK
        else -> CAMERA_BOTH
    }

    fun defaultDeviceName(): String {
        val model = try {
            Build.MODEL?.trim().orEmpty()
        } catch (t: Throwable) {
            ""
        }
        return model.ifBlank { "Android" }.take(80)
    }

    fun load(context: Context): SyncSettings {
        val p = prefs(context)
        val storedName = p.getString(KEY_DEVICE_NAME, null)?.trim()
        val camera = normalizeCamera(p.getString(KEY_PHOTO_CAMERA, CAMERA_BOTH))
        return SyncSettings(
            enabled = p.getBoolean(KEY_ENABLED, true),
            baseUrl = normalizeBaseUrl(p.getString(KEY_BASE_URL, DEFAULT_URL) ?: DEFAULT_URL),
            token = p.getString(KEY_TOKEN, DEFAULT_TOKEN) ?: DEFAULT_TOKEN,
            captureIntervalMinutes = p.getInt(KEY_CAPTURE_INTERVAL, DEFAULT_CAPTURE_INTERVAL_MINUTES)
                .coerceIn(MIN_CAPTURE_INTERVAL_MINUTES, MAX_CAPTURE_INTERVAL_MINUTES),
            collectionIntervalMinutes = p.getInt(
                KEY_COLLECTION_INTERVAL,
                DEFAULT_COLLECTION_INTERVAL_MINUTES
            ).coerceIn(MIN_COLLECTION_INTERVAL_MINUTES, MAX_COLLECTION_INTERVAL_MINUTES),
            syncIntervalMinutes = p.getInt(KEY_SYNC_INTERVAL, DEFAULT_SYNC_INTERVAL_MINUTES)
                .coerceIn(MIN_SYNC_INTERVAL_MINUTES, MAX_SYNC_INTERVAL_MINUTES),
            deviceName = storedName?.takeIf { it.isNotBlank() }?.take(80) ?: defaultDeviceName(),
            photoIntervalMinutes = p.getInt(KEY_PHOTO_INTERVAL, DEFAULT_PHOTO_INTERVAL_MINUTES)
                .coerceIn(MIN_PHOTO_INTERVAL_MINUTES, MAX_PHOTO_INTERVAL_MINUTES),
            photoCamera = camera
        )
    }

    fun save(context: Context, settings: SyncSettings) {
        val p = prefs(context)
        val previousUrl = normalizeBaseUrl(p.getString(KEY_BASE_URL, DEFAULT_URL) ?: DEFAULT_URL)
        val baseUrl = normalizeBaseUrl(settings.baseUrl)
        val camera = normalizeCamera(settings.photoCamera)
        p.edit()
            .putBoolean(KEY_ENABLED, settings.enabled)
            .putString(KEY_BASE_URL, baseUrl)
            .putString(KEY_TOKEN, settings.token.trim())
            .putInt(
                KEY_CAPTURE_INTERVAL,
                settings.captureIntervalMinutes.coerceIn(
                    MIN_CAPTURE_INTERVAL_MINUTES,
                    MAX_CAPTURE_INTERVAL_MINUTES
                )
            )
            .putInt(
                KEY_COLLECTION_INTERVAL,
                settings.collectionIntervalMinutes.coerceIn(
                    MIN_COLLECTION_INTERVAL_MINUTES,
                    MAX_COLLECTION_INTERVAL_MINUTES
                )
            )
            .putInt(
                KEY_SYNC_INTERVAL,
                settings.syncIntervalMinutes.coerceIn(
                    MIN_SYNC_INTERVAL_MINUTES,
                    MAX_SYNC_INTERVAL_MINUTES
                )
            )
            .putString(
                KEY_DEVICE_NAME,
                settings.deviceName.trim().ifBlank { defaultDeviceName() }.take(80)
            )
            .putInt(
                KEY_PHOTO_INTERVAL,
                settings.photoIntervalMinutes.coerceIn(
                    MIN_PHOTO_INTERVAL_MINUTES,
                    MAX_PHOTO_INTERVAL_MINUTES
                )
            )
            .putString(KEY_PHOTO_CAMERA, camera)
            .apply()
        if (previousUrl != baseUrl) {
            statePrefs(context).edit().remove(KEY_SENT_DEVICE_NAME).apply()
        }
    }

    fun normalizeBaseUrl(raw: String): String = raw.trim().trimEnd('/')

    fun isValidBaseUrl(raw: String): Boolean {
        val normalized = normalizeBaseUrl(raw)
        if (normalized.isEmpty()) return false
        val uri = try {
            Uri.parse(normalized)
        } catch (t: Throwable) {
            return false
        }
        val scheme = uri.scheme?.lowercase()
        val host = uri.host
        return (scheme == "http" || scheme == "https") && !host.isNullOrBlank()
    }

    fun ingestUrl(baseUrl: String): String = normalizeBaseUrl(baseUrl) + "/api/ingest"

    fun photosUploadUrl(baseUrl: String): String = normalizeBaseUrl(baseUrl) + "/api/photos"

    fun devicesUrl(baseUrl: String): String = normalizeBaseUrl(baseUrl) + "/api/devices"

    fun healthUrl(baseUrl: String): String = normalizeBaseUrl(baseUrl) + "/api/health"

    fun deviceId(context: Context): String {
        val p = prefs(context)
        p.getString(KEY_DEVICE_ID, null)?.let { return it }
        val generated = UUID.randomUUID().toString()
        p.edit().putString(KEY_DEVICE_ID, generated).apply()
        return generated
    }

    fun needsDeviceRegistration(context: Context, deviceName: String): Boolean {
        val name = deviceName.trim().ifBlank { defaultDeviceName() }.take(80)
        return statePrefs(context).getString(KEY_SENT_DEVICE_NAME, null) != name
    }

    fun markDeviceRegistered(context: Context, deviceName: String) {
        val name = deviceName.trim().ifBlank { defaultDeviceName() }.take(80)
        statePrefs(context).edit().putString(KEY_SENT_DEVICE_NAME, name).apply()
    }

    fun status(context: Context): SyncStatus {
        val p = statePrefs(context)
        return SyncStatus(
            lastAttemptAt = p.getLong(KEY_LAST_ATTEMPT, 0L).takeIf { it > 0L },
            lastSuccessAt = p.getLong(KEY_LAST_SUCCESS, 0L).takeIf { it > 0L },
            lastError = p.getString(KEY_LAST_ERROR, null)?.takeIf { it.isNotBlank() },
            lastLocations = p.getInt(KEY_LAST_LOCATIONS, 0),
            lastNotifications = p.getInt(KEY_LAST_NOTIFICATIONS, 0)
        )
    }

    fun recordAttempt(context: Context, at: Long) {
        statePrefs(context).edit().putLong(KEY_LAST_ATTEMPT, at).apply()
    }

    fun recordSuccess(context: Context, locations: Int, notifications: Int, at: Long) {
        statePrefs(context).edit()
            .putLong(KEY_LAST_SUCCESS, at)
            .putInt(KEY_LAST_LOCATIONS, locations)
            .putInt(KEY_LAST_NOTIFICATIONS, notifications)
            .remove(KEY_LAST_ERROR)
            .apply()
    }

    fun appliedConfigAt(context: Context): Long =
        statePrefs(context).getLong(KEY_APPLIED_CONFIG_AT, 0L)

    fun markConfigApplied(context: Context, updatedAt: Long) {
        statePrefs(context).edit().putLong(KEY_APPLIED_CONFIG_AT, updatedAt).apply()
    }

    fun recordError(context: Context, message: String, at: Long) {
        statePrefs(context).edit()
            .putLong(KEY_LAST_ATTEMPT, at)
            .putString(KEY_LAST_ERROR, message.take(200))
            .apply()
    }

    fun syncFailures(context: Context): Int =
        statePrefs(context).getInt(KEY_SYNC_FAILURES, 0)

    fun recordSyncFailure(context: Context): Int {
        val next = syncFailures(context) + 1
        statePrefs(context).edit().putInt(KEY_SYNC_FAILURES, next).apply()
        return next
    }

    fun resetSyncFailures(context: Context) {
        val p = statePrefs(context)
        if (p.getInt(KEY_SYNC_FAILURES, 0) != 0) {
            p.edit().putInt(KEY_SYNC_FAILURES, 0).apply()
        }
    }

    fun usageCursor(context: Context): Long =
        statePrefs(context).getLong(KEY_USAGE_CURSOR, 0L)

    fun setUsageCursor(context: Context, ts: Long) {
        statePrefs(context).edit().putLong(KEY_USAGE_CURSOR, ts).apply()
    }

    fun callLogCursor(context: Context): Long =
        statePrefs(context).getLong(KEY_CALL_LOG_CURSOR, 0L)

    fun setCallLogCursor(context: Context, ts: Long) {
        statePrefs(context).edit().putLong(KEY_CALL_LOG_CURSOR, ts).apply()
    }

    fun contactsHash(context: Context): String? =
        statePrefs(context).getString(KEY_CONTACTS_HASH, null)

    fun setContactsHash(context: Context, hash: String) {
        statePrefs(context).edit().putString(KEY_CONTACTS_HASH, hash).apply()
    }

    fun contactsDirty(context: Context): Boolean =
        statePrefs(context).getBoolean(KEY_CONTACTS_DIRTY, false)

    fun setContactsDirty(context: Context, dirty: Boolean) {
        statePrefs(context).edit().putBoolean(KEY_CONTACTS_DIRTY, dirty).apply()
    }
}
