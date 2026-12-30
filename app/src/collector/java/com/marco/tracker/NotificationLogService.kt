package com.marco.tracker

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log

class NotificationLogService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        TrackerLog.listenerConnected(this)
        TrackerLog.i(this, TAG, "Listener conectado pid=${android.os.Process.myPid()}")
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        TrackerLog.w(this, TAG, "Listener desconectado (el sistema puede reconectarlo o no)")
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        try {
            Log.d(TAG, "POST pkg=${sbn.packageName} flags=0x${Integer.toHexString(sbn.notification.flags)} ongoing=${sbn.isOngoing} category=${sbn.notification.category} key=${sbn.key}")
            if (!NotificationFilter.isRelevant(this, sbn)) return
            val row = NotificationParser.parse(this, sbn)
            DbHelper.get(this).insertNotificationAsync(row)
            TrackerLog.i(this, TAG, "Notificacion guardada pkg=${row.packageName} title=${row.title}")
        } catch (t: Throwable) {
            TrackerLog.e(this, TAG, "Error procesando notificacion: ${t.message}", t)
        }
    }

    companion object {
        const val TAG = "NotificationLogService"
    }
}
