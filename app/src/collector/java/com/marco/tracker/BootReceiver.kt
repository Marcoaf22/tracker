package com.marco.tracker

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager

class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val app = context.applicationContext
        TrackerLog.i(app, TAG, "BOOT_COMPLETED recibido")
        if (!hasLocationPermission(context)) {
            TrackerLog.w(app, TAG, "Arranque omitido: sin permiso de ubicacion")
            return
        }
        val backgroundLocation = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            context.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        if (!backgroundLocation) {
            TrackerLog.w(
                app,
                TAG,
                "ACCESS_BACKGROUND_LOCATION denegado: Android 14 puede rechazar el FGS location iniciado desde BOOT_COMPLETED"
            )
        }
        TrackerLog.i(app, TAG, "Estado al arrancar: ${TrackerLog.snapshot(app)}")
        try {
            context.startForegroundService(Intent(context, TrackerService::class.java))
            TrackerLog.i(app, TAG, "Servicio iniciado tras reinicio")
        } catch (t: Throwable) {
            TrackerLog.e(app, TAG, "No se pudo iniciar tras reinicio: ${t.message}", t)
        }
    }

    private fun hasLocationPermission(context: Context): Boolean {
        val fine = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val coarse = context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    companion object {
        private const val TAG = "BootReceiver"
    }
}
