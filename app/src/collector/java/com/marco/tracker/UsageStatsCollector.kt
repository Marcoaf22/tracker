package com.marco.tracker

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process

object UsageStatsCollector {

    private const val TAG = "UsageStatsCollector"
    private const val OVERLAP_MS = 5_000L
    private const val SYSTEM_UI = "com.android.systemui"

    private const val TYPE_ACTIVITY_RESUMED = 1
    private const val TYPE_ACTIVITY_PAUSED = 2
    private const val TYPE_SCREEN_INTERACTIVE = 15
    private const val TYPE_SCREEN_NON_INTERACTIVE = 16
    private const val TYPE_KEYGUARD_SHOWN = 18
    private const val TYPE_KEYGUARD_HIDDEN = 19
    private const val TYPE_ACTIVITY_STOPPED = 23

    fun hasAccess(context: Context): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager
            ?: return false
        val mode = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                appOps.unsafeCheckOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    context.packageName
                )
            } else {
                @Suppress("DEPRECATION")
                appOps.checkOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    context.packageName
                )
            }
        } catch (t: Throwable) {
            return false
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun collect(context: Context) {
        if (!hasAccess(context)) return
        val app = context.applicationContext
        val now = System.currentTimeMillis()
        val cursor = SyncSettingsStore.usageCursor(app)
        val start = if (cursor > OVERLAP_MS) cursor - OVERLAP_MS else 0L
        val manager = app.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            ?: return
        val homePackage = resolveHomePackage(app)
        val labelCache = HashMap<String, String?>()
        val rows = ArrayList<UsageEventRow>()
        try {
            val events = manager.queryEvents(start, now) ?: return
            val event = UsageEvents.Event()
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                val ts = event.timeStamp
                if (ts <= cursor) continue
                val mapped = mapType(event.eventType)
                if (mapped == null) continue
                val type = mapped.first
                val marker = mapped.second
                val pkg = if (marker) "" else (event.packageName ?: "").trim()
                if (!marker) {
                    if (pkg.isBlank()) continue
                    if (pkg == app.packageName || pkg == homePackage || pkg == SYSTEM_UI) continue
                }
                val label = if (marker) null else labelCache.getOrPut(pkg) { resolveLabel(app, pkg) }
                val className = if (marker) null else event.className
                rows.add(UsageEventRow(0L, ts, type, pkg, label, className))
            }
            if (rows.isNotEmpty()) {
                DbHelper.get(app).insertUsageEvents(rows)
                TrackerLog.i(app, TAG, "Eventos de uso guardados: ${rows.size}")
            }
            SyncSettingsStore.setUsageCursor(app, now)
        } catch (t: Throwable) {
            TrackerLog.w(app, TAG, "No se pudo leer uso de apps: ${t.message}")
        }
    }

    private fun mapType(eventType: Int): Pair<String, Boolean>? = when (eventType) {
        TYPE_ACTIVITY_RESUMED -> "activity_resumed" to false
        TYPE_ACTIVITY_PAUSED -> "activity_paused" to false
        TYPE_ACTIVITY_STOPPED -> "activity_stopped" to false
        TYPE_SCREEN_INTERACTIVE -> "screen_on" to true
        TYPE_SCREEN_NON_INTERACTIVE -> "screen_off" to true
        TYPE_KEYGUARD_SHOWN -> "keyguard_shown" to true
        TYPE_KEYGUARD_HIDDEN -> "keyguard_hidden" to true
        else -> null
    }

    private fun resolveLabel(context: Context, pkg: String): String? {
        return try {
            val info = context.packageManager.getApplicationInfo(pkg, 0)
            context.packageManager.getApplicationLabel(info).toString().takeIf { it.isNotBlank() }
        } catch (t: Throwable) {
            null
        }
    }

    private fun resolveHomePackage(context: Context): String? {
        return try {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
                ?.activityInfo?.packageName
        } catch (t: Throwable) {
            null
        }
    }
}
