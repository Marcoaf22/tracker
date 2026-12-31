# Captura de fotos siempre activa (sin `photos_enabled`)

Fecha: 2026-12-29
Estado: implementado en código; falta aplicar SQL/deploy del backend y probar en dispositivo

## Objetivo

Eliminar el flag `photos_enabled` de collector, receptor, backend y Supabase. La captura de fotos queda activa siempre que exista permiso `CAMERA`; el único límite es el permiso y las restricciones de Android para iniciar el FGS de cámara.

No hay APKs viejos ni versión 1 final: no se mantiene compatibilidad con el flag.

## Cambios por capa

### Collector

- `SyncSettings.kt`: se eliminaron `photosEnabled`, la clave `photos_enabled` y su lectura/escritura. Quedan `photoIntervalMinutes` y `photoCamera`.
- `SettingsActivity.kt` + `activity_settings.xml`: se eliminó el switch de fotos. Al guardar siempre se solicita `CAMERA` si falta o se refresca `PhotoCaptureService`. El estado muestra siempre las fotos pendientes.
- `MainActivity.kt`:
  - `reconcilePhotoService`, `ensureCollectorPermissions`, `bindPhotoState` y `refreshUi` ya no dependen de `photosEnabled`.
  - Al abrir/resumir la app se pide `CAMERA` si falta (una sola vez por sesión de Activity) y se arranca `PhotoCaptureService` si está otorgado.
- `PhotoCaptureService.kt`: todos los chequeos de `photosEnabled` reemplazados por `hasCameraPermission`. Sin permiso no inicia/omite captura y se detiene; con permiso corre el FGS y programa la captura cada `photoIntervalMinutes`.
- `SyncManager.kt`:
  - `applyRemoteConfig` ignora `photos_enabled` y sigue aplicando intervalos/cámara; siempre intenta `syncState(refresh = true)`.
  - Al terminar un sync exitoso, si el servicio no está corriendo y hay permiso, lo reconcilia con `PhotoCaptureService.syncState(app)`.
- `strings.xml` / `PhotosActivity`: se eliminó `settings_photos_enabled`; se actualizaron `settings_photos_hint` y `empty_photos_local`.
- `BootReceiver`: sin cambios. En Android 14 el FGS `camera` no puede iniciarse desde `BOOT_COMPLETED`; se mantiene la reconciliación al abrir la app, guardar settings, otorgar permiso, config remota y sync.

### Receptor

- `RemoteApi.kt`: se eliminó `photosEnabled` de `RemotePhotoConfig`, del body de `updateDeviceConfig` y de `parseRemoteConfig`.
- `RemoteDeviceConfigActivity.kt` + `activity_remote_config.xml`: se eliminó el switch. Quedan intervalo de fotos y selector de cámara.

### Backend y Supabase

- `back/src/app.js`: se eliminó la aceptación de `photos_enabled` en `PUT/PATCH /api/devices/:id/config`.
- `back/src/db.js`: se dejó de seleccionar y devolver `photos_enabled`.
- `back/sql/schema.sql`: se eliminó la columna de `create table` y del `alter table add column`; se agregó `drop column if exists photos_enabled` para limpiar la base existente.
- `back/README.md`: contrato de config y ejemplo curl actualizados sin `photos_enabled`.

### Documentación

- `docs/2026_12_27-captura-fotos-periodica.md`: decisión actualizada a captura siempre activa con permiso de cámara.
- `docs/2026_12_27-config-remota-intervalos.md`: eliminado el flag y el switch de la descripción.
- `docs/2026_12_23-tracker-oculto-gps-notificaciones.md`: nota de que las menciones al flag son históricas.

## Verificación

- `./gradlew :app:assembleCollectorDebug :app:assembleReceiverDebug` → BUILD SUCCESSFUL.
- `node --check back/src/app.js` y `node --check back/src/db.js` → OK.
- `grep` de `photos_enabled|photosEnabled|switchPhotosEnabled|settings_photos_enabled` en `app/` y `back/` → solo queda el `drop column if exists photos_enabled` de `back/sql/schema.sql`.

## Pendiente de despliegue / prueba en dispositivo

1. Desplegar `back/` en Vercel.
2. Ejecutar `back/sql/schema.sql` en Supabase (borra la columna `photos_enabled`).
3. Instalar APKs nuevos y verificar:
   - primer inicio pide `CAMERA`;
   - al otorgar permiso arranca `PhotoCaptureService` y hay captura inicial;
   - al revocar permiso el servicio se detiene y la UI muestra “Falta cámara”;
   - guardar settings sin switch mantiene la captura;
   - el receptor no muestra el switch y el `PUT` de config no envía `photos_enabled`;
   - tras matar el servicio, el próximo sync intenta reconciliarlo (si Android 14 lo bloquea, queda logueado y se recupera al abrir la app).
