package com.marco.tracker

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.util.Log

enum class NotificationCaptureState {
    OK,
    LISTENER_DISABLED,
    APPLOCK_MASKED
}

object NotificationCaptureStatus {

    private const val TAG = "NotifCaptureStatus"
    private const val KEY_ENABLED_LISTENERS = "enabled_notification_listeners"
    private const val KEY_MIUI_APPLOCK_ENABLED = "access_control_lock_enabled"
    private const val KEY_MIUI_APPLOCK_MASK_NOTIFY = "applock_mask_notify"

    fun check(context: Context): NotificationCaptureState {
        if (!isListenerEnabled(context)) {
            return NotificationCaptureState.LISTENER_DISABLED
        }
        if (isMiuiAppLockMaskingNotifications(context)) {
            return NotificationCaptureState.APPLOCK_MASKED
        }
        return NotificationCaptureState.OK
    }

    private fun isListenerEnabled(context: Context): Boolean {
        val enabled = try {
            Settings.Secure.getString(context.contentResolver, KEY_ENABLED_LISTENERS)
        } catch (t: Throwable) {
            Log.w(TAG, "No se pudo leer $KEY_ENABLED_LISTENERS: ${t.message}")
            return true
        } ?: return false
        val target = ComponentName(context, NotificationLogService::class.java)
        return enabled.split(':').any { raw ->
            val component = ComponentName.unflattenFromString(raw.trim())
            component == target
        }
    }

    private fun isMiuiAppLockMaskingNotifications(context: Context): Boolean {
        return try {
            val cr = context.contentResolver
            val appLockEnabled = Settings.Secure.getInt(cr, KEY_MIUI_APPLOCK_ENABLED, -1)
            val maskNotify = Settings.Secure.getInt(cr, KEY_MIUI_APPLOCK_MASK_NOTIFY, -1)
            Log.d(TAG, "$KEY_MIUI_APPLOCK_ENABLED=$appLockEnabled $KEY_MIUI_APPLOCK_MASK_NOTIFY=$maskNotify")
            appLockEnabled == 1 && maskNotify == 0
        } catch (t: Throwable) {
            Log.w(TAG, "No se pudo leer flags de bloqueo MIUI: ${t.message}")
            false
        }
    }
}
