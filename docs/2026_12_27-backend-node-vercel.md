# Backend Node para Vercel

Fecha: 2026-12-27
Estado: pendiente de ejecución

## Objetivo

Crear un backend simple en Node.js para desplegar en Vercel, con un único usuario mediante token fijo, compatible con el contrato actual que consumen el collector y el receptor. Sin capturas de pantalla por ahora.

## Supuestos

- Proyecto nuevo en `vercel-api/`; no reemplaza ni modifica `mock-server/`.
- Un solo usuario: token fijo `API_TOKEN` en variables de entorno; sin login ni registro. Todas las rutas salvo `/health` exigen `Authorization: Bearer <token>`.
- Persistencia en Neon Postgres (integrado con Vercel). Vercel no permite SQLite persistente en el filesystem serverless.
- Base nueva, sin migrar los datos actuales de `mock-server/data.db`.
- Node.js ESM, sin framework ni build step: una función Vercel catch-all y lógica separada en `src/`.
- La app Android no se modifica: solo se cambia URL y token en Configuración.

## Estructura

```text
vercel-api/
  api/index.js          # entrada única de Vercel
  src/app.js            # router y handlers HTTP
  src/db.js             # conexión Neon, schema e inserciones
  scripts/init-db.mjs   # creación manual de tablas
  scripts/smoke.mjs     # prueba end-to-end contra URL y token
  .env.example
  .gitignore
  package.json
  vercel.json
  README.md
```

Dependencia única: `@neondatabase/serverless`.
Variables: `DATABASE_URL` y `API_TOKEN`.

## API

Mismo contrato que consume la Android:

- `POST /api/ingest`
- `GET /api/devices`
- `GET /api/devices/{id}/locations?limit=N`
- `GET /api/devices/{id}/notifications?limit=N`
- `GET /stats`
- `GET /health` (público)

## Implementación

- Esquema Postgres: `devices`, `locations`, `notifications`, `batches`; deduplicación por `(device_id, id)` y contadores de dispositivos.
- Ingesta en bloque con una sola consulta por tabla (`ON CONFLICT DO NOTHING`) para lotes de hasta 200 ubicaciones y 200 notificaciones dentro del tiempo de una función Vercel.
- Auth con comparación timing-safe, límites y respuestas de error equivalentes al backend Python.
- Límite de body alineado al máximo práctico de Vercel (~4 MB).
- Schema creado con `npm run db:init` y verificación perezosa en la primera request.

## Verificación y deploy

1. `node --check` y `npm install`.
2. Prueba local con `vercel dev` + Neon si están las variables; si no, sigue disponible el mock Python.
3. `npm run smoke` contra la URL desplegada: health, 401 sin token, ingest, deduplicación, listados y stats.
4. En Vercel: importar repo con Root Directory `vercel-api`, conectar Neon y cargar `DATABASE_URL` y `API_TOKEN`.
5. En el collector y el receptor, configurar la URL `https://...vercel.app` y el mismo token.

## Pendiente / próximos pasos

- Confirmar Neon Postgres + token fijo con base nueva.
- Implementar el proyecto cuando se retome.
