package com.marco.tracker

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.util.Log
import kotlin.math.roundToInt

object ContextCollector {

    private const val TAG = "ContextCollector"

    fun collect(context: Context): DeviceContextRow? {
        val app = context.applicationContext
        return try {
            val battery = readBattery(app)
            val network = readNetwork(app)
            val row = DeviceContextRow(
                id = 0L,
                ts = System.currentTimeMillis(),
                batteryPct = battery.first,
                charging = battery.second,
                transport = network.first,
                ssid = network.second,
                bssid = network.third,
                publicIp = null
            )
            DbHelper.get(app).insertDeviceContext(row)
            row
        } catch (t: Throwable) {
            Log.w(TAG, "No se pudo leer contexto del dispositivo: ${t.message}")
            null
        }
    }

    private fun readBattery(context: Context): Pair<Int?, Boolean> {
        var pct: Int? = null
        var charging = false
        try {
            val sticky = context.registerReceiver(
                null,
                IntentFilter(Intent.ACTION_BATTERY_CHANGED)
            )
            if (sticky != null) {
                val level = sticky.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = sticky.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
                if (level >= 0 && scale > 0) {
                    pct = ((level * 100f) / scale).roundToInt().coerceIn(0, 100)
                }
                val status = sticky.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                val plugged = sticky.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
                charging = plugged != 0 ||
                    status == BatteryManager.BATTERY_STATUS_CHARGING ||
                    status == BatteryManager.BATTERY_STATUS_FULL
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Bateria (sticky): ${t.message}")
        }
        if (pct == null) {
            try {
                val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
                val cap = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
                if (cap in 0..100) pct = cap
            } catch (t: Throwable) {
                Log.w(TAG, "Bateria (propiedad): ${t.message}")
            }
        }
        return pct to charging
    }

    private fun readNetwork(context: Context): Triple<String?, String?, String?> {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return Triple("none", null, null)
        return try {
            val network = cm.activeNetwork
            val caps = if (network != null) cm.getNetworkCapabilities(network) else null
            if (caps == null) return Triple("none", null, null)
            val transport = when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "vpn"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH) -> "bluetooth"
                else -> "other"
            }
            var ssid: String? = null
            var bssid: String? = null
            if (transport == "wifi") {
                val info = try {
                    caps.transportInfo as? WifiInfo
                } catch (t: Throwable) {
                    null
                }
                val fromCaps = parseWifiInfo(info)
                ssid = fromCaps.first
                bssid = fromCaps.second
                if (ssid == null || bssid == null) {
                    val legacy = try {
                        @Suppress("DEPRECATION")
                        val wm = context.applicationContext
                            .getSystemService(Context.WIFI_SERVICE) as? WifiManager
                        wm?.connectionInfo
                    } catch (t: Throwable) {
                        Log.w(TAG, "WifiManager.connectionInfo: ${t.message}")
                        null
                    }
                    val fromLegacy = parseWifiInfo(legacy)
                    if (ssid == null) ssid = fromLegacy.first
                    if (bssid == null) bssid = fromLegacy.second
                }
            }
            Triple(transport, ssid, bssid)
        } catch (t: Throwable) {
            Log.w(TAG, "Red: ${t.message}")
            Triple("none", null, null)
        }
    }

    private fun parseWifiInfo(info: WifiInfo?): Pair<String?, String?> {
        if (info == null) return null to null
        var ssid: String? = null
        var bssid: String? = null
        val rawSsid = try {
            info.ssid
        } catch (t: Throwable) {
            null
        }
        val clean = rawSsid?.removeSurrounding("\"")?.trim()
        if (!clean.isNullOrBlank() &&
            clean != "<unknown ssid>" &&
            !clean.equals("unknown ssid", ignoreCase = true) &&
            clean != "0x"
        ) {
            ssid = clean.take(100)
        }
        val rawBssid = try {
            info.bssid
        } catch (t: Throwable) {
            null
        }
        val cleanBssid = rawBssid?.trim()
        if (!cleanBssid.isNullOrBlank() &&
            cleanBssid != "02:00:00:00:00:00" &&
            cleanBssid != "00:00:00:00:00:00"
        ) {
            bssid = cleanBssid
        }
        return ssid to bssid
    }
}
