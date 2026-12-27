package com.marco.tracker

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log

class NotificationLogService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        Log.i(TAG, "Listener conectado")
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        Log.i(TAG, "Listener desconectado")
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        try {
            Log.d(TAG, "POST pkg=${sbn.packageName} flags=0x${Integer.toHexString(sbn.notification.flags)} ongoing=${sbn.isOngoing} category=${sbn.notification.category} key=${sbn.key}")
            if (!NotificationFilter.isRelevant(this, sbn)) return
            val row = NotificationParser.parse(this, sbn)
            DbHelper.get(this).insertNotificationAsync(row)
            Log.i(TAG, "Notificacion guardada pkg=${row.packageName} title=${row.title}")
        } catch (t: Throwable) {
            Log.e(TAG, "Error procesando notificacion: ${t.message}", t)
        }
    }

    companion object {
        const val TAG = "NotificationLogService"
    }
}
