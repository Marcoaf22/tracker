package com.marco.tracker

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object CsvExporter {

    private const val TAG = "CsvExporter"

    fun export(context: Context) {
        val dir = context.getExternalFilesDir(null)
            ?: throw IllegalStateException("No hay almacenamiento externo de la app")
        if (!dir.exists() && !dir.mkdirs()) {
            throw IllegalStateException("No se pudo crear ${dir.absolutePath}")
        }
        val db = DbHelper.get(context)
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS Z", Locale.US)

        val locationRows = ArrayList<List<Any?>>()
        db.allLocations().forEach { l ->
            locationRows.add(
                listOf(
                    l.id, l.ts, fmt.format(Date(l.ts)), l.lat, l.lon,
                    l.accuracy, l.altitude, l.speed, l.provider
                )
            )
        }
        write(
            File(dir, "locations.csv"),
            listOf("id", "ts_ms", "time_iso", "lat", "lon", "accuracy", "altitude", "speed", "provider"),
            locationRows
        )

        val notificationRows = ArrayList<List<Any?>>()
        db.allNotifications().forEach { (id, n) ->
            notificationRows.add(
                listOf(
                    id, n.key, n.packageName, n.appLabel, n.title, n.text, n.bigText, n.textLines,
                    n.subText, n.category, n.postTime, fmt.format(Date(n.postTime)),
                    n.loggedAt, fmt.format(Date(n.loggedAt)), n.ongoing
                )
            )
        }
        write(
            File(dir, "notifications.csv"),
            listOf(
                "id", "key", "package", "app_label", "title", "text", "big_text", "text_lines",
                "sub_text", "category", "post_time_ms", "post_time_iso", "logged_at_ms",
                "logged_at_iso", "ongoing"
            ),
            notificationRows
        )
        Log.i(
            TAG,
            "Exportados ${locationRows.size} locations y ${notificationRows.size} notifications a ${dir.absolutePath}"
        )
    }

    private fun write(file: File, header: List<String>, rows: List<List<Any?>>) {
        file.bufferedWriter(Charsets.UTF_8).use { w ->
            w.write(header.joinToString(",") { esc(it) })
            w.write("\r\n")
            rows.forEach { row ->
                w.write(row.joinToString(",") { esc(it) })
                w.write("\r\n")
            }
        }
    }

    private fun esc(value: Any?): String {
        val s = value?.toString() ?: ""
        return "\"" + s.replace("\"", "\"\"") + "\""
    }
}
