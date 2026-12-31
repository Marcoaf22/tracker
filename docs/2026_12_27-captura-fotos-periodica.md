# Captura periódica de fotos (cada 5 min)

Fecha: 2026-12-27
Actualizado: 2026-12-29
Estado: implementado y desplegado (schema aplicado, backend en Vercel, verificado en dispositivo). Desde 2026-12-29 la captura es siempre activa mientras haya permiso de cámara; se eliminó el flag `photos_enabled`.

## Objetivo

Permitir que el collector saque una foto en baja calidad cada **5 min**, la guarde localmente en cola y la suba a **Supabase Storage** (bucket privado `photos` + tabla `public.photos`) para verla desde el receptor.

## Restricciones reales (Android 14 / HyperOS)

- Requiere permiso en runtime `CAMERA` y `<uses-permission android:name="android.permission.FOREGROUND_SERVICE_CAMERA" />`.
- En Android 14 (`targetSdk = 34`), un Foreground Service con tipo `camera` **NO** puede arrancarse desde `BOOT_COMPLETED` ni desde background (`ForegroundServiceStartNotAllowedException`); debe iniciarse con la app abierta.
- Android 12+ muestra siempre el indicador verde de cámara mientras esté abierta (no se puede ocultar).
- Otra app usando la cámara, pantalla apagada o ahorro de batería en HyperOS pueden abortar la toma: manejar `onError`/`onDisconnected` sin reintentos en loop y cerrar `CameraDevice` siempre en `finally`.
- Primer frame de Camera2 suele salir oscuro: usar warm-up corto de AE (~500 ms) con `SurfaceTexture` offscreen + `TEMPLATE_STILL_CAPTURE` y timeout duro (10 s).

## Decisiones de arquitectura

- **Camera2 directo (sin CameraX)**: mantiene el proyecto sin dependencias androidx (hoy solo usa `osmdroid`).
- **Imágenes en Supabase Storage (bucket privado `photos`)**, metadatos en `public.photos`. No meter base64/binarios en `POST /api/ingest` ni en JSONB de Postgres.
- **Baja calidad en el collector**: redimensionado a máx `640px` lado mayor, JPEG calidad `50%` (~15–45 KB por foto) para respetar el límite de body de Vercel (4.5 MB) y ahorrar datos/espacio en Supabase.
- **Siempre activa con permiso de cámara**: no hay switch de activación; el único gate es `CAMERA`. Intervalo default `5` min (`1..1440`); cámara default `both` (trasera + frontal secuencial en el mismo ciclo; también permite solo `back` o solo `front`).

## Plan por capas

### 1. Supabase (`back/sql/schema.sql`)
- Crear tabla `public.photos`:
  - `device_id text not null`, `id bigint not null` (PK compuesta `(device_id, id)`).
  - `ts bigint`, `camera text`, `storage_path text not null`, `mime_type text not null`, `width int`, `height int`, `size_bytes int`, `received_at bigint not null`.
- Índice `(device_id, ts desc nulls last, id desc)`.
- RLS activado sin acceso público (solo `service_role`).
- Bucket privado `photos` en Supabase Storage (se crea desde el SQL/panel o lazy con `service_role` en el backend).

### 2. Backend (`back/`)
- `back/src/db.js`:
  - `insertPhoto` (idempotente por `(device_id, id)`): asegura bucket privado `photos`, sube bytes a `{device_id}/{id}.jpg` y hace upsert en `public.photos`.
  - `listDevices`: agregar contador `photos`.
  - `devicePhotos(deviceId, limit)`: consulta metadatos y genera `signed_url` temporal (1 h) en lote con `createSignedUrls`.
- `back/src/app.js`:
  - `POST /api/photos` — recibe JPEG crudo (`Content-Type: image/jpeg`, metadatos en headers `X-Device-Id`, `X-Device-Name`, `X-Photo-Id`, `X-Photo-Ts`, `X-Photo-Camera`, `X-Photo-Width`, `X-Photo-Height`). Límite de body 2 MB.
  - `GET /api/devices/{id}/photos?limit=N` (default 100, máx 500).
- Rutas Vercel:
  - `back/api/photos.js` (estático, reexporta `src/vercel.js`).
  - `back/vercel.json`: agregar rewrite `/api/devices/:id/photos` → `/api/devices/index.js?__device_id=:id&__resource=photos`.
  - `back/src/app.js`: soportar `__resource=photos` junto con path normal.

### 3. Collector (`app/src/collector/`)
- `AndroidManifest.xml`: agregar `CAMERA`, `FOREGROUND_SERVICE_CAMERA`, `uses-feature camera.any (required=false)`, servicio separado `PhotoCaptureService` (`foregroundServiceType="camera"`) y `PhotosActivity`.
  - `TrackerService` queda solo con `location` para seguir arrancando en `BOOT_COMPLETED`.
- `SyncSettings.kt` + `SettingsActivity`:
  - `photoIntervalMinutes: Int = 5` (rango `1..1440`)
  - `photoCamera: String = "both"` (`"both"` / `"back"` / `"front"`)
- `DbHelper.kt` (`DB_VERSION = 5` actual):
  - Tabla `photo_logs` (`id`, `ts`, `camera`, `file_path`, `width`, `height`, `size_bytes`, `luma`, `synced_at`) + índice en `synced_at`.
- `PhotoCapturer.kt`:
  - `Camera2` + `SurfaceTexture(0)` offscreen + `ImageReader(JPEG)`, warm-up AE ~600 ms, downscale a máx `640px` y JPEG `50%`, archivo en `filesDir/photos/{ts}.jpg`, cierre garantizado.
- `PhotoCaptureService.kt`:
  - FGS tipo `camera` que toma foto trasera y luego frontal (secuencial para evitar errores de cámara concurrente en HyperOS) cada `photoIntervalMinutes` (default 5 min).
  - `lastStartError` guarda el fallo de arranque; al volver a la app (`MainActivity` `onResume`/`onNewIntent`), al guardar settings, al otorgar `CAMERA` o en un sync exitoso se reconcilia el servicio si hay permiso de cámara.
- `SyncManager.kt`:
  - Sube fotos pendientes 1 a 1 con `POST /api/photos`, marca `synced_at` y elimina el archivo local (`file.delete()`); quedan los metadatos de `photo_logs` para el historial (la UI muestra "eliminada local").
  - Las fotos oscuras se marcan con `isDark`/`luma` en local; no se excluyen del envío ni del backend.
  - Criterio de oscuridad (29/12): `isDark` se calcula con el porcentaje de píxeles muestreados (paso 4) con luminancia >= 30/255; es oscura si ese porcentaje es < 1.5% (el promedio `luma` se sigue guardando para diagnóstico). Así una foto nocturna con una cara visible se conserva; una realmente negra da 0% de píxeles >= 30.
  - El scheduler de sync usa alarma (`AlarmManager.setAndAllowWhileIdle` + `SyncAlarmReceiver`) con fallback de reconciliación al abrir la app, porque un `ScheduledExecutorService` in-process se congela en Doze.
- `MainActivity.kt` + `PhotosActivity.kt`:
  - Solicita `CAMERA` si falta, arranca `PhotoCaptureService` en foreground y muestra tarjeta **Fotos** para ver capturas locales (miniatura, pantalla completa, estado subida/pendiente).

### 4. Receptor (`app/src/receiver/`)
- `RemoteApi.kt`:
  - Leer `photos` en `RemoteDevice`.
  - Agregar `loadPhotos(context, deviceId)` → `GET /api/devices/{id}/photos`.
- `DeviceDetailActivity.kt`:
  - Mostrar contador de fotos y botón `Ver fotos`.
- `RemotePhotosActivity.kt` + layout:
  - Lista/grilla paginada con fecha/hora, cámara y miniatura descargada desde `signed_url` (con cache simple en disco/memoria).
  - Tap para ver foto en pantalla completa.

## Verificación prevista

1. Backend local (`node --check` + smoke test de `POST /api/photos`, duplicados, `GET /api/devices/:id/photos` y rewrite `__resource=photos`).
2. Supabase: tabla `public.photos`, RLS y bucket privado `photos` creados.
3. Deploy Vercel: `curl` de subida JPEG + listado con `signed_url` accesible y expiración configurada.
4. Cel real (Android 14 / HyperOS):
   - Permiso `CAMERA` denegado → aviso claro, no crashea.
   - Toma manual + periódica cada 10 min → JPEG válido (< 200 KB), cámara liberada, upload OK, archivo local limpiado.
   - Receptor muestra contador y miniatura/foto completa.
5. Verificar que `BootReceiver` + `TrackerService` (`location`) siguen funcionando tras reinicio sin crash de Android 14.

## Orden sugerido de implementación

1. Supabase schema + bucket privado.
2. Backend (`back/src/db.js`, `app.js`, `api/photos.js`, `vercel.json`) + deploy + prueba con `curl`.
3. Collector (`DbHelper` v4, `SyncSettings`, `PhotoCapturer`, `PhotoCaptureService`, `SyncManager`, UI).
4. Receptor (`RemoteApi`, `DeviceDetailActivity`, `RemotePhotosActivity`).
