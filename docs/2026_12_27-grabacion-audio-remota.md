# Grabación de audio remota bajo demanda

Fecha: 2026-12-27
Estado: plan (no implementado)

## Objetivo

Permitir que el **receptor** solicite una grabación de audio de duración acotada (ej. 15 s / 30 s / 60 s) y que el **collector** la grabe en baja calidad, la suba a **Supabase Storage** (bucket privado `audios`) y la exponga en el receptor mediante `signed_url`.

## Restricciones reales (Android 14 / HyperOS)

- Requiere permiso en runtime `RECORD_AUDIO` y `<uses-permission android:name="android.permission.FOREGROUND_SERVICE_MICROPHONE" />` (se concede una vez).
- **Límite duro de Android 14 (`targetSdk = 34`):** un Foreground Service con tipo `microphone` **no** puede arrancarse desde background ni desde `BOOT_COMPLETED` (`ForegroundServiceStartNotAllowedException`). Solo puede grabar si:
  - la app está en foreground, o
  - ya existe un FGS activo elegible con el permiso concedido y el usuario/SO no lo bloquea.
- Android 12+ muestra siempre el **indicador verde de micrófono** mientras esté grabando (no se puede ocultar).
- Otra app en llamada o usando el micrófono puede hacer fallar `MediaRecorder`: manejar error limpio sin reintentos en loop y liberar siempre en `finally`.

## Flujo de disparo remoto

Sin Firebase/FCM, se usa **polling liviano** desde el collector (que ya tiene conexión periódica):

1. **Receptor** envía `POST /api/devices/{id}/commands` con `{ type: "record_audio", duration_sec: 30 }`.
2. Backend guarda el comando en `public.commands` con `status = 'pending'`.
3. **Collector** consulta `GET /api/devices/{id}/commands/pending` en su ciclo de sync (o un poll corto cuando la pantalla/servicio esté activo).
4. Si recibe `record_audio`:
   - Marca `status = 'running'` (`PATCH /api/commands/{cmdId}`).
   - Graba audio con `MediaRecorder` (`AAC` / `.m4a`, mono, `16 kHz`, `24–32 kbps`, ~100–240 KB por minuto).
   - Sube el archivo con `POST /api/audios` (raw bytes + headers `X-Device-Id`, `X-Audio-Id`, `X-Audio-Ts`, `X-Audio-Duration-Sec`, `X-Command-Id`).
   - Marca `status = 'done'` (o `'failed'` con `error`).
5. **Receptor** consulta `GET /api/devices/{id}/audios` y reproduce desde `signed_url` temporal (1 h) con `MediaPlayer`.

## Plan por capas

### 1. Supabase (`back/sql/schema.sql`)
- Tabla `public.commands`:
  - `id bigint generated always as identity primary key`
  - `device_id text not null`
  - `type text not null` (`record_audio`)
  - `params jsonb not null default '{}'::jsonb` (`duration_sec`)
  - `status text not null default 'pending'` (`pending` | `running` | `done` | `failed`)
  - `error text`, `created_at bigint not null`, `updated_at bigint not null`
- Tabla `public.audios`:
  - `device_id text not null`, `id bigint not null` (PK `(device_id, id)`)
  - `command_id bigint`, `ts bigint`, `duration_sec int`, `storage_path text not null`, `mime_type text not null default 'audio/mp4'`, `size_bytes int`, `received_at bigint not null`
- Bucket privado `audios` en Supabase Storage + RLS solo `service_role`.

### 2. Backend (`back/`)
- `back/src/db.js`:
  - `createCommand`, `pendingCommands`, `updateCommandStatus`
  - `insertAudio` (Storage + upsert en `public.audios`)
  - `deviceAudios` (con `createSignedUrls`, 1 h)
  - Contador `audios` en `listDevices`.
- `back/src/app.js` + `back/vercel.json`:
  - `POST /api/devices/:id/commands`
  - `GET /api/devices/:id/commands/pending`
  - `PATCH /api/commands/:cmdId`
  - `POST /api/audios` (límite 2 MB)
  - `GET /api/devices/:id/audios?limit=N`

### 3. Collector (`app/src/collector/`)
- `AndroidManifest.xml`: `RECORD_AUDIO`, `FOREGROUND_SERVICE_MICROPHONE`, servicio `AudioCaptureService` (`foregroundServiceType="microphone"`).
- `DbHelper.kt` (`DB_VERSION = 4 → 5`): tabla `audio_logs` (`id`, `command_id`, `ts`, `duration_sec`, `file_path`, `size_bytes`, `synced_at`).
- `AudioRecorder.kt`: wrapper de `MediaRecorder` con timeout duro y liberación garantizada en `finally`.
- `AudioCaptureService.kt`: FGS `microphone` para ejecutar `record_audio`, guardar `.m4a` y disparar `SyncManager`.
- `SyncManager.kt`: poll de comandos pendientes + subida de `audio_logs` pendientes.

### 4. Receptor (`app/src/receiver/`)
- `RemoteApi.kt`: `requestAudioRecord(deviceId, durationSec)`, `loadAudios(deviceId)`.
- `DeviceDetailActivity.kt`: contador de audios + botón `Grabar audio` (selector 15 s / 30 s / 60 s) + botón `Ver audios`.
- `RemoteAudiosActivity.kt`: lista con fecha, duración, peso y botón play/pause usando `MediaPlayer` sobre `signed_url`.

## Riesgos y decisiones

- **Latencia:** con polling en sync (ej. 1–10 min) la grabación no es instantánea; si se requiere respuesta rápida hay que agregar FCM o bajar el poll cuando la app está abierta.
- **Privacidad/SO:** el indicador verde de micrófono siempre es visible en Android 12+.
- **Fallback:** si el comando falla por background restriction en Android 14, reportar `status = 'failed'` con `error = 'background_restricted'` para que el receptor sepa por qué.
