package com.marco.tracker

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log

class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        if (!hasLocationPermission(context)) {
            Log.w(TAG, "Arranque omitido: sin permiso de ubicacion")
            return
        }
        try {
            context.startForegroundService(Intent(context, TrackerService::class.java))
            Log.i(TAG, "Servicio iniciado tras reinicio")
        } catch (t: Throwable) {
            Log.e(TAG, "No se pudo iniciar tras reinicio: ${t.message}", t)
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
