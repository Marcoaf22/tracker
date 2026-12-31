# Backend Tracker (Vercel + Supabase)

API mínima para el collector y el receptor: guarda lotes de ubicaciones/notificaciones/fotos, administra config remota y los devuelve con una key fija. Sin login ni usuarios.

## Endpoints

Auth: `Authorization: Bearer <API_KEY>` en todas las rutas salvo `/api/health`.

- `POST /api/ingest` — guarda un lote (`device_id`, `device_name`, `batch_id`, `locations[]`, `notifications[]`, `usage[]`, `context[]`, `calls[]`, `contacts[]`, `contacts_snapshot_id`). Deduplica por `(device_id, id)` y por llaves naturales (`usage`: `ts,type,package`; `contacts`: `device_id,phone` reemplazando el snapshot anterior). La IP pública de `context[]` se completa en el servidor. Devuelve `config` remota del dispositivo si existe y contadores `received`/`inserted`/`duplicates`.
- `POST /api/photos` — sube JPEG crudo (`Content-Type: image/jpeg`; metadatos en headers `X-Device-Id`, `X-Photo-Id`, `X-Photo-Ts`, `X-Photo-Camera`, `X-Photo-Width`, `X-Photo-Height`) a Storage y registra en `public.photos`.
- `GET /api/devices` — dispositivos con contadores y último punto (sin config).
- `GET /api/devices/{id}/locations?limit=N` — ubicaciones (default 5000, máx 10000).
- `GET /api/devices/{id}/notifications?limit=N` — notificaciones (default 2000, máx 10000).
- `GET /api/devices/{id}/photos?limit=N` — fotos con `signed_url` temporal (default 100, máx 500).
- `GET /api/devices/{id}/usage?limit=N` — eventos de uso (default 5000, máx 10000).
- `GET /api/devices/{id}/calls?limit=N` — historial de llamadas (default 2000, máx 10000, más nuevas primero).
- `GET /api/devices/{id}/contacts?limit=N` — contactos del último snapshot (default 10000, máx 10000, alfabético).
- `GET /api/devices/{id}/context?limit=N` — estado del dispositivo (batería, carga, red, SSID/BSSID, IP pública; default 500, máx 2000, más nuevos primero).

Todos los recursos con fecha (`locations`, `notifications`, `photos`, `usage`, `calls`, `context`) devuelven más nuevos primero (`ts DESC, id DESC`; notificaciones por `post_time`) y aceptan:

- `from=<epoch_ms>` (inclusive) y `to=<epoch_ms>` (exclusivo) — filtro por fecha; `post_time` en notificaciones.
- `before_ts=<epoch_ms>&before_id=<id>` — cursor keyset para la página siguiente; si la última fila tiene `ts` null, `before_null=1&before_id=<id>`.
- `has_more` en la respuesta indica si hay más filas; `limit` sigue siendo el tamaño de página.

Parámetros inválidos devuelven `400` con `invalid_from`, `invalid_to`, `invalid_range`, `invalid_cursor` o `invalid_limit`. `contacts` no acepta filtros de fecha ni cursor.
- `GET /api/devices/{id}/config` — config remota vigente (`capture_interval_minutes`, `collection_interval_minutes`, `sync_interval_minutes`, `photo_interval_minutes`, `photo_camera`, `config_updated_at`).
- `PUT /api/devices/{id}/config` — actualiza campos de config (valores `null` desactivan el override); bumpea `config_updated_at`.
- `GET /api/health` — público.

## 1. Supabase

1. Crear un proyecto en Supabase.
2. SQL Editor → pegar y ejecutar `sql/schema.sql` (crea `devices` con columnas de config remota, `locations`, `notifications`, `photos`, `usage_events`, `device_context`, `call_logs`, `contacts`, crea el bucket privado `photos` de Storage, activa RLS sin acceso público y recarga el schema cache de PostgREST). Es idempotente: volver a correrlo aplica tablas/índices nuevos.
3. Copiar `SUPABASE_URL` (Project Settings → API) y `SUPABASE_SERVICE_ROLE_KEY` (o la secret key `sb_secret_...`).

## 2. Key de la API

```bash
node -e "console.log(require('crypto').randomBytes(24).toString('hex'))"
```

Esa key va como `API_KEY` en el servidor y como token en la configuración de las apps.

## 3. Local (opcional)

```bash
cd back
npm install
cp .env.example .env   # completar valores
npm run dev
```

Probar:

```bash
curl http://127.0.0.1:3000/api/health
curl -H "Authorization: Bearer $API_KEY" http://127.0.0.1:3000/api/devices
```

## 4. Deploy en Vercel

1. Importar el repo en Vercel.
2. Root Directory: `back`.
3. Framework Preset: Other. Sin build command.
4. Environment Variables: `SUPABASE_URL`, `SUPABASE_SERVICE_ROLE_KEY`, `API_KEY`.
5. Deploy. La URL queda `https://<proyecto>.vercel.app`.

## 5. Configurar las apps

En Configuración del collector y del receptor:

- URL: `https://<proyecto>.vercel.app`
- Token: la misma `API_KEY`

## Prueba rápida contra el deploy

```bash
URL=https://<proyecto>.vercel.app
KEY=<API_KEY>

curl $URL/api/health
curl -i $URL/api/devices                      # 401 sin token
curl -X POST $URL/api/ingest \
  -H "Authorization: Bearer $KEY" \
  -H "Content-Type: application/json" \
  -d '{"device_id":"test-device","device_name":"Test","batch_id":"b1","locations":[{"id":1,"ts":1766800000000,"lat":-34.6,"lon":-58.4,"accuracy":5,"provider":"gps"}],"notifications":[]}'
curl -H "Authorization: Bearer $KEY" $URL/api/devices
curl -H "Authorization: Bearer $KEY" "$URL/api/devices/test-device/locations?limit=10"
curl -H "Authorization: Bearer $KEY" $URL/api/devices/test-device/config
curl -X PUT $URL/api/devices/test-device/config \
  -H "Authorization: Bearer $KEY" -H "Content-Type: application/json" \
  -d '{"sync_interval_minutes":5,"photo_interval_minutes":5,"capture_interval_minutes":5,"collection_interval_minutes":5,"photo_camera":"both"}'
curl -H "Authorization: Bearer $KEY" -H "X-Device-Id: test-device" -H "X-Photo-Id: 1" \
  -H "X-Photo-Ts: 1766800000000" -H "X-Photo-Camera: back" -H "Content-Type: image/jpeg" \
  --data-binary @foto.jpg $URL/api/photos
curl -H "Authorization: Bearer $KEY" "$URL/api/devices/test-device/photos?limit=10"
curl -H "Authorization: Bearer $KEY" "$URL/api/devices/test-device/usage?limit=10"
curl -H "Authorization: Bearer $KEY" "$URL/api/devices/test-device/calls?limit=10"
curl -H "Authorization: Bearer $KEY" "$URL/api/devices/test-device/contacts?limit=10"
curl -H "Authorization: Bearer $KEY" "$URL/api/devices/test-device/context?limit=10"
```

Repetir el mismo `POST` debe devolver `inserted` en 0 y `duplicates` con los valores recibidos.
