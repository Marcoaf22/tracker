package com.marco.tracker

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.location.Location
import android.util.Log
import java.util.concurrent.Executors

data class AppEntry(
    val packageName: String,
    val label: String,
    val count: Int
)

class DbHelper private constructor(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    private val executor = Executors.newSingleThreadExecutor()

    init {
        setWriteAheadLoggingEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE location_points (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                ts INTEGER NOT NULL,
                lat REAL NOT NULL,
                lon REAL NOT NULL,
                accuracy REAL,
                altitude REAL,
                speed REAL,
                provider TEXT,
                synced_at INTEGER
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE notification_logs (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                key TEXT NOT NULL,
                package TEXT NOT NULL,
                app_label TEXT,
                title TEXT,
                text TEXT,
                big_text TEXT,
                text_lines TEXT,
                sub_text TEXT,
                category TEXT,
                post_time INTEGER NOT NULL,
                logged_at INTEGER NOT NULL,
                ongoing INTEGER NOT NULL DEFAULT 0,
                synced_at INTEGER
            )
            """.trimIndent()
        )
        db.execSQL(
            "CREATE UNIQUE INDEX idx_notification_key_post_time ON notification_logs(key, post_time)"
        )
        createPhotoTable(db)
        createUsageTable(db)
        createContextTable(db)
        createCallLogTable(db)
        createContactsTable(db)
        createLookupIndexes(db)
        createSyncIndexes(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) createLookupIndexes(db)
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE location_points ADD COLUMN synced_at INTEGER")
            db.execSQL("ALTER TABLE notification_logs ADD COLUMN synced_at INTEGER")
            createSyncIndexes(db)
        }
        if (oldVersion < 4) {
            createPhotoTable(db)
        }
        if (oldVersion < 5) {
            db.execSQL("ALTER TABLE photo_logs ADD COLUMN is_dark INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE photo_logs ADD COLUMN luma REAL")
        }
        if (oldVersion < 6) {
            createUsageTable(db)
            createContextTable(db)
            createCallLogTable(db)
            createContactsTable(db)
            createSyncIndexes(db)
        }
    }

    private fun createUsageTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS usage_events (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                ts INTEGER NOT NULL,
                type TEXT NOT NULL,
                package TEXT NOT NULL DEFAULT '',
                app_label TEXT,
                class_name TEXT,
                synced_at INTEGER
            )
            """.trimIndent()
        )
        db.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS idx_usage_unique ON usage_events(ts, type, package)"
        )
    }

    private fun createContextTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS device_context (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                ts INTEGER NOT NULL,
                battery_pct INTEGER,
                charging INTEGER NOT NULL DEFAULT 0,
                transport TEXT,
                ssid TEXT,
                bssid TEXT,
                synced_at INTEGER
            )
            """.trimIndent()
        )
    }

    private fun createCallLogTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS call_logs (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                ts INTEGER NOT NULL,
                number TEXT NOT NULL DEFAULT '',
                cached_name TEXT,
                type TEXT NOT NULL,
                duration_s INTEGER NOT NULL DEFAULT 0,
                synced_at INTEGER
            )
            """.trimIndent()
        )
        db.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS idx_call_unique ON call_logs(ts, number, type, duration_s)"
        )
    }

    private fun createContactsTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS contacts (
                phone TEXT PRIMARY KEY,
                display_name TEXT NOT NULL
            )
            """.trimIndent()
        )
    }

    private fun createPhotoTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS photo_logs (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                ts INTEGER NOT NULL,
                camera TEXT NOT NULL,
                file_path TEXT NOT NULL,
                width INTEGER,
                height INTEGER,
                size_bytes INTEGER NOT NULL,
                synced_at INTEGER,
                is_dark INTEGER NOT NULL DEFAULT 0,
                luma REAL
            )
            """.trimIndent()
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_photo_synced ON photo_logs(synced_at)"
        )
    }

    private fun createSyncIndexes(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_location_synced ON location_points(synced_at)"
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_notification_synced ON notification_logs(synced_at)"
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_usage_synced ON usage_events(synced_at)"
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_context_synced ON device_context(synced_at)"
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_call_synced ON call_logs(synced_at)"
        )
    }

    private fun createLookupIndexes(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_location_ts ON location_points(ts)"
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_notification_post_time ON notification_logs(post_time)"
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_notification_package_post_time ON notification_logs(package, post_time)"
        )
    }

    fun insertLocationAsync(location: Location) {
        val values = ContentValues().apply {
            put("ts", location.time)
            put("lat", location.latitude)
            put("lon", location.longitude)
            put("accuracy", location.accuracy.toDouble())
            put("altitude", location.altitude)
            put("speed", location.speed.toDouble())
            put("provider", location.provider)
        }
        executor.execute {
            try {
                writableDatabase.insertOrThrow("location_points", null, values)
            } catch (t: Throwable) {
                Log.e("DbHelper", "insertLocation: ${t.message}", t)
            }
        }
    }

    fun insertNotificationAsync(row: NotificationRow) {
        val values = ContentValues().apply {
            put("key", row.key)
            put("package", row.packageName)
            put("app_label", row.appLabel)
            put("title", row.title)
            put("text", row.text)
            put("big_text", row.bigText)
            put("text_lines", row.textLines)
            put("sub_text", row.subText)
            put("category", row.category)
            put("post_time", row.postTime)
            put("logged_at", row.loggedAt)
            put("ongoing", if (row.ongoing) 1 else 0)
        }
        executor.execute {
            try {
                writableDatabase.insertWithOnConflict(
                    "notification_logs",
                    null,
                    values,
                    SQLiteDatabase.CONFLICT_IGNORE
                )
            } catch (t: Throwable) {
                Log.e("DbHelper", "insertNotification: ${t.message}", t)
            }
        }
    }

    fun allLocations(): List<LocationRecord> =
        queryLocations(
            "SELECT id, ts, lat, lon, accuracy, altitude, speed, provider FROM location_points ORDER BY id",
            null
        )

    fun filteredLocations(from: Long?, to: Long?): List<LocationRecord> {
        val where = ArrayList<String>()
        val args = ArrayList<String>()
        if (from != null) {
            where.add("ts >= ?")
            args.add(from.toString())
        }
        if (to != null) {
            where.add("ts < ?")
            args.add(to.toString())
        }
        return queryLocations(
            "SELECT id, ts, lat, lon, accuracy, altitude, speed, provider FROM location_points" +
                whereClause(where) + " ORDER BY ts DESC, id DESC",
            args.toTypedArray()
        )
    }

    private fun queryLocations(sql: String, args: Array<String>?): List<LocationRecord> {
        val out = ArrayList<LocationRecord>()
        readableDatabase.rawQuery(sql, args).use { c ->
            while (c.moveToNext()) {
                out.add(mapLocation(c))
            }
        }
        return out
    }

    private fun mapLocation(c: Cursor): LocationRecord = LocationRecord(
        id = c.getLong(0),
        ts = c.getLong(1),
        lat = c.getDouble(2),
        lon = c.getDouble(3),
        accuracy = if (c.isNull(4)) null else c.getDouble(4),
        altitude = if (c.isNull(5)) null else c.getDouble(5),
        speed = if (c.isNull(6)) null else c.getDouble(6),
        provider = c.getString(7)
    )

    fun locationById(id: Long): LocationRecord? =
        queryLocations(
            "SELECT id, ts, lat, lon, accuracy, altitude, speed, provider FROM location_points WHERE id = ?",
            arrayOf(id.toString())
        ).firstOrNull()

    fun allNotifications(): List<Pair<Long, NotificationRow>> =
        queryNotifications(
            "SELECT id, key, package, app_label, title, text, big_text, text_lines, sub_text, category, post_time, logged_at, ongoing FROM notification_logs ORDER BY id",
            null
        )

    fun filteredNotifications(
        packageName: String?,
        from: Long?,
        to: Long?,
        query: String?
    ): List<Pair<Long, NotificationRow>> {
        val where = ArrayList<String>()
        val args = ArrayList<String>()
        if (packageName != null) {
            where.add("package = ?")
            args.add(packageName)
        }
        if (from != null) {
            where.add("post_time >= ?")
            args.add(from.toString())
        }
        if (to != null) {
            where.add("post_time < ?")
            args.add(to.toString())
        }
        val q = query?.trim().orEmpty()
        if (q.isNotEmpty()) {
            val like = likePattern(q)
            where.add(
                "(title LIKE ? ESCAPE '\\' OR text LIKE ? ESCAPE '\\' OR big_text LIKE ? ESCAPE '\\' " +
                    "OR text_lines LIKE ? ESCAPE '\\' OR sub_text LIKE ? ESCAPE '\\')"
            )
            repeat(5) { args.add(like) }
        }
        return queryNotifications(
            "SELECT id, key, package, app_label, title, text, big_text, text_lines, sub_text, category, post_time, logged_at, ongoing FROM notification_logs" +
                whereClause(where) + " ORDER BY post_time DESC, id DESC",
            args.toTypedArray()
        )
    }

    private fun queryNotifications(sql: String, args: Array<String>?): List<Pair<Long, NotificationRow>> {
        val out = ArrayList<Pair<Long, NotificationRow>>()
        readableDatabase.rawQuery(sql, args).use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                out.add(
                    id to NotificationRow(
                        key = c.getString(1),
                        packageName = c.getString(2),
                        appLabel = c.getString(3) ?: c.getString(2),
                        title = c.getString(4),
                        text = c.getString(5),
                        bigText = c.getString(6),
                        textLines = c.getString(7),
                        subText = c.getString(8),
                        category = c.getString(9),
                        postTime = c.getLong(10),
                        loggedAt = c.getLong(11),
                        ongoing = c.getInt(12) != 0
                    )
                )
            }
        }
        return out
    }

    fun notificationApps(): List<AppEntry> {
        val out = ArrayList<AppEntry>()
        readableDatabase.rawQuery(
            "SELECT package, COALESCE(MAX(NULLIF(app_label, '')), package) AS label, COUNT(*) AS cnt " +
                "FROM notification_logs GROUP BY package ORDER BY label COLLATE NOCASE, package",
            null
        ).use { c ->
            while (c.moveToNext()) {
                out.add(AppEntry(c.getString(0), c.getString(1), c.getInt(2)))
            }
        }
        return out
    }

    private fun likePattern(query: String): String {
        val escaped = query
            .replace("\\", "\\\\")
            .replace("%", "\\%")
            .replace("_", "\\_")
        return "%$escaped%"
    }

    private fun whereClause(clauses: List<String>): String =
        if (clauses.isEmpty()) "" else " WHERE " + clauses.joinToString(" AND ")

    fun pendingLocations(limit: Int): List<Pair<Long, LocationRecord>> {
        val out = ArrayList<Pair<Long, LocationRecord>>()
        readableDatabase.rawQuery(
            "SELECT id, ts, lat, lon, accuracy, altitude, speed, provider FROM location_points " +
                "WHERE synced_at IS NULL ORDER BY id LIMIT ?",
            arrayOf(limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                val record = mapLocation(c)
                out.add(record.id to record)
            }
        }
        return out
    }

    fun pendingNotifications(limit: Int): List<Pair<Long, NotificationRow>> {
        val out = ArrayList<Pair<Long, NotificationRow>>()
        readableDatabase.rawQuery(
            "SELECT id, key, package, app_label, title, text, big_text, text_lines, sub_text, category, post_time, logged_at, ongoing " +
                "FROM notification_logs WHERE synced_at IS NULL ORDER BY id LIMIT ?",
            arrayOf(limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                out.add(
                    id to NotificationRow(
                        key = c.getString(1),
                        packageName = c.getString(2),
                        appLabel = c.getString(3) ?: c.getString(2),
                        title = c.getString(4),
                        text = c.getString(5),
                        bigText = c.getString(6),
                        textLines = c.getString(7),
                        subText = c.getString(8),
                        category = c.getString(9),
                        postTime = c.getLong(10),
                        loggedAt = c.getLong(11),
                        ongoing = c.getInt(12) != 0
                    )
                )
            }
        }
        return out
    }

    fun markLocationsSynced(ids: List<Long>, syncedAt: Long) {
        if (ids.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            ids.forEach { id ->
                db.execSQL(
                    "DELETE FROM location_points WHERE id = ?",
                    arrayOf<Any>(id)
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun markNotificationsSynced(ids: List<Long>, syncedAt: Long) {
        if (ids.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            ids.forEach { id ->
                db.execSQL(
                    "DELETE FROM notification_logs WHERE id = ?",
                    arrayOf<Any>(id)
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun resetSyncState() {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.execSQL("UPDATE location_points SET synced_at = NULL")
            db.execSQL("UPDATE notification_logs SET synced_at = NULL")
            db.execSQL("UPDATE photo_logs SET synced_at = NULL")
            db.execSQL("UPDATE usage_events SET synced_at = NULL")
            db.execSQL("UPDATE device_context SET synced_at = NULL")
            db.execSQL("UPDATE call_logs SET synced_at = NULL")
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun insertPhoto(
        ts: Long,
        camera: String,
        filePath: String,
        width: Int?,
        height: Int?,
        sizeBytes: Int,
        isDark: Boolean = false,
        luma: Float? = null
    ): Long {
        val values = ContentValues().apply {
            put("ts", ts)
            put("camera", camera)
            put("file_path", filePath)
            if (width != null) put("width", width) else putNull("width")
            if (height != null) put("height", height) else putNull("height")
            put("size_bytes", sizeBytes)
            put("is_dark", if (isDark) 1 else 0)
            if (luma != null) put("luma", luma.toDouble()) else putNull("luma")
        }
        return try {
            writableDatabase.insertOrThrow("photo_logs", null, values)
        } catch (t: Throwable) {
            Log.e("DbHelper", "insertPhoto: ${t.message}", t)
            -1L
        }
    }

    fun pendingPhotos(limit: Int): List<PhotoRow> {
        val out = ArrayList<PhotoRow>()
        readableDatabase.rawQuery(
            "SELECT id, ts, camera, file_path, width, height, size_bytes, is_dark, luma FROM photo_logs " +
                "WHERE synced_at IS NULL ORDER BY id LIMIT ?",
            arrayOf(limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    PhotoRow(
                        id = c.getLong(0),
                        ts = c.getLong(1),
                        camera = c.getString(2),
                        filePath = c.getString(3),
                        width = if (c.isNull(4)) null else c.getInt(4),
                        height = if (c.isNull(5)) null else c.getInt(5),
                        sizeBytes = c.getInt(6),
                        isDark = c.getInt(7) != 0,
                        luma = if (c.isNull(8)) null else c.getFloat(8)
                    )
                )
            }
        }
        return out
    }

    fun markPhotoSynced(id: Long, syncedAt: Long) {
        writableDatabase.execSQL(
            "UPDATE photo_logs SET synced_at = ? WHERE id = ? AND synced_at IS NULL",
            arrayOf<Any>(syncedAt, id)
        )
    }

    fun allPhotos(): List<Pair<PhotoRow, Boolean>> {
        val out = ArrayList<Pair<PhotoRow, Boolean>>()
        readableDatabase.rawQuery(
            "SELECT id, ts, camera, file_path, width, height, size_bytes, synced_at, is_dark, luma FROM photo_logs " +
                "ORDER BY ts DESC, id DESC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                val row = PhotoRow(
                    id = c.getLong(0),
                    ts = c.getLong(1),
                    camera = c.getString(2),
                    filePath = c.getString(3),
                    width = if (c.isNull(4)) null else c.getInt(4),
                    height = if (c.isNull(5)) null else c.getInt(5),
                    sizeBytes = c.getInt(6),
                    isDark = c.getInt(8) != 0,
                    luma = if (c.isNull(9)) null else c.getFloat(9)
                )
                val synced = !c.isNull(7)
                out.add(row to synced)
            }
        }
        return out
    }

    fun insertUsageEvents(rows: List<UsageEventRow>): Int {
        if (rows.isEmpty()) return 0
        val db = writableDatabase
        var inserted = 0
        db.beginTransaction()
        try {
            rows.forEach { row ->
                val values = ContentValues().apply {
                    put("ts", row.ts)
                    put("type", row.type)
                    put("package", row.packageName)
                    if (row.appLabel != null) put("app_label", row.appLabel) else putNull("app_label")
                    if (row.className != null) put("class_name", row.className) else putNull("class_name")
                }
                val result = db.insertWithOnConflict(
                    "usage_events",
                    null,
                    values,
                    SQLiteDatabase.CONFLICT_IGNORE
                )
                if (result != -1L) inserted += 1
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return inserted
    }

    fun pendingUsage(limit: Int): List<Pair<Long, UsageEventRow>> {
        val out = ArrayList<Pair<Long, UsageEventRow>>()
        readableDatabase.rawQuery(
            "SELECT id, ts, type, package, app_label, class_name FROM usage_events " +
                "WHERE synced_at IS NULL ORDER BY id LIMIT ?",
            arrayOf(limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                out.add(
                    id to UsageEventRow(
                        id = id,
                        ts = c.getLong(1),
                        type = c.getString(2),
                        packageName = c.getString(3) ?: "",
                        appLabel = c.getString(4),
                        className = c.getString(5)
                    )
                )
            }
        }
        return out
    }

    fun markUsageSynced(ids: List<Long>) = deleteByIds("usage_events", ids)

    fun insertDeviceContext(row: DeviceContextRow): Long {
        val values = ContentValues().apply {
            put("ts", row.ts)
            if (row.batteryPct != null) put("battery_pct", row.batteryPct) else putNull("battery_pct")
            put("charging", if (row.charging) 1 else 0)
            if (row.transport != null) put("transport", row.transport) else putNull("transport")
            if (row.ssid != null) put("ssid", row.ssid) else putNull("ssid")
            if (row.bssid != null) put("bssid", row.bssid) else putNull("bssid")
        }
        return try {
            writableDatabase.insertOrThrow("device_context", null, values)
        } catch (t: Throwable) {
            Log.e("DbHelper", "insertDeviceContext: ${t.message}", t)
            -1L
        }
    }

    fun pendingContext(limit: Int): List<Pair<Long, DeviceContextRow>> {
        val out = ArrayList<Pair<Long, DeviceContextRow>>()
        readableDatabase.rawQuery(
            "SELECT id, ts, battery_pct, charging, transport, ssid, bssid FROM device_context " +
                "WHERE synced_at IS NULL ORDER BY id LIMIT ?",
            arrayOf(limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                out.add(
                    id to DeviceContextRow(
                        id = id,
                        ts = c.getLong(1),
                        batteryPct = if (c.isNull(2)) null else c.getInt(2),
                        charging = c.getInt(3) != 0,
                        transport = c.getString(4),
                        ssid = c.getString(5),
                        bssid = c.getString(6),
                        publicIp = null
                    )
                )
            }
        }
        return out
    }

    fun markContextSynced(ids: List<Long>) = deleteByIds("device_context", ids)

    fun insertCallLogs(rows: List<CallLogRow>): Int {
        if (rows.isEmpty()) return 0
        val db = writableDatabase
        var inserted = 0
        db.beginTransaction()
        try {
            rows.forEach { row ->
                val values = ContentValues().apply {
                    put("ts", row.ts)
                    put("number", row.number)
                    if (row.cachedName != null) put("cached_name", row.cachedName) else putNull("cached_name")
                    put("type", row.type)
                    put("duration_s", row.durationSeconds)
                }
                val result = db.insertWithOnConflict(
                    "call_logs",
                    null,
                    values,
                    SQLiteDatabase.CONFLICT_IGNORE
                )
                if (result != -1L) inserted += 1
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return inserted
    }

    fun pendingCalls(limit: Int): List<Pair<Long, CallLogRow>> {
        val out = ArrayList<Pair<Long, CallLogRow>>()
        readableDatabase.rawQuery(
            "SELECT id, ts, number, cached_name, type, duration_s FROM call_logs " +
                "WHERE synced_at IS NULL ORDER BY id LIMIT ?",
            arrayOf(limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                out.add(
                    id to CallLogRow(
                        id = id,
                        ts = c.getLong(1),
                        number = c.getString(2) ?: "",
                        cachedName = c.getString(3),
                        type = c.getString(4) ?: "other",
                        durationSeconds = c.getInt(5)
                    )
                )
            }
        }
        return out
    }

    fun markCallsSynced(ids: List<Long>) = deleteByIds("call_logs", ids)

    fun replaceContacts(rows: List<ContactRow>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("contacts", null, null)
            rows.forEach { row ->
                val values = ContentValues().apply {
                    put("phone", row.phone)
                    put("display_name", row.displayName)
                }
                db.insertWithOnConflict(
                    "contacts",
                    null,
                    values,
                    SQLiteDatabase.CONFLICT_REPLACE
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun allContacts(): List<ContactRow> {
        val out = ArrayList<ContactRow>()
        readableDatabase.rawQuery(
            "SELECT phone, display_name FROM contacts ORDER BY display_name COLLATE NOCASE, phone",
            null
        ).use { c ->
            while (c.moveToNext()) {
                out.add(ContactRow(phone = c.getString(0), displayName = c.getString(1) ?: c.getString(0)))
            }
        }
        return out
    }

    private fun deleteByIds(table: String, ids: List<Long>) {
        if (ids.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            ids.forEach { id ->
                db.execSQL("DELETE FROM $table WHERE id = ?", arrayOf<Any>(id))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun countUsage(): Int = countRows("usage_events")

    fun countCallLogs(): Int = countRows("call_logs")

    fun countContext(): Int = countRows("device_context")

    fun countContacts(): Int = countRows("contacts")

    fun countLocations(): Int = countRows("location_points")

    fun countNotifications(): Int = countRows("notification_logs")

    fun countPhotos(): Int = countRows("photo_logs")

    fun countPendingLocations(): Int = countRows("location_points", "synced_at IS NULL")

    fun countPendingNotifications(): Int = countRows("notification_logs", "synced_at IS NULL")

    fun countPendingPhotos(): Int = countRows("photo_logs", "synced_at IS NULL")

    private fun countRows(table: String, where: String? = null): Int {
        val sql = "SELECT COUNT(*) FROM $table" + if (where != null) " WHERE $where" else ""
        readableDatabase.rawQuery(sql, null).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    companion object {
        const val DB_NAME = "tracker.db"
        const val DB_VERSION = 6

        @Volatile
        private var instance: DbHelper? = null

        fun get(context: Context): DbHelper =
            instance ?: synchronized(this) {
                instance ?: DbHelper(context.applicationContext).also { instance = it }
            }
    }
}
