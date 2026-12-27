package com.marco.tracker

import android.app.Notification
import android.content.Context
import android.service.notification.StatusBarNotification
import java.io.File

data class Rule(val value: String, val prefix: Boolean)

object NotificationFilter {

    private val IGNORED_CATEGORIES = setOf(
        Notification.CATEGORY_SYSTEM,
        Notification.CATEGORY_SERVICE,
        Notification.CATEGORY_TRANSPORT,
        Notification.CATEGORY_PROGRESS,
        Notification.CATEGORY_ALARM
    )

    private val DEFAULT_DENY = listOf(
        "android",
        "com.android.systemui",
        "com.android.shell",
        "com.android.bluetooth",
        "com.android.vending",
        "com.android.updater",
        "com.google.android.gms",
        "com.google.android.gsf",
        "com.google.android.ext.services",
        "com.android.providers.*",
        "com.miui.*",
        "com.xiaomi.*"
    )

    fun isRelevant(context: Context, sbn: StatusBarNotification): Boolean {
        val pkg = sbn.packageName
        if (pkg == context.packageName) return false

        val rules = loadRules(context)
        if (matches(rules.first, pkg)) return true
        if (matches(rules.second, pkg)) return false

        if (sbn.isOngoing) return false
        val notification = sbn.notification ?: return false
        if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return false
        val category = notification.category
        if (category != null && category in IGNORED_CATEGORIES) return false
        return true
    }

    private fun loadRules(context: Context): Pair<List<Rule>, List<Rule>> {
        val allow = ArrayList<Rule>()
        val deny = ArrayList<Rule>(DEFAULT_DENY.map { parseRule(it) })
        try {
            val file = File(context.getExternalFilesDir(null), "notification-filter.txt")
            if (file.exists()) {
                file.readLines().forEach { raw ->
                    val line = raw.trim()
                    when {
                        line.isEmpty() || line.startsWith("#") -> Unit
                        line.startsWith("allow=") -> allow.add(parseRule(line.removePrefix("allow=").trim()))
                        line.startsWith("deny=") -> deny.add(parseRule(line.removePrefix("deny=").trim()))
                    }
                }
            }
        } catch (t: Throwable) {
        }
        return allow to deny
    }

    private fun parseRule(value: String): Rule =
        if (value.endsWith("*")) Rule(value.removeSuffix("*"), true) else Rule(value, false)

    private fun matches(rules: List<Rule>, pkg: String): Boolean =
        rules.any { if (it.prefix) pkg.startsWith(it.value) else pkg == it.value }
}

object NotificationParser {

    private val labels = HashMap<String, String>()

    fun parse(context: Context, sbn: StatusBarNotification): NotificationRow {
        val notification = sbn.notification
        val extras = notification.extras
        val lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
            ?.joinToString("\n") { it?.toString().orEmpty() }
        return NotificationRow(
            key = sbn.key,
            packageName = sbn.packageName,
            appLabel = appLabel(context, sbn.packageName),
            title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
            text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
            bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString(),
            textLines = lines,
            subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString(),
            category = notification.category,
            postTime = sbn.postTime,
            loggedAt = System.currentTimeMillis(),
            ongoing = sbn.isOngoing
        )
    }

    private fun appLabel(context: Context, pkg: String): String {
        labels[pkg]?.let { return it }
        val label = try {
            val pm = context.packageManager
            val info = pm.getApplicationInfo(pkg, 0)
            pm.getApplicationLabel(info).toString()
        } catch (t: Throwable) {
            pkg
        }
        labels[pkg] = label
        return label
    }
}
