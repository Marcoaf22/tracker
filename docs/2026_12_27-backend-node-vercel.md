# Backend Node para Vercel

Fecha: 2026-12-27
Actualizado: 2026-12-28
Estado: implementado en `back/` (incluye fotos y config remota)

## Objetivo

Backend simple en Node.js para desplegar en Vercel, con una key fija (sin login ni usuarios), compatible con el contrato que consumen el collector y el receptor. Persistencia en Supabase (Postgres).

## Supuestos

- Proyecto en `back/`; no reemplaza ni modifica `mock-server/`.
- Un solo usuario: key fija `API_KEY` en variables de entorno; todas las rutas salvo `/api/health` exigen `Authorization: Bearer <API_KEY>`.
- Base nueva en Supabase; no se migran los datos de `mock-server/data.db`.
- Node.js ESM, sin framework ni build step; una función Vercel catch-all (`api/[...path].js`) y lógica en `src/`.
- La app Android no se modifica: solo se cambia URL y token en Configuración. *(Superado luego: se agregaron subida de fotos y config remota en collector/receptor.)*

## Estructura

```text
back/
  api/ingest.js                     # POST /api/ingest
  api/photos.js                     # POST /api/photos
  api/health.js                     # GET /api/health
  api/devices/index.js              # GET /api/devices, .../:id/photos, .../:id/config (rewrites)
  api/devices/[id]/locations.js     # GET /api/devices/:id/locations
  api/devices/[id]/notifications.js # GET /api/devices/:id/notifications
  vercel.json                       # rewrites de photos y config a devices/index.js
  src/vercel.js                     # handler compartido (lazy init)
  src/app.js                        # router, validación, auth y respuestas HTTP
  src/db.js                         # cliente Supabase (service role) y queries
  sql/schema.sql                    # tablas, índices, RLS y notify pgrst
  scripts/dev.mjs                   # servidor local con node:http
  .env.example
  .gitignore
  package.json
  README.md
```

Nota: el catch-all `api/[...path].js` no matcheaba rutas de varios segmentos en Vercel; por eso se usan archivos de ruta explícitos con `[id]`.

Dependencia única: `@supabase/supabase-js`.
Variables: `SUPABASE_URL`, `SUPABASE_SERVICE_ROLE_KEY`, `API_KEY`.

## API

- `POST /api/ingest` (guardar lote; dedup por `(device_id, id)`, crea device aunque el lote venga vacío; devuelve `config` remota si existe)
- `POST /api/photos` (JPEG crudo; sube a Storage bucket `photos` y upsert en `public.photos`)
- `GET /api/devices` (contadores y último punto; no incluye config)
- `GET /api/devices/{id}/locations?limit=N` (default 5000)
- `GET /api/devices/{id}/notifications?limit=N` (default 2000)
- `GET /api/devices/{id}/photos?limit=N` (default 100, máx 500; `signed_url` 1 h)
- `GET /api/devices/{id}/config` / `PUT /api/devices/{id}/config` (config remota; `PUT` valida rangos `1..1440`, cámara `both|back|front`, `null` limpia override y bumpea `config_updated_at`)
- `GET /api/health` (público)

Se quitó `/stats` (ninguna app lo usa) y la tabla `batches`. Quedan `devices` (con columnas de config remota), `locations`, `notifications` y `photos`; bucket privado `photos` en Storage. `GET /api/devices` consulta las tablas base (contadores + último punto por device); no usa vistas. `listDevices` no devuelve config: el receptor la consulta con `GET /api/devices/{id}/config`.

## Implementación

- Se agregaron logs de diagnóstico: `request`, `auth rejected`, `supabase config` (host, tipo/rol/largo de key, issues) y `handler error` (operación, code, details, hint).
- Upsert de device con `ignoreDuplicates` para no pisar `created_at`; update de `last_seen_at` y `display_name`.
- Inserción en bloque con `upsert(..., { ignoreDuplicates: true }).select('id')`; insertados = filas devueltas, duplicados = recibidos - insertados.
- Sin transacción entre llamadas REST; los reintentos son idempotentes por PK compuesta.
- Auth con SHA-256 + `timingSafeEqual`; límite de body 4 MB; mismos códigos/errores que el mock Python.
- RLS activado sin policies públicas; solo service role accede.

## Deploy

1. Supabase: ejecutar `back/sql/schema.sql` en el SQL Editor.
2. Generar key: `node -e "console.log(require('crypto').randomBytes(24).toString('hex'))"`.
3. Vercel: importar repo, Root Directory `back`, cargar `SUPABASE_URL`, `SUPABASE_SERVICE_ROLE_KEY`, `API_KEY`.
4. En collector y receptor: URL `https://...vercel.app` y la misma key.

## Verificación

- `node --check` OK en todos los archivos.
- Handler probado con DB en memoria (health, 401, ingest, duplicados, device vacío, listados, límites, 404, JSON inválido): OK.
- No se pudo probar contra Supabase real desde este entorno (sin `npm` ni credenciales); falta deploy real y `curl` del README.
- 2026-12-28: backend desplegado en Vercel probado desde el dispositivo con `GET/PUT /api/devices/:id/config` y `POST /api/photos` (fotos subidas y listadas con `signed_url`); el collector recibió `config_updated_at` en respuestas de ingest.
