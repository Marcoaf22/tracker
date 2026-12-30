package com.marco.tracker

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract
import java.security.MessageDigest

object ContactsCollector {

    private const val TAG = "ContactsCollector"
    private const val MAX_CONTACTS = 10_000

    fun hasPermission(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED

    fun collect(context: Context) {
        if (!hasPermission(context)) return
        val app = context.applicationContext
        val map = HashMap<String, String>()
        try {
            val projection = arrayOf(
                ContactsContract.CommonDataKinds.Phone.NUMBER,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME
            )
            app.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection,
                null,
                null,
                null
            )?.use { c ->
                while (c.moveToNext() && map.size < MAX_CONTACTS) {
                    val phone = normalizePhone(c.getString(0) ?: continue)
                    if (phone.isEmpty()) continue
                    val name = (c.getString(1) ?: "").trim().take(200)
                    val existing = map[phone]
                    if (existing == null || (existing == phone && name.isNotBlank())) {
                        map[phone] = name.ifBlank { phone }
                    }
                }
            }
        } catch (t: Throwable) {
            TrackerLog.w(app, TAG, "No se pudieron leer contactos: ${t.message}")
            return
        }
        val hash = hashContacts(map)
        if (hash == SyncSettingsStore.contactsHash(app)) return
        val rows = map.entries
            .sortedBy { it.key }
            .map { ContactRow(it.key, it.value) }
        DbHelper.get(app).replaceContacts(rows)
        SyncSettingsStore.setContactsHash(app, hash)
        SyncSettingsStore.setContactsDirty(app, true)
        TrackerLog.i(app, TAG, "Agenda actualizada: ${rows.size} contactos")
    }

    private fun normalizePhone(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val out = StringBuilder()
        var digits = 0
        trimmed.forEachIndexed { index, ch ->
            when {
                ch == '+' && index == 0 -> out.append('+')
                ch.isDigit() -> {
                    out.append(ch)
                    digits += 1
                }
            }
        }
        if (digits == 0) return ""
        return out.toString().take(32)
    }

    private fun hashContacts(map: Map<String, String>): String {
        val digest = MessageDigest.getInstance("SHA-256")
        map.entries.sortedBy { it.key }.forEach { (phone, name) ->
            digest.update(phone.toByteArray(Charsets.UTF_8))
            digest.update('\t'.code.toByte())
            digest.update(name.toByteArray(Charsets.UTF_8))
            digest.update('\n'.code.toByte())
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
