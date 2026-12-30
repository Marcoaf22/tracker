# Receptor: filtros por fecha y paginación "Cargar más"

El receptor pagina todas las listas con fecha en vez de pedir de una hasta 10000 filas, y permite filtrar por día, ayer, últimos 7 días o rango de fechas. Contactos no cambia.

## Contrato del backend

- Recursos con fecha: `locations`, `notifications`, `photos`, `usage`, `calls`, `context`. Orden descendente por fecha (`ts`, notificaciones por `post_time`) e `id`.
- Parámetros opcionales: `limit`, `from` (inclusive, epoch ms), `to` (exclusivo), `before_ts`+`before_id` o `before_null=1`+`before_id` (cursor keyset para la página siguiente).
- La respuesta incluye `has_more`; `count` es la cantidad de filas de la página.
- Errores `400`: `invalid_limit`, `invalid_from`, `invalid_to`, `invalid_range`, `invalid_cursor`.
- `has_more` se calcula pidiendo `limit + 1` filas. El cursor evita duplicados/saltos si entran filas nuevas mientras se paga.
- Filas con `ts` null quedan al final; el cursor usa `before_null` para continuar ahí.

## Android

- `RemoteApi.kt`: `RemoteQuery` (`from`, `to`, cursor, `limit = 200`), `RemotePage` (`items`, `hasMore`, `nextCursor`) y loaders devuelven páginas.
- `RemoteDateFilterBar.kt` (compartido con layout `view_date_range_filter.xml`): presets Todo / Hoy / Ayer / 7 días / Rango / Limpiar; semántica igual a `FilterBar` del collector.
- `RemoteLoadMoreFooter.kt` y `view_load_more_footer.xml`: estados listo / cargando / reintentar.
- `RemoteListPager.kt`: pager genérico con generación para descartar respuestas viejas al cambiar filtro, carga inicial y `loadMore()`.
- Pantallas actualizadas: ubicaciones, notificaciones, fotos, uso, llamadas, estado y mapa (modo lista). Al tocar una ubicación se pasa el registro completo al mapa, que lo dibuja sin request. `DeviceDetail` pide `context?limit=1`.
- `RemoteMapActivity` usa `activity_remote_map.xml` del flavor receiver con la barra de filtro y el footer.
- Ubicaciones remotas ahora se muestran más nuevas primero.

## Compatibilidad

- Backend nuevo + receptor viejo: responde igual (las listas grandes llegan descendentes; el receptor viejo reordena donde aplica).
- Receptor nuevo + backend viejo: el backend ignora cursor/from/to; "Cargar más" duplicaría filas. Desplegar `back/` en Vercel antes de instalar el receptor nuevo.
- `mock-server/server.py` implementa paginación/filtros para locations y notifications; `mock-server/test_server.py` cubre cursor, desempates, nulls, from/to y errores.

## Verificación

- `./gradlew.bat :app:assembleCollectorDebug :app:assembleReceiverDebug`.
- `python mock-server/test_server.py`.
- `node --check back/src/app.js` y `node --check back/src/db.js`.
- Pendiente en dispositivo: QA visual con mock/backend de filtros, carga de páginas, error con reintento y mapa desde detalle (lista) y desde ubicación (punto único).
