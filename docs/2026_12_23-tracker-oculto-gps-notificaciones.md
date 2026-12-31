# Tracker Collector + Receptor

Fecha: 2026-12-23
Actualizado: 2026-12-28
Paquetes:
- Collector: `com.marco.tracker`
- Receptor: `com.marco.tracker.receiver` (`versionNameSuffix "-receiver"`)

> Nota (2026-12-29): las menciones a `photos_enabled` en este documento son históricas; el flag fue eliminado y la captura de fotos quedó siempre activa mientras haya permiso de cámara.

## Objetivo

Generar dos APKs desde el mismo proyecto con flavors de producto:
- `collector`: captura ubicación y notificaciones, guarda en SQLite local, exporta CSV y sincroniza con un servidor autenticado.
- `receiver`: solo consulta el servidor; muestra dispositivos, detalle, mapa, historial de ubicaciones y notificaciones remotas. No captura ubicación ni escucha notificaciones.

Uso previsto: dispositivo propio. El collector mantiene una notificación FGS transparente con los intervalos activos; el sistema operativo muestra el indicador de ubicación. No hay selector de rol en tiempo de ejecución.

Ambas apps pueden instalarse y convivir en el mismo dispositivo: `com.marco.tracker` (emisor, label `Tracker`) y `com.marco.tracker.receiver` (receptor, label `Tracker Receptor`) tienen distinto `applicationId`, UID y almacenamiento; no comparten `sharedUserId`, providers ni autoridades. El receptor no requiere permisos de ubicación ni de notificaciones.

## Build y variantes

- `app/build.gradle.kts`: `flavorDimensions += "role"`, flavors `collector` y `receiver`; `minSdk 26`, `targetSdk 34`, `compileSdk 36`; Kotlin/Java 17.
- Dependencia única: `org.osmdroid:osmdroid-android:6.1.20`.
- Manifests separados por source set:
  - `app/src/collector/AndroidManifest.xml`: permisos de ubicación/FGS/notificaciones/`RECEIVE_BOOT_COMPLETED`/`WAKE_LOCK`, actividades, servicios del collector, `BootReceiver` y `SyncAlarmReceiver` (no exportado).
  - `app/src/receiver/AndroidManifest.xml`: solo `INTERNET` y `ACCESS_NETWORK_STATE`; actividades del receptor; sin `BootReceiver`.
  - `app/src/main/AndroidManifest.xml`: base sin permisos ni componentes.
- Código del collector en `app/src/collector/java/com/marco/tracker/`; código del receptor en `app/src/receiver/java/com/marco/tracker/`; layouts exclusivos en el `res/layout` de cada flavor.
- Código compartido en `app/src/main/java/com/marco/tracker/`: `Models.kt`, `MapRenderer.kt`, `LocationAdapter.kt`, `NotificationAdapter.kt`, `SyncSettings.kt`.

Comandos:

```bash
./gradlew.bat :app:assembleCollectorDebug
./gradlew.bat :app:assembleReceiverDebug
./gradlew.bat :app:assembleDebug   # ambos flavors
```

Salidas:
- `app/build/outputs/apk/collector/debug/app-collector-debug.apk`
- `app/build/outputs/apk/receiver/debug/app-receiver-debug.apk`

Estado 2026-12-25: ambos builds compilan. Verificado en manifiestos fusionados que el APK receptor no incluye permisos de ubicación, notificaciones ni `FOREGROUND_SERVICE`; tampoco incluye `TrackerService` ni `NotificationLogService`.

## Collector

### Captura y servicio

- `MainActivity`: pide permisos de ubicación (`POST_NOTIFICATIONS` en API 33+ y `CAMERA` si fotos activas) y arranca `TrackerService`; en `onResume`/`onNewIntent` reconcilia `PhotoCaptureService` si quedó pendiente o faltaba permiso. Muestra estado del servicio, contadores locales, estado de envío, pendientes, píldora de estado de fotos (`Falta cámara`/`Pendiente`/countdown), exportación CSV y accesos a historial/notificaciones/fotos/settings.
- `TrackerService`: `ForegroundService` con `foregroundServiceType="location"`.
  - Captura cada intervalo configurable de 1 a 1440 min (default 5), con primera captura inmediata.
  - Captura one-shot: API 30+ usa `getCurrentLocation` con `CancellationSignal` y timeout de 30 s; API 26-29 usa `requestSingleUpdate`. Sin alarmas exactas.
  - Agendado híbrido: `Handler` en proceso más alarma de respaldo `AlarmManager.setAndAllowWhileIdle` (`CaptureScheduler`/`CaptureAlarmReceiver`) para despertar en Doze; wake lock parcial durante la captura (≤35 s). `CaptureScheduler` usa requestCode 3002.
  - Receiver dinámico de `LocationManager.PROVIDERS_CHANGED_ACTION`/`MODE_CHANGED_ACTION`: al habilitarse el GPS dispara captura inmediata (debounce 10 s, cancela el próximo agendado); al deshabilitarse cancela la captura en vuelo. Si la captura falla o no hay fix con GPS activo, reintenta a los 20 s hasta 2 veces y luego vuelve al intervalo configurado.
  - Con GPS deshabilitado omite la captura y reintenta en el próximo intervalo; no usa `lastKnownLocation`.
  - Notificación propia con canal silencioso de baja importancia `tracker_service_v2`; elimina los canales legados `tracker_service_v1` y `tracker_fgs`; ícono vectorial propio `ic_service_gear.xml`, título estático `service_notification_title`. El indicador de privacidad y la entrada FGS del sistema no se pueden ocultar.
- `PhotoCaptureService`: FGS tipo `camera` separado (fotos activas, default apagado, cámara `both`/`back`/`front`), intervalo `photo_interval_minutes` (1-1440, default 5). Toma trasera y frontal secuencial; `PhotoCapturer` usa Camera2 + `SurfaceTexture` offscreen, JPEG baja calidad (máx 640px, ~2-6 KB), guarda `isDark`/`luma`; `lastStartError` registra fallo de arranque. En Android 14 no puede iniciarse desde background sin allowlist; se reconcilia al abrir la app o al disparar el sync por alarma.
- `NotificationLogService`: `NotificationListenerService`; guarda notificaciones de apps de usuario y aplica `NotificationFilter`.
- `BootReceiver`: recibe `BOOT_COMPLETED`; si hay permiso de ubicación (`ACCESS_FINE_LOCATION` o `ACCESS_COARSE_LOCATION`), inicia `TrackerService` con `startForegroundService`. No usa `LOCKED_BOOT_COMPLETED`. Requiere `RECEIVE_BOOT_COMPLETED` y, en MIUI, Autostart habilitado. `TrackerService` reprograma la alarma de sync al arrancar.
- `SyncScheduler`: `AlarmManager.setAndAllowWhileIdle` (`ELAPSED_REALTIME_WAKEUP`) + `SyncAlarmReceiver` (goAsync + `PARTIAL_WAKE_LOCK`), porque un `ScheduledExecutorService` in-process se congela en Doze. Primer envío a los ~5 s; luego intervalo `sync_interval_minutes` (1-1440, default 10); ante error backoff 1/2/4… min con tope en el intervalo (contador persistido en `sync_state`); éxito/skip reprograma intervalo. Cancelada en `TrackerService.onDestroy`.
- Config remota: `SyncManager.applyRemoteConfig` aplica `capture_interval_minutes`, `sync_interval_minutes`, `photo_interval_minutes`, `photos_enabled`, `photo_camera` cuando llega `config.config_updated_at` mayor al `applied_config_at` local; la config viene en la respuesta de `POST /api/ingest` (sin heartbeat). Reprograma servicios y scheduler; si `photos_enabled=true` y falta `CAMERA` o falla el arranque, lo registra y la app lo resuelve al abrirse.

### Settings del collector

- Nombre del dispositivo (default `Build.MODEL`, fallback `Android`), URL, token obligatorio, intervalo de captura, intervalo de envío, switch de envío, probar conexión y guardar.
- Al guardar: actualiza settings, reprograma scheduler y refresca el servicio; si cambia la URL ofrece reenviar todo el historial o solo lo nuevo.
- `SyncManager`: lotes de hasta 200 ubicaciones y 200 notificaciones, hasta 50 rondas por corrida; registra/actualiza metadatos del dispositivo y envía `device_name`; deduplica el backend por `(device_id, id)`.

### SQLite y filtros

- `DbHelper`: `SQLiteOpenHelper` singleton (`tracker.db`), escrituras serializadas; `DB_VERSION = 5`.
- Tablas `location_points`, `notification_logs` y `photo_logs` (`id`, `ts`, `camera`, `file_path`, `width`, `height`, `size_bytes`, `luma`, `synced_at`); índices de synced y filtros v2.
- Delete-on-sync: al confirmar un lote, `markLocationsSynced`/`markNotificationsSynced` borran las filas subidas; las fotos se marcan con `synced_at` y se elimina el archivo local tras subirlas (quedan metadatos en `photo_logs`).
- Historial de ubicaciones: filtros de fecha (Todo/Hoy/Ayer/7 días/rango), sin filtro de app.
- Notificaciones: filtros por app, fecha y texto con debounce; `FilterBar` sticky con auto-scroll y estado vacío.
- `CsvExporter`: exporta tablas a `Android/data/com.marco.tracker/files/*.csv`.
- Filtro de notificaciones: descarta propias, ongoing, group summary, categorías de sistema y deny-list de paquetes de sistema/MIUI/Google; se puede ajustar con `notification-filter.txt` (`allow=` gana sobre `deny=`).

### Mapa

- `LocationMapActivity` usa `MapRenderer` con tiles OSM (`TileSourceFactory.MAPNIK`), caché privada `files/osmdroid/tiles`, atribución `© OpenStreetMap contributors` y sin API key.
- Punto único o polilínea cronológica con marcadores Inicio/Fin; span mínimo de bounds `0.006` lon y `0.004` lat para evitar zoom fuera del máximo de tiles OSM cuando los puntos están juntos.
- `src/debug/AndroidManifest.xml` habilita cleartext solo en debug.

## Receptor

- `ReceiverActivity`: lista de dispositivos del servidor, actualizar, configuración, estados vacío/error y reintento. Click abre `DeviceDetailActivity`.
- `DeviceDetailActivity`: resumen del dispositivo (última señal, registro, cantidades, último punto) y accesos a mapa remoto, historial y notificaciones remotas.
- `RemoteLocationsActivity` y `RemoteNotificationsActivity`: listados remotos paginados por límite del backend, con estados vacío/error.
- `RemoteMapActivity`: mapa OSM con `MapRenderer` y ubicaciones remotas del dispositivo.
- `SettingsActivity` del receptor: URL, token, guardar y probar conexión; no configura captura porque el receptor no captura.
- `RemoteApi`: `HttpURLConnection` + `org.json`, timeouts 10 s/20 s, `Authorization: Bearer <token>`, `X-Device-Id`, `User-Agent Tracker/1.0 (com.marco.tracker)`. No usa SQLite local ni servicios de ubicación/notificaciones.

Flujo de uso del receptor:
1. Iniciar backend con `MOCK_TOKEN` no vacío.
2. En el receptor, abrir Configuración, cargar URL y token, probar conexión y guardar.
3. Abrir la lista de dispositivos y consultar detalle, mapa, historial o notificaciones.
4. Para dispositivo físico/emulador con servidor en la PC: `adb -s <serial> reverse tcp:8787 tcp:8787`; URL `http://127.0.0.1:8787`. Para red real usar la IP del servidor.

## Backend mock

- `mock-server/server.py` con stdlib (`http.server` + `sqlite3`); DB `mock-server/data.db`; bind `127.0.0.1:8787`.
- Requiere variable `MOCK_TOKEN` no vacía. `/health` es público; todas las rutas de datos exigen `Authorization: Bearer <token>` y responden 401 si falta o no coincide.
- Endpoints:
  - `POST /api/ingest` (requiere `X-Device-Id` y token)
  - `GET /api/devices`
  - `GET /api/devices/{id}/locations?limit=N`
  - `GET /api/devices/{id}/notifications?limit=N`
  - `GET /stats`
- `limit` opcional: 1-10000, default según endpoint; IDs de dispositivo en path se percent-decodean.
- Tabla `devices` (`device_id`, `display_name`, `created_at`, `last_seen_at`), backfill desde tablas legadas; dedupe por `(device_id, id)`; lista de dispositivos incluye contadores y `latest_location`.
- Ejecutar:

```powershell
$env:MOCK_TOKEN = "cambiar-por-token-largo"
python mock-server/server.py
```

Dejar desacoplado en PowerShell:

```powershell
Start-Process python -ArgumentList 'mock-server/server.py' -WorkingDirectory <repo> `
  -RedirectStandardOutput mock-server/server.log `
  -RedirectStandardError mock-server/server.err -WindowStyle Hidden
```

- Tests: `python mock-server/test_server.py` (5 tests OK al 2026-12-25).
- Si había un proceso viejo del mock corriendo, reiniciarlo con el token nuevo antes de QA.
- El mock legacy no implementa `/api/photos` ni config remota (`/api/devices/:id/config`); para fotos/config usar el backend Node (`back/`).

## Instalación y permisos

```bash
S=<serial-adb>
./gradlew.bat :app:assembleDebug
adb -s $S install -r app/build/outputs/apk/collector/debug/app-collector-debug.apk
adb -s $S install -r app/build/outputs/apk/receiver/debug/app-receiver-debug.apk
```

En MIUI, si `adb install` falla con `INSTALL_FAILED_USER_RESTRICTED` (también aplica al receptor):

```bash
MSYS_NO_PATHCONV=1 adb -s $S push app/build/outputs/apk/collector/debug/app-collector-debug.apk /data/local/tmp/app-collector-debug.apk
MSYS_NO_PATHCONV=1 adb -s $S shell pm install -r -t /data/local/tmp/app-collector-debug.apk
```

Para el receptor, repetir con `app-receiver-debug.apk` y `/data/local/tmp/app-receiver-debug.apk`.

Antes de probar captura y arranque automático, la ubicación global del teléfono debe estar encendida (`cmd location set-location-enabled true`). En MIUI habilitar Autostart y batería sin restricciones para el collector.

Permisos del collector:

```bash
adb -s $S shell pm grant com.marco.tracker android.permission.ACCESS_FINE_LOCATION
adb -s $S shell pm grant com.marco.tracker android.permission.ACCESS_COARSE_LOCATION
adb -s $S shell pm grant com.marco.tracker android.permission.ACCESS_BACKGROUND_LOCATION
adb -s $S shell pm grant com.marco.tracker android.permission.POST_NOTIFICATIONS
adb -s $S shell cmd notification allow_listener com.marco.tracker/com.marco.tracker.NotificationLogService
adb -s $S shell dumpsys deviceidle whitelist +com.marco.tracker
adb -s $S shell am start -n com.marco.tracker/.MainActivity
```

El receptor no necesita permisos de runtime. Para abrir el receptor:

```bash
adb -s $S shell am start -n com.marco.tracker.receiver/com.marco.tracker.ReceiverActivity
```

## QA e historial

### Verificado antes de los flavors (2026-12-23)

- Base SQLite v2/v3, filtros de notificaciones y ubicaciones, rotación, CSV, mapa OSM y dedupe de sync.
- Sync al mock legacy sin token, reenvío total y deduplicación por `(device_id, id)`.
- Permisos y listener reconectados en Xiaomi 22021211RG (munch, HyperOS V816.0.12.0.ULMMIXM, Android 14).

### Verificado el 2026-12-25

- `./gradlew.bat :app:assembleDebug`: OK para collector y receiver.
- Manifiestos fusionados revisados: collector con permisos completos; receptor solo INTERNET/ACCESS_NETWORK_STATE y sin servicios de captura.
- `python mock-server/test_server.py`: 5 tests OK.

### Verificado el 2026-12-27 (Xiaomi 22021211RG, HyperOS V816, Android 14)

- `./gradlew.bat :app:assembleCollectorDebug :app:assembleReceiverDebug`: OK.
- Manifiestos fusionados: collector con `RECEIVE_BOOT_COMPLETED` y `BootReceiver` (`BOOT_COMPLETED`); receiver solo `INTERNET`/`ACCESS_NETWORK_STATE`, sin `BootReceiver` ni servicios de captura.
- Instalación: collector actualizado con `adb install -r`; el receptor falló primero con `INSTALL_FAILED_USER_RESTRICTED` y se instaló con push + `pm install -r -t`.
- Coexistencia: `pm list packages` muestra `com.marco.tracker` y `com.marco.tracker.receiver`; collector conservó permisos runtime; `query-receivers ... BOOT_COMPLETED com.marco.tracker` devuelve `com.marco.tracker/.BootReceiver`.
- La ubicación global estaba apagada (`location_mode=0`); se activó con `cmd location set-location-enabled true` (modo 3). El collector arrancó con canal `tracker_service_v1` y capturó una ubicación a las 11:50:26 (primer registro nuevo desde el 23/12).
- El launcher MIUI registró `Launcher.AllAppsList updatePackage` para ambos paquetes tras la instalación; falta confirmación visual en el drawer.
- Se ejecutó reinicio real a las 11:50:56. El ADB inalámbrico no reconectó automáticamente; la verificación del arranque automático tras boot queda pendiente de reconectar ADB.

### Verificado el 2026-12-28 (Xiaomi 22021211RG, Android 14, HyperOS)

- Builds `:app:assembleCollectorDebug :app:assembleReceiverDebug` OK; `DB_VERSION = 5`.
- Finding 5 reproducido con APK previo: con `photos_enabled=true` remoto y app en background (sync por timer in-process), `PhotoCaptureService.ensureForeground` lanzó `SecurityException` (`Starting FGS with type camera ... targetSDK=34 ... must be in the eligible state/exemptions`), el servicio hizo `stopSelf()` y la config quedó aplicada (`applied_config_at` actualizado) sin servicio corriendo; abrir la app no lo recuperaba.
- Fix 5 verificado con APK nuevo: sync por alarma con `CAMERA` revocada → `photos_enabled=true` guardado pero `PhotoCaptureService` no arranca (solo queda `TrackerService` en `dumpsys activity services`); al otorgar `CAMERA` y abrir la app, `MainActivity` (`onNewIntent`/`onResume`) inicia `PhotoCaptureService` en foreground y sube las fotos pendientes (ids 103/104 y luego 105-108).
- Finding 6 reproducido con APK previo: en IDLE forzado (`cmd deviceidle force-idle`, `mWakefulness=Dozing`, pantalla apagada, sin cargador, de 00:08:53 a 00:11:40) el sync esperado a las 00:09:25 no corrió y apareció a las 00:10:59 (~95 s tarde); captura GPS de 00:09:16 → 00:10:16; `dumpsys alarm` sin alarmas de la app.
- Fix 6 verificado con APK nuevo: `dumpsys alarm` muestra `ELAPSED_WAKEUP` tag `*walarm*:com.marco.tracker.action.SYNC_ALARM`; en `IDLE` forzado + pantalla apagada + sin cargador la alarma fue diferida por cuota de Doze (~3m35s) pero disparó (00:22:33), aplicó config remota y sincronizó OK mientras seguía `IDLE`; luego reprogramó siguiente alarma. `WAKE_LOCK` y `SyncAlarmReceiver` presentes.
- Fotografía periódica: capturas reales `back`/`front` guardadas y subidas, archivo local eliminado; fotos oscuras marcadas (`dark=true`, luma 2.5) sin bloquear envío.

### Verificado el 2026-12-29 (Xiaomi 22021211RG, Android 14, HyperOS)

- Captura ante encendido breve de ubicación: con GPS apagado el tick omite la captura y reprograma; al ejecutar `cmd location set-location-enabled true` el receiver dispara captura inmediata y guarda el punto (demora ~8 s con fix real); al apagarlo durante una captura en vuelo se cancela y reprograma el intervalo. `dumpsys alarm` muestra `ELAPSED_WAKEUP` con tag `*walarm*:com.marco.tracker.action.CAPTURE_ALARM`.
- El agendado normal usa `Handler` (inmediato al arrancar) y la alarma queda como respaldo para Doze.

### Pendiente de QA en dispositivo

1. Reconectar ADB tras el reinicio y verificar `BootReceiver` real: log `Servicio iniciado tras reinicio`, proceso/FGS antes de abrir la app y nueva captura. Si MIUI lo bloquea, habilitar Autostart y batería sin restricciones.
2. Collector: sync autenticado contra backend, intervalo de captura configurable, reconexión del listener de notificaciones y comportamiento real de Doze/MIUI a 5/10 min.
3. Receptor: abrir, configurar URL/token, probar conexión, lista de dispositivos, detalle, mapa remoto, historial, notificaciones, token inválido/401, estados vacíos/error y reintento.
4. Drawer: confirmar visualmente `Tracker` y `Tracker Receptor`; si no aparecen, refrescar caché/estado de MIUI Home y revisar `Seguridad → Ocultar apps`.
5. Confirmar bug de notificaciones de WhatsApp con `flags=0x200` (`FLAG_GROUP_SUMMARY`) y eliminar el `Log.d` temporal de `NotificationLogService` cuando se valide.

## Límites conocidos

- El collector mantiene una notificación FGS obligatoria; el ícono de ubicación del sistema no se oculta.
- El receptor depende de red y del backend; sin token válido no muestra datos.
- En release, HTTP cleartext no está habilitado; para producción usar HTTPS o configurar red explícitamente.
- SQLite local y token se guardan sin cifrar en prefs privadas de la app.
- La captura programada combina `Handler` + alarma `setAndAllowWhileIdle`; en Doze/MIUI la alarma puede diferirse por cuota (no es exacta), aunque encender el GPS dispara captura inmediata mientras el servicio esté activo. Requiere whitelist y Autostart para el collector.
- El sync programado ahora usa alarma con despertador (`setAndAllowWhileIdle`), pero en Doze profundo Android aplica cuota de alarmas (~1 cada 9 min por app) y restricción de red; con intervalos de 1 min el envío real puede ser menos frecuente. `ACCESS_BACKGROUND_LOCATION` fue denegado en las pruebas; el FGS de ubicación iniciado desde `MainActivity`/alarma funciona, pero el arranque por `BOOT_COMPLETED` debe verificarse con reinicio real.
- Las fotos se pueden capturar con pantalla apagada pero HyperOS/ahorro de batería puede abortar la cámara; las oscuras (luma baja) se guardan y suben igual.
- El arranque automático tras reinicio requiere que la app haya sido abierta al menos una vez, `RECEIVE_BOOT_COMPLETED`, permiso de ubicación vigente y, en MIUI, Autostart habilitado; un force-stop del usuario impide recibir `BOOT_COMPLETED` hasta abrir la app.
- Con la ubicación global del teléfono apagada, el FGS puede estar corriendo pero no guarda puntos nuevos.
- El listener de notificaciones solo captura desde que está habilitado/conectado.
- El mapa usa tiles OSM online; sin red no hay fondo de mapa (los puntos igual se dibujan).
