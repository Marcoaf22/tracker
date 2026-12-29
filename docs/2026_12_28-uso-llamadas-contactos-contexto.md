# Uso, llamadas, contactos y contexto del dispositivo

Captura pasiva nueva en el collector y visualización en el receptor. La colección pasiva corre en un executor propio dentro de `TrackerService` con la cadencia de `captureIntervalMinutes`, independiente del GPS y de las fotos.

## Backend

- `POST /api/ingest` acepta además `usage[]`, `context[]`, `calls[]`, `contacts[]` y `contacts_snapshot_id`. Devuelve contadores en `received`/`inserted`/`duplicates`.
- `GET /api/devices/{id}/{usage,calls,contacts,context}?limit=N` expone los datos (rutas en `back/vercel.json` y `back/api/devices/[id]/`).
- Tablas nuevas: `usage_events` (unique `(ts, type, package)`), `device_context` (`public_ip` completada en el servidor desde `x-forwarded-for`/`x-real-ip`/`socket`), `call_logs`, `contacts` (PK `device_id, phone`, `snapshot_id`). RLS activa sin acceso público.
- Los contactos se suben como snapshot completo solo cuando cambia el hash SHA-256 del listado (`contacts_dirty` se limpia solo si el hash actual sigue siendo el enviado, para evitar perder cambios concurrentes).
- Límites: usage 5000/10000, calls 2000/10000, context 500/2000, contacts 10000.
- Pasos manuales: aplicar `back/sql/schema.sql` en Supabase (idempotente) y redeployar Vercel.

## Collector (`app/src/collector/`)

- `UsageStatsCollector`: eventos de `UsageStatsManager.queryEvents` (cursor con 5 s de solapamiento; la deduplicación la hace el backend) mapeados a `activity_resumed`/`activity_paused`/`activity_stopped` + `screen_on`/`screen_off`/`keyguard_shown`/`keyguard_hidden`. Filtra el propio paquete, systemui y el launcher. Requiere permiso `PACKAGE_USAGE_STATS` concedido vía Ajustes/Accesso a uso de apps.
- `CallLogCollector`: lee `CallLog.Calls` desde `callLogCursor` con `READ_CALL_LOG`, mapea tipos a `incoming/outgoing/missed/rejected/blocked/voicemail/other`.
- `ContactsCollector`: lee contactos (`READ_CONTACTS`), normaliza teléfonos, reemplaza el snapshot local y marca `contacts_dirty` cuando cambia el hash.
- `ContextCollector`: batería/carga (con fallback a sticky broadcast) y red (`ConnectivityManager`, SSID/BSSID con redacción `unknown`/`<unknown ssid>`) en cada tick de captura.
- `DbHelper` versión 6 con tablas e índices nuevos; `SyncManager` arma el lote y borra filas locales tras 2xx solo si la respuesta confirma `received`/`inserted` de las colecciones nuevas (evita pérdida si el backend todavía no está redeployado).
- `MainActivity`: avisos y pedidos de permisos de uso de apps y llamadas/contactos (request code 1003).

## Receptor (`app/src/receiver/`)

- `DeviceDetailActivity`: muestra el último estado del dispositivo y cuatro accesos nuevos: `RemoteUsageActivity`, `RemoteCallsActivity`, `RemoteContactsActivity`, `RemoteContextActivity`.
- Uso: línea de tiempo sin resumen diario, agrupada por día (Hoy/Ayer/fecha), sesiones app→próximo pause/stop con duración, marcadores de pantalla/bloqueo y resaltado de apps importantes (WhatsApp, TikTok, Instagram, Telegram, YouTube, Facebook).
- Llamadas: nombre cacheado o número, tipo con color (`call_missed`), fecha y duración.
- Contactos: búsqueda por nombre o número y contador filtrado.
- Estado: batería/carga, transporte/SSID, IP pública y BSSID.

## Verificación

- Build: `./gradlew.bat :app:assembleCollectorDebug :app:assembleReceiverDebug`.
- Device: `adb shell appops set com.marco.tracker GET_USAGE_STATS allow` y `adb shell pm grant com.marco.tracker android.permission.READ_CALL_LOG` / `READ_CONTACTS`; abrir apps, bloquear/desbloquear pantalla, forzar sync y consultar endpoints con curl.
- Si HyperOS no entrega eventos de pantalla por `queryEvents`, agregar fallback con `BroadcastReceiver` de `ACTION_SCREEN_ON`/`OFF`/`ACTION_USER_PRESENT`.
