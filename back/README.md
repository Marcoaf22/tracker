# Backend Tracker (Vercel + Supabase)

API mínima para el collector y el receptor: guarda lotes de ubicaciones/notificaciones y los devuelve con una key fija. Sin login ni usuarios.

## Endpoints

Auth: `Authorization: Bearer <API_KEY>` en todas las rutas salvo `/api/health`.

- `POST /api/ingest` — guarda un lote (`device_id`, `device_name`, `batch_id`, `locations[]`, `notifications[]`). Deduplica por `(device_id, id)`.
- `GET /api/devices` — dispositivos con contadores y último punto.
- `GET /api/devices/{id}/locations?limit=N` — ubicaciones (default 5000, máx 10000).
- `GET /api/devices/{id}/notifications?limit=N` — notificaciones (default 2000, máx 10000).
- `GET /api/health` — público.

## 1. Supabase

1. Crear un proyecto en Supabase.
2. SQL Editor → pegar y ejecutar `sql/schema.sql` (crea `devices`, `locations`, `notifications`, activa RLS sin acceso público y recarga el schema cache de PostgREST).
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
```

Repetir el mismo `POST` debe devolver `inserted` en 0 y `duplicates` con los valores recibidos.
