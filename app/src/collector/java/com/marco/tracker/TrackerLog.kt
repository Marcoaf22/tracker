package com.marco.tracker

import android.Manifest
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

object TrackerLog {

    private const val DIR_NAME = "logs"
    private const val FILE_NAME = "tracker.log"
    private const val MAX_BYTES = 512 * 1024L
    private const val MAX_THROWABLE_CHARS = 1500

    private const val PREFS = "tracker_log_state"
    private const val KEY_RUNNING = "service_running"
    private const val KEY_START_AT = "service_last_start_at"
    private const val KEY_STOP_AT = "service_last_stop_at"
    private const val KEY_STOP_REASON = "service_last_stop_reason"
    private const val KEY_HEARTBEAT = "service_last_heartbeat_at"
    private const val KEY_HEARTBEAT_DETAIL = "service_last_heartbeat_detail"
    private const val KEY_LISTENER_AT = "listener_connected_at"

    private val lock = Any()
    private val lineFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")
    private val fullFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
    private val clockFormat = DateTimeFormatter.ofPattern("HH:mm:ss")

    data class State(
        val running: Boolean,
        val startedAt: Long,
        val stoppedAt: Long,
        val stopReason: String?,
        val heartbeatAt: Long,
        val heartbeatDetail: String?,
        val listenerConnectedAt: Long
    )

    fun i(context: Context, tag: String, message: String) {
        Log.i(tag, message)
        append(context, "I", tag, message, null)
    }

    fun w(context: Context, tag: String, message: String) {
        Log.w(tag, message)
        append(context, "W", tag, message, null)
    }

    fun e(context: Context, tag: String, message: String, t: Throwable? = null) {
        Log.e(tag, message, t)
        append(context, "E", tag, message, t)
    }

    fun clock(ms: Long): String =
        if (ms <= 0L) "-" else Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(clockFormat)

    fun full(ms: Long): String =
        if (ms <= 0L) "-" else Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(fullFormat)

    fun serviceCreated(context: Context) {
        val app = context.applicationContext
        val prefs = prefs(app)
        val wasRunning = prefs.getBoolean(KEY_RUNNING, false)
        val now = System.currentTimeMillis()
        i(app, "TrackerService", "onCreate pid=${android.os.Process.myPid()}")
        if (wasRunning) {
            val lastBeat = prefs.getLong(KEY_HEARTBEAT, 0L)
            val detail = prefs.getString(KEY_HEARTBEAT_DETAIL, "") ?: ""
            w(
                app,
                "TrackerService",
                "Arranque sin cierre limpio: la instancia anterior no registro onDestroy (proceso muerto por el sistema o crash). Ultima senal: ${full(lastBeat)} ($detail)"
            )
        }
        prefs.edit()
            .putBoolean(KEY_RUNNING, true)
            .putLong(KEY_START_AT, now)
            .putLong(KEY_HEARTBEAT, now)
            .putString(KEY_HEARTBEAT_DETAIL, "servicio creado")
            .remove(KEY_STOP_AT)
            .remove(KEY_STOP_REASON)
            .apply()
    }

    fun serviceStopped(context: Context, reason: String) {
        val app = context.applicationContext
        val now = System.currentTimeMillis()
        i(app, "TrackerService", "Servicio detenido: $reason")
        prefs(app).edit()
            .putBoolean(KEY_RUNNING, false)
            .putLong(KEY_STOP_AT, now)
            .putString(KEY_STOP_REASON, reason)
            .apply()
    }

    fun heartbeat(context: Context, detail: String) {
        prefs(context.applicationContext).edit()
            .putLong(KEY_HEARTBEAT, System.currentTimeMillis())
            .putString(KEY_HEARTBEAT_DETAIL, detail)
            .apply()
    }

    fun listenerConnected(context: Context) {
        prefs(context.applicationContext).edit()
            .putLong(KEY_LISTENER_AT, System.currentTimeMillis())
            .apply()
    }

    fun state(context: Context): State {
        val prefs = prefs(context.applicationContext)
        return State(
            running = prefs.getBoolean(KEY_RUNNING, false),
            startedAt = prefs.getLong(KEY_START_AT, 0L),
            stoppedAt = prefs.getLong(KEY_STOP_AT, 0L),
            stopReason = prefs.getString(KEY_STOP_REASON, null),
            heartbeatAt = prefs.getLong(KEY_HEARTBEAT, 0L),
            heartbeatDetail = prefs.getString(KEY_HEARTBEAT_DETAIL, null),
            listenerConnectedAt = prefs.getLong(KEY_LISTENER_AT, 0L)
        )
    }

    fun snapshot(context: Context): String {
        val app = context.applicationContext
        fun granted(name: String) = app.checkSelfPermission(name) == PackageManager.PERMISSION_GRANTED
        val bgLocation = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        } else {
            true
        }
        val notifications = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            granted(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            true
        }
        val power = app.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val batteryOpt = try {
            power?.isIgnoringBatteryOptimizations(app.packageName) ?: false
        } catch (_: Throwable) {
            false
        }
        val interactive = try {
            power?.isInteractive ?: false
        } catch (_: Throwable) {
            false
        }
        val doze = try {
            power?.isDeviceIdleMode ?: false
        } catch (_: Throwable) {
            false
        }
        val gps = try {
            (app.getSystemService(Context.LOCATION_SERVICE) as LocationManager)
                .isProviderEnabled(LocationManager.GPS_PROVIDER)
        } catch (_: Throwable) {
            false
        }
        val bucket = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                (app.getSystemService(Context.USAGE_STATS_SERVICE) as android.app.usage.UsageStatsManager)
                    .appStandbyBucket
            } catch (_: Throwable) {
                -1
            }
        } else {
            -1
        }
        return "servicio=${TrackerService.isRunning} fotos=${PhotoCaptureService.isRunning} " +
            "locFina=${granted(Manifest.permission.ACCESS_FINE_LOCATION)} " +
            "locGruesa=${granted(Manifest.permission.ACCESS_COARSE_LOCATION)} " +
            "locFondo=$bgLocation notif=$notifications camara=${granted(Manifest.permission.CAMERA)} " +
            "llamadas=${granted(Manifest.permission.READ_CALL_LOG)} " +
            "contactos=${granted(Manifest.permission.READ_CONTACTS)} " +
            "uso=${UsageStatsCollector.hasAccess(app)} gps=$gps " +
            "listener=${isListenerEnabled(app)} batteryOpt=$batteryOpt " +
            "pantalla=$interactive doze=$doze bucket=$bucket"
    }

    private fun isListenerEnabled(app: Context): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.isNotificationListenerAccessGranted(
                    ComponentName(app, NotificationLogService::class.java)
                )
            } else {
                val enabled = Settings.Secure.getString(
                    app.contentResolver,
                    "enabled_notification_listeners"
                ) ?: ""
                enabled.contains(app.packageName)
            }
        } catch (_: Throwable) {
            false
        }
    }

    fun readAll(context: Context, maxBytes: Int = 400_000): String {
        val file = logFile(context)
        synchronized(lock) {
            if (!file.exists()) return ""
            val bytes = try {
                file.readBytes()
            } catch (_: Throwable) {
                return ""
            }
            val from = (bytes.size - maxBytes).coerceAtLeast(0)
            return String(bytes, from, bytes.size - from, Charsets.UTF_8)
        }
    }

    fun clear(context: Context) {
        synchronized(lock) {
            try {
                val file = logFile(context)
                if (file.exists()) file.delete()
                val backup = File(file.parentFile, "$FILE_NAME.1")
                if (backup.exists()) backup.delete()
            } catch (_: Throwable) {
            }
        }
        i(context, "TrackerLog", "Logs limpiados")
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun logFile(context: Context): File {
        val dir = File(context.applicationContext.filesDir, DIR_NAME)
        if (!dir.exists()) dir.mkdirs()
        return File(dir, FILE_NAME)
    }

    private fun append(context: Context, level: String, tag: String, message: String, t: Throwable?) {
        val now = Instant.now().atZone(ZoneId.systemDefault())
        val sb = StringBuilder()
        sb.append(now.format(lineFormat))
            .append(" [").append(level).append("] [pid=").append(android.os.Process.myPid())
            .append("] [").append(tag).append("] ").append(message).append('\n')
        if (t != null) {
            val sw = StringWriter()
            t.printStackTrace(PrintWriter(sw))
            val trace = sw.toString()
            sb.append(if (trace.length > MAX_THROWABLE_CHARS) trace.substring(0, MAX_THROWABLE_CHARS) + "...\n" else trace)
        }
        val line = sb.toString()
        synchronized(lock) {
            try {
                val file = logFile(context)
                if (file.exists() && file.length() + line.length > MAX_BYTES) {
                    val backup = File(file.parentFile, "$FILE_NAME.1")
                    if (backup.exists()) backup.delete()
                    file.renameTo(backup)
                }
                file.appendText(line)
            } catch (_: Throwable) {
            }
        }
    }
}
