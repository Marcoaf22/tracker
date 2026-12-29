package com.marco.tracker

import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

sealed class RemoteResult<out T> {
    data class Success<T>(val value: T) : RemoteResult<T>()
    data class Error(val message: String, val code: Int? = null) : RemoteResult<Nothing>()
}

data class RemotePhotoConfig(
    val captureIntervalMinutes: Int?,
    val syncIntervalMinutes: Int?,
    val photoIntervalMinutes: Int?,
    val photosEnabled: Boolean?,
    val photoCamera: String?,
    val configUpdatedAt: Long?
)

data class RemoteDevice(
    val deviceId: String,
    val displayName: String,
    val createdAt: Long,
    val lastSeenAt: Long,
    val locations: Int,
    val notifications: Int,
    val photos: Int,
    val latestLocation: LocationRecord?
)

object RemoteApi {

    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 20_000
    private const val MAX_RESPONSE_BYTES = 16 * 1024 * 1024

    private data class Config(
        val baseUrl: String,
        val token: String,
        val deviceId: String
    )

    fun loadDevices(context: Context): RemoteResult<List<RemoteDevice>> {
        val config = when (val result = config(context)) {
            is RemoteResult.Success -> result.value
            is RemoteResult.Error -> return result
        }
        val json = when (
            val result = requestJson(
                context,
                SyncSettingsStore.devicesUrl(config.baseUrl),
                config
            )
        ) {
            is RemoteResult.Success -> result.value
            is RemoteResult.Error -> return result
        }
        val array = json.optJSONArray("devices")
            ?: return RemoteResult.Error(context.getString(R.string.remote_error_invalid_response))
        val devices = ArrayList<RemoteDevice>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val deviceId = optionalString(obj, "device_id") ?: continue
            val name = optionalString(obj, "display_name") ?: deviceId
            devices.add(
                RemoteDevice(
                    deviceId = deviceId,
                    displayName = name,
                    createdAt = obj.optLong("created_at", 0L),
                    lastSeenAt = obj.optLong("last_seen_at", 0L),
                    locations = obj.optInt("locations", 0),
                    notifications = obj.optInt("notifications", 0),
                    photos = obj.optInt("photos", 0),
                    latestLocation = obj.optJSONObject("latest_location")?.let { parseLocation(it) }
                )
            )
        }
        return RemoteResult.Success(devices)
    }

    fun loadLocations(context: Context, deviceId: String): RemoteResult<List<LocationRecord>> {
        val config = when (val result = config(context)) {
            is RemoteResult.Success -> result.value
            is RemoteResult.Error -> return result
        }
        val url = SyncSettingsStore.devicesUrl(config.baseUrl) +
            "/" + Uri.encode(deviceId) + "/locations"
        val json = when (val result = requestJson(context, url, config)) {
            is RemoteResult.Success -> result.value
            is RemoteResult.Error -> return result
        }
        val array = json.optJSONArray("locations")
            ?: return RemoteResult.Error(context.getString(R.string.remote_error_invalid_response))
        val locations = ArrayList<LocationRecord>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            parseLocation(obj)?.let { locations.add(it) }
        }
        return RemoteResult.Success(locations.sortedBy { it.ts })
    }

    fun loadNotifications(
        context: Context,
        deviceId: String
    ): RemoteResult<List<Pair<Long, NotificationRow>>> {
        val config = when (val result = config(context)) {
            is RemoteResult.Success -> result.value
            is RemoteResult.Error -> return result
        }
        val url = SyncSettingsStore.devicesUrl(config.baseUrl) +
            "/" + Uri.encode(deviceId) + "/notifications"
        val json = when (val result = requestJson(context, url, config)) {
            is RemoteResult.Success -> result.value
            is RemoteResult.Error -> return result
        }
        val array = json.optJSONArray("notifications")
            ?: return RemoteResult.Error(context.getString(R.string.remote_error_invalid_response))
        val rows = ArrayList<Pair<Long, NotificationRow>>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val id = obj.optLong("id", 0L)
            val packageName = optionalString(obj, "package") ?: ""
            val appLabel = optionalString(obj, "app_label") ?: packageName
            rows.add(
                id to NotificationRow(
                    key = optionalString(obj, "key") ?: "",
                    packageName = packageName,
                    appLabel = appLabel,
                    title = optionalString(obj, "title"),
                    text = optionalString(obj, "text"),
                    bigText = optionalString(obj, "big_text"),
                    textLines = optionalString(obj, "text_lines"),
                    subText = optionalString(obj, "sub_text"),
                    category = optionalString(obj, "category"),
                    postTime = obj.optLong("post_time", 0L),
                    loggedAt = obj.optLong("logged_at", 0L),
                    ongoing = obj.optBoolean("ongoing", false)
                )
            )
        }
        return RemoteResult.Success(rows)
    }

    fun loadPhotos(context: Context, deviceId: String): RemoteResult<List<RemotePhoto>> {
        val config = when (val result = config(context)) {
            is RemoteResult.Success -> result.value
            is RemoteResult.Error -> return result
        }
        val url = SyncSettingsStore.devicesUrl(config.baseUrl) +
            "/" + Uri.encode(deviceId) + "/photos"
        val json = when (val result = requestJson(context, url, config)) {
            is RemoteResult.Success -> result.value
            is RemoteResult.Error -> return result
        }
        val array = json.optJSONArray("photos")
            ?: return RemoteResult.Error(context.getString(R.string.remote_error_invalid_response))
        val rows = ArrayList<RemotePhoto>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val id = obj.optLong("id", 0L)
            rows.add(
                RemotePhoto(
                    id = id,
                    ts = obj.optLong("ts", 0L),
                    camera = optionalString(obj, "camera") ?: "back",
                    width = if (obj.isNull("width")) null else obj.optInt("width"),
                    height = if (obj.isNull("height")) null else obj.optInt("height"),
                    sizeBytes = obj.optInt("size_bytes", 0),
                    signedUrl = optionalString(obj, "signed_url")
                )
            )
        }
        return RemoteResult.Success(rows)
    }

    fun loadUsage(context: Context, deviceId: String): RemoteResult<List<UsageEventRow>> {
        val config = when (val result = config(context)) {
            is RemoteResult.Success -> result.value
            is RemoteResult.Error -> return result
        }
        val url = SyncSettingsStore.devicesUrl(config.baseUrl) +
            "/" + Uri.encode(deviceId) + "/usage"
        val json = when (val result = requestJson(context, url, config)) {
            is RemoteResult.Success -> result.value
            is RemoteResult.Error -> return result
        }
        val array = json.optJSONArray("usage")
            ?: return RemoteResult.Error(context.getString(R.string.remote_error_invalid_response))
        val rows = ArrayList<UsageEventRow>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val id = obj.optLong("id", 0L)
            rows.add(
                UsageEventRow(
                    id = id,
                    ts = obj.optLong("ts", 0L),
                    type = optionalString(obj, "type") ?: "",
                    packageName = optionalString(obj, "package") ?: "",
                    appLabel = optionalString(obj, "app_label"),
                    className = optionalString(obj, "class_name")
                )
            )
        }
        return RemoteResult.Success(rows.sortedBy { it.ts })
    }

    fun loadCalls(context: Context, deviceId: String): RemoteResult<List<CallLogRow>> {
        val config = when (val result = config(context)) {
            is RemoteResult.Success -> result.value
            is RemoteResult.Error -> return result
        }
        val url = SyncSettingsStore.devicesUrl(config.baseUrl) +
            "/" + Uri.encode(deviceId) + "/calls"
        val json = when (val result = requestJson(context, url, config)) {
            is RemoteResult.Success -> result.value
            is RemoteResult.Error -> return result
        }
        val array = json.optJSONArray("calls")
            ?: return RemoteResult.Error(context.getString(R.string.remote_error_invalid_response))
        val rows = ArrayList<CallLogRow>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            rows.add(
                CallLogRow(
                    id = obj.optLong("id", 0L),
                    ts = obj.optLong("ts", 0L),
                    number = optionalString(obj, "number") ?: "",
                    cachedName = optionalString(obj, "cached_name"),
                    type = optionalString(obj, "type") ?: "other",
                    durationSeconds = obj.optInt("duration_s", 0)
                )
            )
        }
        return RemoteResult.Success(rows)
    }

    fun loadContacts(context: Context, deviceId: String): RemoteResult<List<ContactRow>> {
        val config = when (val result = config(context)) {
            is RemoteResult.Success -> result.value
            is RemoteResult.Error -> return result
        }
        val url = SyncSettingsStore.devicesUrl(config.baseUrl) +
            "/" + Uri.encode(deviceId) + "/contacts"
        val json = when (val result = requestJson(context, url, config)) {
            is RemoteResult.Success -> result.value
            is RemoteResult.Error -> return result
        }
        val array = json.optJSONArray("contacts")
            ?: return RemoteResult.Error(context.getString(R.string.remote_error_invalid_response))
        val rows = ArrayList<ContactRow>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val phone = optionalString(obj, "phone") ?: continue
            rows.add(
                ContactRow(
                    phone = phone,
                    displayName = optionalString(obj, "display_name") ?: phone
                )
            )
        }
        return RemoteResult.Success(rows)
    }

    fun loadContext(context: Context, deviceId: String): RemoteResult<List<DeviceContextRow>> {
        val config = when (val result = config(context)) {
            is RemoteResult.Success -> result.value
            is RemoteResult.Error -> return result
        }
        val url = SyncSettingsStore.devicesUrl(config.baseUrl) +
            "/" + Uri.encode(deviceId) + "/context"
        val json = when (val result = requestJson(context, url, config)) {
            is RemoteResult.Success -> result.value
            is RemoteResult.Error -> return result
        }
        val array = json.optJSONArray("context")
            ?: return RemoteResult.Error(context.getString(R.string.remote_error_invalid_response))
        val rows = ArrayList<DeviceContextRow>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            rows.add(
                DeviceContextRow(
                    id = obj.optLong("id", 0L),
                    ts = obj.optLong("ts", 0L),
                    batteryPct = if (obj.isNull("battery_pct")) null else obj.optInt("battery_pct"),
                    charging = obj.optBoolean("charging", false),
                    transport = optionalString(obj, "transport"),
                    ssid = optionalString(obj, "ssid"),
                    bssid = optionalString(obj, "bssid"),
                    publicIp = optionalString(obj, "public_ip")
                )
            )
        }
        return RemoteResult.Success(rows)
    }

    fun loadDeviceConfig(context: Context, deviceId: String): RemoteResult<RemotePhotoConfig> {
        val config = when (val result = config(context)) {
            is RemoteResult.Success -> result.value
            is RemoteResult.Error -> return result
        }
        val url = SyncSettingsStore.devicesUrl(config.baseUrl) +
            "/" + Uri.encode(deviceId) + "/config"
        val json = when (val result = requestJson(context, url, config)) {
            is RemoteResult.Success -> result.value
            is RemoteResult.Error -> return result
        }
        val obj = json.optJSONObject("config")
            ?: return RemoteResult.Error(context.getString(R.string.remote_error_invalid_response))
        return RemoteResult.Success(parseRemoteConfig(obj))
    }

    fun updateDeviceConfig(
        context: Context,
        deviceId: String,
        patch: RemotePhotoConfig
    ): RemoteResult<RemotePhotoConfig> {
        val config = when (val result = config(context)) {
            is RemoteResult.Success -> result.value
            is RemoteResult.Error -> return result
        }
        val url = SyncSettingsStore.devicesUrl(config.baseUrl) +
            "/" + Uri.encode(deviceId) + "/config"
        val body = JSONObject().apply {
            put("capture_interval_minutes", patch.captureIntervalMinutes ?: JSONObject.NULL)
            put("sync_interval_minutes", patch.syncIntervalMinutes ?: JSONObject.NULL)
            put("photo_interval_minutes", patch.photoIntervalMinutes ?: JSONObject.NULL)
            put("photos_enabled", patch.photosEnabled ?: JSONObject.NULL)
            put("photo_camera", patch.photoCamera ?: JSONObject.NULL)
        }
        var connection: HttpURLConnection? = null
        try {
            val bytes = body.toString().toByteArray(Charsets.UTF_8)
            connection = URL(url).openConnection() as HttpURLConnection
            connection.requestMethod = "PUT"
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("User-Agent", SyncSettingsStore.USER_AGENT)
            connection.setRequestProperty("X-Device-Id", config.deviceId)
            connection.setRequestProperty("Authorization", "Bearer ${config.token}")
            connection.setFixedLengthStreamingMode(bytes.size)
            connection.outputStream.use { it.write(bytes) }
            val code = connection.responseCode
            if (code !in 200..299) {
                val message = when (code) {
                    HttpURLConnection.HTTP_UNAUTHORIZED ->
                        context.getString(R.string.remote_error_unauthorized)
                    HttpURLConnection.HTTP_NOT_FOUND ->
                        context.getString(R.string.remote_error_device_not_found)
                    else -> context.getString(R.string.remote_error_http, code)
                }
                return RemoteResult.Error(message, code)
            }
            val raw = connection.inputStream.use { readLimited(it) }
            val json = JSONObject(raw.toString(Charsets.UTF_8))
            val obj = json.optJSONObject("config")
                ?: return RemoteResult.Error(context.getString(R.string.remote_error_invalid_response))
            return RemoteResult.Success(parseRemoteConfig(obj))
        } catch (t: Throwable) {
            val message = (t.message ?: t.javaClass.simpleName).take(120)
            return RemoteResult.Error(context.getString(R.string.remote_error_connection, message))
        } finally {
            connection?.disconnect()
        }
    }

    private fun parseRemoteConfig(obj: JSONObject): RemotePhotoConfig = RemotePhotoConfig(
        captureIntervalMinutes = if (obj.isNull("capture_interval_minutes")) null else obj.optInt("capture_interval_minutes"),
        syncIntervalMinutes = if (obj.isNull("sync_interval_minutes")) null else obj.optInt("sync_interval_minutes"),
        photoIntervalMinutes = if (obj.isNull("photo_interval_minutes")) null else obj.optInt("photo_interval_minutes"),
        photosEnabled = if (obj.isNull("photos_enabled")) null else obj.optBoolean("photos_enabled"),
        photoCamera = optionalString(obj, "photo_camera"),
        configUpdatedAt = if (obj.isNull("config_updated_at")) null else obj.optLong("config_updated_at")
    )

    fun testConnection(
        context: Context,
        baseUrl: String,
        token: String
    ): RemoteResult<Int> {
        if (!SyncSettingsStore.isValidBaseUrl(baseUrl)) {
            return RemoteResult.Error(context.getString(R.string.settings_error_url))
        }
        if (token.isBlank()) {
            return RemoteResult.Error(context.getString(R.string.settings_error_token))
        }
        var connection: HttpURLConnection? = null
        try {
            connection = URL(SyncSettingsStore.devicesUrl(baseUrl))
                .openConnection() as HttpURLConnection
            connection.requestMethod = "GET"
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("User-Agent", SyncSettingsStore.USER_AGENT)
            connection.setRequestProperty("X-Device-Id", SyncSettingsStore.deviceId(context))
            connection.setRequestProperty("Authorization", "Bearer ${token.trim()}")
            val code = connection.responseCode
            return when {
                code in 200..299 -> RemoteResult.Success(code)
                code == HttpURLConnection.HTTP_UNAUTHORIZED ->
                    RemoteResult.Error(
                        context.getString(R.string.settings_test_unauthorized),
                        code
                    )
                else -> RemoteResult.Error(
                    context.getString(R.string.settings_test_http, code),
                    code
                )
            }
        } catch (t: Throwable) {
            return RemoteResult.Error((t.message ?: t.javaClass.simpleName).take(120))
        } finally {
            connection?.disconnect()
        }
    }

    private fun config(context: Context): RemoteResult<Config> {
        val settings = SyncSettingsStore.load(context)
        if (!SyncSettingsStore.isValidBaseUrl(settings.baseUrl)) {
            return RemoteResult.Error(context.getString(R.string.remote_error_url))
        }
        if (settings.token.isBlank()) {
            return RemoteResult.Error(context.getString(R.string.remote_error_token))
        }
        return RemoteResult.Success(
            Config(
                baseUrl = settings.baseUrl,
                token = settings.token,
                deviceId = SyncSettingsStore.deviceId(context)
            )
        )
    }

    private fun requestJson(
        context: Context,
        url: String,
        config: Config
    ): RemoteResult<JSONObject> {
        var connection: HttpURLConnection? = null
        try {
            connection = URL(url).openConnection() as HttpURLConnection
            connection.requestMethod = "GET"
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("User-Agent", SyncSettingsStore.USER_AGENT)
            connection.setRequestProperty("X-Device-Id", config.deviceId)
            connection.setRequestProperty("Authorization", "Bearer ${config.token}")
            val code = connection.responseCode
            if (code !in 200..299) {
                val message = when (code) {
                    HttpURLConnection.HTTP_UNAUTHORIZED ->
                        context.getString(R.string.remote_error_unauthorized)
                    HttpURLConnection.HTTP_NOT_FOUND ->
                        context.getString(R.string.remote_error_device_not_found)
                    else -> context.getString(R.string.remote_error_http, code)
                }
                return RemoteResult.Error(message, code)
            }
            val raw = connection.inputStream.use { readLimited(it) }
            val json = try {
                JSONObject(raw.toString(Charsets.UTF_8))
            } catch (t: Throwable) {
                return RemoteResult.Error(
                    context.getString(R.string.remote_error_invalid_response)
                )
            }
            return RemoteResult.Success(json)
        } catch (t: Throwable) {
            val message = (t.message ?: t.javaClass.simpleName).take(120)
            return RemoteResult.Error(
                context.getString(R.string.remote_error_connection, message)
            )
        } finally {
            connection?.disconnect()
        }
    }

    private fun readLimited(stream: java.io.InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val read = stream.read(buffer)
            if (read < 0) break
            total += read
            if (total > MAX_RESPONSE_BYTES) {
                throw IOException("Respuesta demasiado grande")
            }
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    private fun parseLocation(obj: JSONObject): LocationRecord? {
        val lat = nullableDouble(obj, "lat") ?: return null
        val lon = nullableDouble(obj, "lon") ?: return null
        return LocationRecord(
            id = obj.optLong("id", 0L),
            ts = obj.optLong("ts", 0L),
            lat = lat,
            lon = lon,
            accuracy = nullableDouble(obj, "accuracy"),
            altitude = nullableDouble(obj, "altitude"),
            speed = nullableDouble(obj, "speed"),
            provider = optionalString(obj, "provider")
        )
    }

    private fun nullableDouble(obj: JSONObject, key: String): Double? {
        if (obj.isNull(key)) return null
        val value = obj.optDouble(key, Double.NaN)
        return if (value.isNaN() || value.isInfinite()) null else value
    }

    private fun optionalString(obj: JSONObject, key: String): String? {
        if (obj.isNull(key)) return null
        return obj.optString(key, "").takeIf { it.isNotEmpty() }
    }
}
