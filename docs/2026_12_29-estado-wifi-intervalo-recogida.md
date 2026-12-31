# Estado del dispositivo: SSID y intervalo de recogida

Fecha: 2026-12-29
Estado: implementado en apps y backend (falta aplicar SQL/deploy del backend para persistir `collection_interval_minutes`)

## Problema

1. En "Estado del dispositivo" del receptor se veía la IP pero no el nombre del WiFi: `ssid` y `bssid` llegaban `null`.
2. No existía un campo visible para configurar la cadencia de recolección pasiva (uso, llamadas, contactos y estado).

## Causa del SSID

En Android 12+ `ConnectivityManager.getNetworkCapabilities()` devuelve `WifiInfo` con los campos sensibles a ubicación redactados (`<unknown ssid>`, `02:00:00:00:00:00`). Hacía falta leer por `WifiManager.connectionInfo` (o un `NetworkCallback` con `FLAG_INCLUDE_LOCATION_INFO`).

## Cambios

### Collector

- `AndroidManifest.xml`: agrega `ACCESS_WIFI_STATE`.
- `ContextCollector.kt`: parsea `WifiInfo` y, si falta SSID/BSSID, usa `WifiManager.connectionInfo` como fallback.
- `SyncSettings.kt`: nuevo `collectionIntervalMinutes` (`1..1440`, default `5`), persistido en `collection_interval_minutes`.
- `TrackerService.kt`: la recolección pasiva usa `collectionIntervalMinutes` (ya no `captureIntervalMinutes`).
- `SettingsActivity.kt` + `activity_settings.xml`: campo **Intervalo de recogida (minutos)** y línea en el estado.
- `SyncManager.kt`: aplica `collection_interval_minutes` de la config remota.

### Backend

- `back/sql/schema.sql`: columna `devices.collection_interval_minutes integer`.
- `back/src/app.js`: acepta `collection_interval_minutes` en `PUT/PATCH /api/devices/:id/config` (`null` o `1..1440`).
- `back/src/db.js`: la lee y devuelve en la config del dispositivo.

### Receptor

- `RemoteApi.kt`: `RemotePhotoConfig.collectionIntervalMinutes` en lectura/escritura.
- `RemoteDeviceConfigActivity.kt` + `activity_remote_config.xml`: campo **Intervalo de recogida (minutos)**.

## Verificación

- `./gradlew :app:assembleCollectorDebug :app:assembleReceiverDebug` OK.
- En dispositivo Realme: nueva fila de `device_context` sincronizada con `ssid: "SBD_5G"`, `bssid: "f0:0c:51:5b:3a:f7"`; recolección reprogramada cada 300000 ms (5 min).
- `node --check back/src/app.js back/src/db.js` OK.

## Pendiente de despliegue

- Ejecutar `back/sql/schema.sql` en Supabase (agrega `collection_interval_minutes`).
- Desplegar `back/` en Vercel para que el receptor pueda guardar el nuevo campo.
