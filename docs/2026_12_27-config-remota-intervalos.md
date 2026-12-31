# Configuración remota de intervalos + intervalo de ubicación desde 1 min

Fecha: 2026-12-27
Actualizado: 2026-12-29
Estado: implementado (collector, backend y receptor); pendiente heartbeat para recibir config sin datos pendientes. El flag `photos_enabled` fue eliminado el 2026-12-29 (captura siempre activa con permiso de cámara).

## Objetivo

1. Permitir configurar el intervalo de ubicación desde **1 min** (`1..1440` en lugar de `5..1440`) y renombrar la etiqueta a **Intervalo de ubicación (minutos)** para mayor claridad.
2. Permitir que el **receptor** modifique los intervalos de un dispositivo (`ubicacion`, `fotos`, `envio` y estado/cámara de fotos) y que el **collector** los verifique y aplique automáticamente en cada sync.

## Plan por capas

### 1. Ajuste local de etiqueta y rango (`app/src/main/`)
- `SyncSettings.kt`:
  - `MIN_CAPTURE_INTERVAL_MINUTES = 1` (antes `5`).
  - Mantener `DEFAULT_CAPTURE_INTERVAL_MINUTES = 5`.
- `strings.xml`:
  - `settings_capture_interval_label` → `Intervalo de ubicación (minutos)`
  - `settings_error_capture_interval` → `El intervalo de ubicación debe ser un número entre %1$d y %2$d`

### 2. Supabase (`back/sql/schema.sql`)
- Agregar columnas en `public.devices` (o tabla `device_config`, más limpio directo en `devices` por ser 1:1):
  - `capture_interval_minutes integer` (nullable, `1..1440`)
  - `sync_interval_minutes integer` (nullable, `1..1440`)
  - `photo_interval_minutes integer` (nullable, `1..1440`)
  - `photo_camera text` (nullable: `both` | `back` | `front`)
  - `config_updated_at bigint` (nullable)
- `nullable` significa: "no forzar, el collector conserva su valor local".

### 3. Backend (`back/`)
- `back/src/db.js`:
  - `getDeviceConfig(deviceId)` / `updateDeviceConfig(deviceId, patch)` con validación de rangos (`1..1440`) y valores permitidos de cámara.
  - *(No implementado)* `listDevices` no incluye `config`; el receptor la pide con `GET /api/devices/:id/config`.
- `back/src/app.js` + `back/vercel.json`:
  - `GET /api/devices/:id/config` — devuelve la config remota vigente del dispositivo.
  - `PUT /api/devices/:id/config` (o `PATCH`) — actualiza la config desde el receptor.
  - Rewrite en `back/vercel.json`: `/api/devices/:id/config` → `/api/devices/index.js?__device_id=:id&__resource=config`.
- *(Opcional más simple)*: devolver también `config` dentro de la respuesta de `POST /api/ingest` para que el collector la reciba **sin hacer un request extra**.

### 4. Collector (`app/src/collector/`)
- `SyncManager.kt`:
  - `applyRemoteConfig` lee `config` de la respuesta de `POST /api/ingest` (no hace `GET` extra).
  - Compara `config_updated_at` contra el último aplicado (`applied_config_at` en `SharedPreferences`).
  - Si hay cambios:
    - Guarda nuevos valores en `SyncSettingsStore`.
    - Llama `TrackerService.requestRefresh(app)` (reprograma ubicación).
    - Llama `SyncScheduler.reschedule(app)` (reprograma envío).
    - Llama `PhotoCaptureService.syncState(app, refresh = true)` (reprograma/prende/apaga fotos).
  - Si el sync no tiene ubicaciones/notificaciones pendientes y el dispositivo ya está registrado, no hace `POST /api/ingest`: la config remota solo se recibe cuando hay algo para enviar (no hay heartbeat).
  - Si `PhotoCaptureService` no puede iniciar en background (Android 14), queda `lastStartError` y la app lo reconcilia al abrir (`MainActivity` `onResume`/`onNewIntent`).

### 5. Receptor (`app/src/receiver/`)
- `RemoteApi.kt`:
  - `loadDeviceConfig(deviceId)` y `updateDeviceConfig(deviceId, config)`.
- `DeviceDetailActivity.kt` (o nueva `RemoteDeviceConfigActivity.kt`):
  - Sección/botón **Configurar intervalos** con campos:
    - Intervalo de ubicación (`1..1440` min)
    - Intervalo de envío (`1..1440` min)
    - Intervalo de fotos (`1..1440` min) + selector `Ambas / Trasera / Frontal`
  - Botón **Guardar** → `PUT /api/devices/:id/config` con feedback (`"Se aplicará en el próximo sync del dispositivo"`).

## Riesgos / límites

- **Latencia de aplicación:** el cambio no es instantáneo; se aplica en el próximo sync del collector (si el intervalo de envío está en 60 min, puede tardar hasta 60 min en enterarse).
- **Android 14 + cámara:** el SO puede bloquear el arranque del FGS `camera` desde background si la app no tiene allowlist temporal; el collector registra el fallo y reintenta al abrir la app. Los syncs disparados por `SyncAlarmReceiver` suelen recibir allowlist temporal y logran iniciar el servicio.
- **Doze:** el envío programado usa `AlarmManager.setAndAllowWhileIdle`; en Doze profundo Android aplica cuota y puede diferir la alarma (además del límite de red de Doze). Con `sync_interval_minutes` muy bajo, no esperar cadencia exacta en Doze sin whitelist de batería.
- **Batería:** ubicación cada `1 min` consume mucha más batería que `5 min`.

## Orden de implementación

1. `SyncSettings.kt` + `strings.xml` (rango `1..1440` y etiqueta nueva).
2. `schema.sql` + `back/src/db.js` + `app.js` + `vercel.json`.
3. `SyncManager.kt` (aplicar config remota).
4. `RemoteApi.kt` + UI en receptor (`RemoteDeviceConfigActivity`).
