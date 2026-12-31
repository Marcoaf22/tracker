package com.marco.tracker

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

object SyncManager {

    private const val TAG = "SyncManager"
    private const val BATCH_LIMIT = 200
    private const val MAX_BATCHES = 50
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 20_000

    private val running = AtomicBoolean(false)

    data class Result(
        val ok: Boolean,
        val locations: Int,
        val notifications: Int,
        val error: String? = null,
        val skipped: Boolean = false
    )

    private data class Batch(
        val locations: List<Pair<Long, LocationRecord>>,
        val notifications: List<Pair<Long, NotificationRow>>,
        val usage: List<Pair<Long, UsageEventRow>>,
        val context: List<Pair<Long, DeviceContextRow>>,
        val calls: List<Pair<Long, CallLogRow>>,
        val contacts: List<ContactRow>?,
        val contactsHash: String?
    ) {
        fun isEmpty(): Boolean =
            locations.isEmpty() &&
                notifications.isEmpty() &&
                usage.isEmpty() &&
                context.isEmpty() &&
                calls.isEmpty() &&
                contacts == null
    }

    fun syncNow(context: Context): Result {
        val app = context.applicationContext
        val settings = SyncSettingsStore.load(app)
        if (!settings.enabled) {
            TrackerLog.i(app, TAG, "Sync omitido: envio desactivado")
            return Result(false, 0, 0, "Envio desactivado", skipped = true)
        }
        if (settings.token.isBlank()) {
            val message = "Token requerido"
            TrackerLog.w(app, TAG, "Sync omitido: token vacio")
            SyncSettingsStore.recordError(app, message, System.currentTimeMillis())
            return Result(false, 0, 0, message)
        }
        if (!running.compareAndSet(false, true)) {
            TrackerLog.i(app, TAG, "Sync omitido: ya hay una sincronizacion en curso")
            return Result(false, 0, 0, "Sincronizacion en curso", skipped = true)
        }
        TrackerLog.i(app, TAG, "Sync iniciado")
        var totalLocations = 0
        var totalNotifications = 0
        try {
            val attemptAt = System.currentTimeMillis()
            SyncSettingsStore.recordAttempt(app, attemptAt)
            val db = DbHelper.get(app)
            val deviceId = SyncSettingsStore.deviceId(app)

            for (round in 0 until MAX_BATCHES) {
                val locations = db.pendingLocations(BATCH_LIMIT)
                val notifications = db.pendingNotifications(BATCH_LIMIT)
                val usage = db.pendingUsage(BATCH_LIMIT)
                val context = db.pendingContext(BATCH_LIMIT)
                val calls = db.pendingCalls(BATCH_LIMIT)
                val contactsDirty = SyncSettingsStore.contactsDirty(app)
                val contacts = if (contactsDirty) db.allContacts() else null
                val contactsHash = if (contactsDirty) SyncSettingsStore.contactsHash(app) else null
                val batch = Batch(
                    locations,
                    notifications,
                    usage,
                    context,
                    calls,
                    contacts,
                    contactsHash
                )
                if (batch.isEmpty()) {
                    if (SyncSettingsStore.needsDeviceRegistration(app, settings.deviceName)) {
                        val (code, body) = postBatch(settings, deviceId, batch)
                        if (code !in 200..299) {
                            val message = httpError(code)
                            SyncSettingsStore.recordError(app, message, System.currentTimeMillis())
                            TrackerLog.w(app, TAG, "Registro de dispositivo fallo: $message")
                            return Result(false, totalLocations, totalNotifications, message)
                        }
                        SyncSettingsStore.markDeviceRegistered(app, settings.deviceName)
                        applyRemoteConfig(app, body)
                        continue
                    }
                    uploadPendingPhotos(app, db, settings, deviceId)
                    reconcilePhotoService(app)
                    val now = System.currentTimeMillis()
                    SyncSettingsStore.recordSuccess(app, totalLocations, totalNotifications, now)
                    TrackerLog.i(
                        app,
                        TAG,
                        "Sync OK locations=$totalLocations notifications=$totalNotifications"
                    )
                    return Result(true, totalLocations, totalNotifications)
                }

                val (code, body) = postBatch(settings, deviceId, batch)
                if (code !in 200..299) {
                    val message = httpError(code)
                    SyncSettingsStore.recordError(app, message, System.currentTimeMillis())
                    TrackerLog.w(app, TAG, "Sync fallo: $message")
                    return Result(false, totalLocations, totalNotifications, message)
                }

                if (!isAcknowledged(body, batch)) {
                    val message = "El backend no confirmo los datos nuevos"
                    SyncSettingsStore.recordError(app, message, System.currentTimeMillis())
                    TrackerLog.w(app, TAG, "Sync sin confirmacion: $message")
                    return Result(false, totalLocations, totalNotifications, message)
                }

                SyncSettingsStore.markDeviceRegistered(app, settings.deviceName)
                applyRemoteConfig(app, body)
                val syncedAt = System.currentTimeMillis()
                db.markLocationsSynced(locations.map { it.first }, syncedAt)
                db.markNotificationsSynced(notifications.map { it.first }, syncedAt)
                db.markUsageSynced(usage.map { it.first })
                db.markContextSynced(context.map { it.first })
                db.markCallsSynced(calls.map { it.first })
                clearContactsDirtyIfUnchanged(app, contacts != null, contactsHash)
                totalLocations += locations.size
                totalNotifications += notifications.size
            }

            uploadPendingPhotos(app, db, settings, deviceId)
            reconcilePhotoService(app)
            val now = System.currentTimeMillis()
            SyncSettingsStore.recordSuccess(app, totalLocations, totalNotifications, now)
            TrackerLog.i(
                app,
                TAG,
                "Sync OK (limite de lotes) locations=$totalLocations notifications=$totalNotifications"
            )
            return Result(true, totalLocations, totalNotifications)
        } catch (t: Throwable) {
            val message = (t.message ?: t.javaClass.simpleName).take(160)
            SyncSettingsStore.recordError(app, message, System.currentTimeMillis())
            TrackerLog.w(app, TAG, "Sync error: ${t.javaClass.simpleName}: $message")
            return Result(false, totalLocations, totalNotifications, message)
        } finally {
            running.set(false)
        }
    }

    private fun reconcilePhotoService(app: Context) {
        if (PhotoCaptureService.isRunning) return
        if (!PhotoCaptureService.hasCameraPermission(app)) return
        if (!PhotoCaptureService.syncState(app)) {
            TrackerLog.w(app, TAG, "No se pudo reconciliar PhotoCaptureService durante sync")
        }
    }

    private fun uploadPendingPhotos(
        app: Context,
        db: DbHelper,
        settings: SyncSettings,
        deviceId: String
    ) {
        val photos = db.pendingPhotos(10)
        for (photo in photos) {
            val file = java.io.File(photo.filePath)
            if (!file.exists()) {
                db.markPhotoSynced(photo.id, System.currentTimeMillis())
                continue
            }
            val bytes = try {
                file.readBytes()
            } catch (t: Throwable) {
                TrackerLog.w(app, TAG, "No se pudo leer foto id=${photo.id}: ${t.message}")
                continue
            }
            val code = try {
                postPhoto(settings, deviceId, photo, bytes)
            } catch (t: Throwable) {
                TrackerLog.w(app, TAG, "Error subiendo foto id=${photo.id}: ${t.message}")
                break
            }
            if (code in 200..299) {
                val now = System.currentTimeMillis()
                db.markPhotoSynced(photo.id, now)
                file.delete()
                TrackerLog.i(app, TAG, "Foto subida y eliminada local id=${photo.id} (${bytes.size / 1024}KB)")
            } else {
                TrackerLog.w(app, TAG, "Upload foto id=${photo.id} fallo: HTTP $code")
                if (code == HttpURLConnection.HTTP_UNAUTHORIZED) break
            }
        }
    }

    private fun postPhoto(
        settings: SyncSettings,
        deviceId: String,
        photo: PhotoRow,
        bytes: ByteArray
    ): Int {
        val connection = URL(SyncSettingsStore.photosUploadUrl(settings.baseUrl))
            .openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "image/jpeg")
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("User-Agent", SyncSettingsStore.USER_AGENT)
            connection.setRequestProperty("X-Device-Id", deviceId)
            connection.setRequestProperty("X-Device-Name", settings.deviceName)
            connection.setRequestProperty("X-Photo-Id", photo.id.toString())
            connection.setRequestProperty("X-Photo-Ts", photo.ts.toString())
            connection.setRequestProperty("X-Photo-Camera", photo.camera)
            photo.width?.let { connection.setRequestProperty("X-Photo-Width", it.toString()) }
            photo.height?.let { connection.setRequestProperty("X-Photo-Height", it.toString()) }
            if (settings.token.isNotBlank()) {
                connection.setRequestProperty("Authorization", "Bearer ${settings.token}")
            }
            connection.setFixedLengthStreamingMode(bytes.size)
            connection.outputStream.use { it.write(bytes) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            stream?.use { input ->
                val buffer = ByteArray(1024)
                var total = 0
                while (total < 16 * 1024) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    total += read
                }
            }
            return code
        } finally {
            connection.disconnect()
        }
    }

    private fun httpError(code: Int): String =
        if (code == HttpURLConnection.HTTP_UNAUTHORIZED) "HTTP 401: token invalido"
        else "HTTP $code"

    private fun applyRemoteConfig(app: Context, responseBody: String?) {
        if (responseBody.isNullOrBlank()) return
        try {
            val root = JSONObject(responseBody)
            val cfg = root.optJSONObject("config") ?: return
            val updatedAt = if (cfg.isNull("config_updated_at")) 0L else cfg.optLong("config_updated_at", 0L)
            if (updatedAt <= 0L || updatedAt <= SyncSettingsStore.appliedConfigAt(app)) return

            val current = SyncSettingsStore.load(app)
            val nextCapture = if (cfg.isNull("capture_interval_minutes")) {
                current.captureIntervalMinutes
            } else {
                cfg.optInt("capture_interval_minutes", current.captureIntervalMinutes)
            }
            val nextCollection = if (cfg.isNull("collection_interval_minutes")) {
                current.collectionIntervalMinutes
            } else {
                cfg.optInt("collection_interval_minutes", current.collectionIntervalMinutes)
            }
            val nextSync = if (cfg.isNull("sync_interval_minutes")) {
                current.syncIntervalMinutes
            } else {
                cfg.optInt("sync_interval_minutes", current.syncIntervalMinutes)
            }
            val nextPhotoInterval = if (cfg.isNull("photo_interval_minutes")) {
                current.photoIntervalMinutes
            } else {
                cfg.optInt("photo_interval_minutes", current.photoIntervalMinutes)
            }
            val nextPhotoCamera = if (cfg.isNull("photo_camera")) {
                current.photoCamera
            } else {
                SyncSettingsStore.normalizeCamera(cfg.optString("photo_camera", current.photoCamera))
            }

            val updated = current.copy(
                captureIntervalMinutes = nextCapture,
                collectionIntervalMinutes = nextCollection,
                syncIntervalMinutes = nextSync,
                photoIntervalMinutes = nextPhotoInterval,
                photoCamera = nextPhotoCamera
            )
            SyncSettingsStore.save(app, updated)
            SyncSettingsStore.markConfigApplied(app, updatedAt)
            TrackerService.requestRefresh(app)
            SyncScheduler.reschedule(app)
            val photoStarted = PhotoCaptureService.syncState(app, refresh = true)
            if (!PhotoCaptureService.hasCameraPermission(app)) {
                TrackerLog.w(app, TAG, "Captura de fotos pendiente: falta permiso CAMERA; se pedira al abrir la app")
            } else if (!photoStarted) {
                TrackerLog.w(
                    app,
                    TAG,
                    "PhotoCaptureService no pudo iniciarse; se reintentara al abrir la app"
                )
            }
            TrackerLog.i(
                app,
                TAG,
                "Config remota aplicada updatedAt=$updatedAt loc=${updated.captureIntervalMinutes}m rec=${updated.collectionIntervalMinutes}m sync=${updated.syncIntervalMinutes}m photo=${updated.photoIntervalMinutes}m"
            )
        } catch (t: Throwable) {
            TrackerLog.w(app, TAG, "No se pudo aplicar config remota: ${t.message}")
        }
    }

    private fun isAcknowledged(body: String?, batch: Batch): Boolean {
        val needsUsage = batch.usage.isNotEmpty()
        val needsContext = batch.context.isNotEmpty()
        val needsCalls = batch.calls.isNotEmpty()
        val needsContacts = batch.contacts != null
        if (!needsUsage && !needsContext && !needsCalls && !needsContacts) return true
        if (body.isNullOrBlank()) return false
        return try {
            val root = JSONObject(body)
            val received = root.optJSONObject("received") ?: return false
            val inserted = root.optJSONObject("inserted") ?: return false
            (!needsUsage || (received.has("usage") && inserted.has("usage"))) &&
                (!needsContext || (received.has("context") && inserted.has("context"))) &&
                (!needsCalls || (received.has("calls") && inserted.has("calls"))) &&
                (!needsContacts || (received.has("contacts") && inserted.has("contacts")))
        } catch (t: Throwable) {
            false
        }
    }

    private fun clearContactsDirtyIfUnchanged(
        app: Context,
        contactsSent: Boolean,
        sentHash: String?
    ) {
        if (!contactsSent) return
        if (SyncSettingsStore.contactsHash(app) == sentHash) {
            SyncSettingsStore.setContactsDirty(app, false)
        }
    }

    private fun postBatch(
        settings: SyncSettings,
        deviceId: String,
        batch: Batch
    ): Pair<Int, String?> {
        val root = JSONObject()
        root.put("device_id", deviceId)
        root.put("device_name", settings.deviceName)
        root.put("batch_id", UUID.randomUUID().toString())
        root.put("sent_at", System.currentTimeMillis())

        val locationsArray = JSONArray()
        batch.locations.forEach { (id, row) ->
            locationsArray.put(JSONObject().apply {
                put("id", id)
                put("ts", row.ts)
                put("lat", row.lat)
                put("lon", row.lon)
                put("accuracy", row.accuracy ?: JSONObject.NULL)
                put("altitude", row.altitude ?: JSONObject.NULL)
                put("speed", row.speed ?: JSONObject.NULL)
                put("provider", row.provider ?: JSONObject.NULL)
            })
        }
        root.put("locations", locationsArray)

        val notificationsArray = JSONArray()
        batch.notifications.forEach { (id, row) ->
            notificationsArray.put(JSONObject().apply {
                put("id", id)
                put("key", row.key)
                put("package", row.packageName)
                put("app_label", row.appLabel)
                put("title", row.title ?: JSONObject.NULL)
                put("text", row.text ?: JSONObject.NULL)
                put("big_text", row.bigText ?: JSONObject.NULL)
                put("text_lines", row.textLines ?: JSONObject.NULL)
                put("sub_text", row.subText ?: JSONObject.NULL)
                put("category", row.category ?: JSONObject.NULL)
                put("post_time", row.postTime)
                put("logged_at", row.loggedAt)
                put("ongoing", row.ongoing)
            })
        }
        root.put("notifications", notificationsArray)

        val usageArray = JSONArray()
        batch.usage.forEach { (id, row) ->
            usageArray.put(JSONObject().apply {
                put("id", id)
                put("ts", row.ts)
                put("type", row.type)
                put("package", row.packageName)
                put("app_label", row.appLabel ?: JSONObject.NULL)
                put("class_name", row.className ?: JSONObject.NULL)
            })
        }
        root.put("usage", usageArray)

        val contextArray = JSONArray()
        batch.context.forEach { (id, row) ->
            contextArray.put(JSONObject().apply {
                put("id", id)
                put("ts", row.ts)
                put("battery_pct", row.batteryPct ?: JSONObject.NULL)
                put("charging", row.charging)
                put("transport", row.transport ?: JSONObject.NULL)
                put("ssid", row.ssid ?: JSONObject.NULL)
                put("bssid", row.bssid ?: JSONObject.NULL)
            })
        }
        root.put("context", contextArray)

        val callsArray = JSONArray()
        batch.calls.forEach { (id, row) ->
            callsArray.put(JSONObject().apply {
                put("id", id)
                put("ts", row.ts)
                put("number", row.number)
                put("cached_name", row.cachedName ?: JSONObject.NULL)
                put("type", row.type)
                put("duration_s", row.durationSeconds)
            })
        }
        root.put("calls", callsArray)

        if (batch.contacts != null) {
            root.put("contacts_snapshot_id", UUID.randomUUID().toString())
            val contactsArray = JSONArray()
            batch.contacts.forEach { row ->
                contactsArray.put(JSONObject().apply {
                    put("phone", row.phone)
                    put("display_name", row.displayName)
                })
            }
            root.put("contacts", contactsArray)
        }

        val bytes = root.toString().toByteArray(Charsets.UTF_8)
        val connection = URL(SyncSettingsStore.ingestUrl(settings.baseUrl))
            .openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("User-Agent", SyncSettingsStore.USER_AGENT)
            connection.setRequestProperty("X-Device-Id", deviceId)
            if (settings.token.isNotBlank()) {
                connection.setRequestProperty("Authorization", "Bearer ${settings.token}")
            }
            connection.setFixedLengthStreamingMode(bytes.size)
            connection.outputStream.use { it.write(bytes) }

            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val responseText = stream?.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(1024)
                var total = 0
                while (total < 64 * 1024) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    out.write(buffer, 0, read)
                    total += read
                }
                out.toString(Charsets.UTF_8.name())
            }
            return code to responseText
        } finally {
            connection.disconnect()
        }
    }
}
