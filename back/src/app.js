import { createHash, timingSafeEqual } from "node:crypto";

const MAX_BODY = 4 * 1024 * 1024;
const MAX_PHOTO_BODY = 2 * 1024 * 1024;
const DEFAULT_LOCATION_LIMIT = 5000;
const DEFAULT_NOTIFICATION_LIMIT = 2000;
const DEFAULT_PHOTO_LIMIT = 100;
const MAX_LIMIT = 10000;
const MAX_PHOTO_LIMIT = 500;

function httpError(status, message) {
  return Object.assign(new Error(message), { status });
}

function isPlainObject(value) {
  return value !== null && typeof value === "object" && !Array.isArray(value);
}

function asInt(value) {
  if (value === null || value === undefined || typeof value === "boolean") return null;
  if (typeof value === "number") {
    return Number.isFinite(value) ? Math.trunc(value) : null;
  }
  if (typeof value === "string") {
    const trimmed = value.trim();
    if (!/^[+-]?\d+$/.test(trimmed)) return null;
    const parsed = Number(trimmed);
    return Number.isSafeInteger(parsed) ? parsed : null;
  }
  return null;
}

function asFloat(value) {
  if (value === null || value === undefined || typeof value === "boolean") return null;
  if (typeof value === "number") {
    return Number.isFinite(value) ? value : null;
  }
  if (typeof value === "string") {
    const trimmed = value.trim();
    if (trimmed === "") return null;
    const parsed = Number(trimmed);
    return Number.isFinite(parsed) ? parsed : null;
  }
  return null;
}

function asText(value) {
  if (value === null || value === undefined) return null;
  if (typeof value === "object") return JSON.stringify(value);
  return String(value);
}

function parseIngest(body) {
  if (!isPlainObject(body)) {
    throw httpError(400, "El cuerpo debe ser un objeto JSON");
  }
  if (typeof body.device_id !== "string" || !body.device_id.trim()) {
    throw httpError(400, "Falta device_id");
  }
  const deviceId = body.device_id.trim().slice(0, 128);

  let deviceName = asText(body.device_name);
  if (deviceName !== null) {
    deviceName = deviceName.trim().slice(0, 80) || null;
  }
  const batchId = asText(body.batch_id) ?? "";

  const rawLocations = body.locations || [];
  const rawNotifications = body.notifications || [];
  if (!Array.isArray(rawLocations) || !Array.isArray(rawNotifications)) {
    throw httpError(400, "locations y notifications deben ser listas");
  }

  const receivedAt = Date.now();
  const locations = [];
  for (const item of rawLocations) {
    if (!isPlainObject(item)) continue;
    const id = asInt(item.id);
    if (id === null) continue;
    locations.push({
      device_id: deviceId,
      id,
      ts: asInt(item.ts),
      lat: asFloat(item.lat),
      lon: asFloat(item.lon),
      accuracy: asFloat(item.accuracy),
      altitude: asFloat(item.altitude),
      speed: asFloat(item.speed),
      provider: asText(item.provider),
      received_at: receivedAt,
      payload: item,
    });
  }

  const notifications = [];
  for (const item of rawNotifications) {
    if (!isPlainObject(item)) continue;
    const id = asInt(item.id);
    if (id === null) continue;
    notifications.push({
      device_id: deviceId,
      id,
      key: asText(item.key),
      package_name: asText(item.package),
      app_label: asText(item.app_label),
      title: asText(item.title),
      text: asText(item.text),
      big_text: asText(item.big_text),
      text_lines: asText(item.text_lines),
      sub_text: asText(item.sub_text),
      category: asText(item.category),
      post_time: asInt(item.post_time),
      logged_at: asInt(item.logged_at),
      ongoing: Boolean(item.ongoing),
      received_at: receivedAt,
      payload: item,
    });
  }

  return {
    device_id: deviceId,
    device_name: deviceName,
    batch_id: batchId,
    received_at: receivedAt,
    receivedLocations: rawLocations.length,
    receivedNotifications: rawNotifications.length,
    locations,
    notifications,
  };
}

function parseLimit(raw, fallback) {
  if (raw === null || raw === undefined) return fallback;
  const text = String(raw).trim();
  if (!/^[+-]?\d+$/.test(text)) return null;
  const value = Number(text);
  if (!Number.isSafeInteger(value) || value < 1 || value > MAX_LIMIT) return null;
  return value;
}

function checkAuth(headers, expected) {
  if (!expected) return { ok: false, reason: "api_key_env_missing" };
  const header = headers?.authorization ?? headers?.Authorization;
  if (header === undefined || header === null || String(header).trim() === "") {
    return { ok: false, reason: "authorization_header_missing" };
  }
  const value = String(header).trim();
  if (!value.startsWith("Bearer ")) {
    return { ok: false, reason: "not_bearer_scheme" };
  }
  const provided = value.slice("Bearer ".length).trim();
  const a = createHash("sha256").update(provided, "utf8").digest();
  const b = createHash("sha256").update(expected, "utf8").digest();
  return timingSafeEqual(a, b)
    ? { ok: true, reason: null }
    : { ok: false, reason: "key_mismatch" };
}

function safePath(rawUrl) {
  try {
    return new URL(rawUrl || "/", "http://localhost").pathname;
  } catch {
    return "(unparseable)";
  }
}

function decodeSegment(segment) {
  try {
    return decodeURIComponent(segment);
  } catch {
    return segment;
  }
}

function sendJson(res, status, payload) {
  const data = Buffer.from(JSON.stringify(payload), "utf8");
  res.statusCode = status;
  res.setHeader("Content-Type", "application/json; charset=utf-8");
  res.setHeader("Content-Length", String(data.length));
  res.setHeader("Cache-Control", "no-store");
  res.end(data);
}

function parseJsonBytes(buffer) {
  if (buffer.length === 0) throw httpError(400, "invalid_body_size");
  if (buffer.length > MAX_BODY) throw httpError(413, "invalid_body_size");
  try {
    return JSON.parse(buffer.toString("utf8"));
  } catch {
    throw httpError(400, "invalid_json");
  }
}

function readStream(req, maxBytes = MAX_BODY) {
  return new Promise((resolve, reject) => {
    const chunks = [];
    let total = 0;
    let failed = false;
    req.on("data", (chunk) => {
      if (failed) return;
      const buffer = Buffer.from(chunk);
      total += buffer.length;
      if (total > maxBytes) {
        failed = true;
        reject(httpError(413, "invalid_body_size"));
        req.destroy?.();
        return;
      }
      chunks.push(buffer);
    });
    req.on("end", () => {
      if (!failed) resolve(Buffer.concat(chunks));
    });
    req.on("error", (error) => {
      if (!failed) reject(error);
    });
  });
}

async function readBinaryBody(req, maxBytes) {
  const headers = req.headers ?? {};
  const rawLength = headers["content-length"] ?? headers["Content-Length"];
  if (rawLength !== undefined && rawLength !== null && rawLength !== "") {
    const text = String(rawLength).trim();
    if (!/^\d+$/.test(text)) throw httpError(400, "invalid_content_length");
    const declared = Number(text);
    if (declared > maxBytes) throw httpError(413, "invalid_body_size");
    if (declared <= 0) throw httpError(400, "invalid_body_size");
  }
  if (Buffer.isBuffer(req.body) || req.body instanceof Uint8Array) {
    const buf = Buffer.from(req.body);
    if (buf.length === 0 || buf.length > maxBytes) throw httpError(buf.length === 0 ? 400 : 413, "invalid_body_size");
    return buf;
  }
  const bytes = await readStream(req, maxBytes);
  if (bytes.length === 0) throw httpError(400, "invalid_body_size");
  return bytes;
}

async function readJsonBody(req) {
  const headers = req.headers ?? {};
  const rawLength = headers["content-length"] ?? headers["Content-Length"];
  if (rawLength !== undefined && rawLength !== null && rawLength !== "") {
    const text = String(rawLength).trim();
    if (!/^\d+$/.test(text)) throw httpError(400, "invalid_content_length");
    const declared = Number(text);
    if (declared > MAX_BODY) throw httpError(413, "invalid_body_size");
    if (declared <= 0) throw httpError(400, "invalid_body_size");
  }

  let body;
  try {
    body = req.body;
  } catch {
    throw httpError(400, "invalid_json");
  }

  if (body !== undefined) {
    if (Buffer.isBuffer(body) || body instanceof Uint8Array) {
      return parseJsonBytes(Buffer.from(body));
    }
    if (typeof body === "string") {
      return parseJsonBytes(Buffer.from(body, "utf8"));
    }
    return body;
  }

  const bytes = await readStream(req, MAX_BODY);
  if (bytes.length === 0) throw httpError(400, "invalid_body_size");
  return parseJsonBytes(bytes);
}

export function createApp({ db, token, now = () => Date.now() }) {
  const expectedToken = typeof token === "string" ? token.trim() : "";

  return async function handler(req, res) {
    try {
      await route(req, res);
    } catch (error) {
      if (res.writableEnded) return;
      const status = error?.status;
      if (status && status < 500) {
        sendJson(res, status, { ok: false, error: error.message });
        return;
      }
      console.error(
        "handler error:",
        JSON.stringify({
          method: req.method ?? null,
          path: safePath(req.url),
          operation: error?.operation ?? null,
          message: error?.message ?? String(error),
          code: error?.code ?? null,
          details: error?.details ?? null,
          hint: error?.hint ?? null,
        })
      );
      if (!error?.operation) {
        console.error(error?.stack ?? error);
      }
      sendJson(res, 500, { ok: false, error: "internal_error" });
    }
  };

  async function route(req, res) {
    const method = String(req.method || "GET").toUpperCase();
    const url = new URL(req.url || "/", "http://localhost");
    const path = url.pathname;
    console.log("request:", JSON.stringify({ method, path }));

    if (method === "GET" && (path === "/health" || path === "/api/health")) {
      sendJson(res, 200, { ok: true, service: "tracker-back", time: now() });
      return;
    }

    const auth = checkAuth(req.headers, expectedToken);
    if (!auth.ok) {
      console.log("auth rejected:", JSON.stringify({ reason: auth.reason }));
      sendJson(res, 401, { ok: false, error: "unauthorized" });
      return;
    }

    const validResources = new Set(["locations", "notifications", "photos", "config"]);
    const rewrittenId = url.searchParams.get("__device_id");
    const rewrittenResource = url.searchParams.get("__resource");
    const hasRewriteTarget =
      Boolean(rewrittenId) && validResources.has(rewrittenResource);
    const parts = path.split("/").filter(Boolean).map(decodeSegment);
    const isPathTarget =
      parts.length === 4 &&
      parts[0] === "api" &&
      parts[1] === "devices" &&
      validResources.has(parts[3]);

    if (method === "GET") {
      if (!hasRewriteTarget && path === "/api/devices") {
        const devices = await db.listDevices();
        sendJson(res, 200, { ok: true, devices });
        return;
      }

      if (hasRewriteTarget || isPathTarget) {
        const deviceId = hasRewriteTarget ? decodeSegment(rewrittenId) : parts[2];
        const resource = hasRewriteTarget ? rewrittenResource : parts[3];
        if (resource === "config") {
          const config = await db.getDeviceConfig(deviceId);
          if (config === null) {
            sendJson(res, 404, { ok: false, error: "device_not_found" });
            return;
          }
          sendJson(res, 200, { ok: true, device_id: deviceId, config });
          return;
        }
        const defaultLimit =
          resource === "locations"
            ? DEFAULT_LOCATION_LIMIT
            : resource === "notifications"
              ? DEFAULT_NOTIFICATION_LIMIT
              : DEFAULT_PHOTO_LIMIT;
        const maxLimit = resource === "photos" ? MAX_PHOTO_LIMIT : MAX_LIMIT;
        const limit = parseLimit(url.searchParams.get("limit"), defaultLimit);
        if (limit === null || limit > maxLimit) {
          sendJson(res, 400, { ok: false, error: "invalid_limit" });
          return;
        }
        if (!(await db.deviceExists(deviceId))) {
          sendJson(res, 404, { ok: false, error: "device_not_found" });
          return;
        }
        if (resource === "locations") {
          const locations = await db.deviceLocations(deviceId, limit);
          sendJson(res, 200, {
            ok: true,
            device_id: deviceId,
            count: locations.length,
            locations,
          });
        } else if (resource === "notifications") {
          const notifications = await db.deviceNotifications(deviceId, limit);
          sendJson(res, 200, {
            ok: true,
            device_id: deviceId,
            count: notifications.length,
            notifications,
          });
        } else {
          const photos = await db.devicePhotos(deviceId, limit);
          sendJson(res, 200, {
            ok: true,
            device_id: deviceId,
            count: photos.length,
            photos,
          });
        }
        return;
      }

      sendJson(res, 404, { ok: false, error: "not_found" });
      return;
    }

    if (method === "PUT" || method === "PATCH") {
      if (hasRewriteTarget || isPathTarget) {
        const deviceId = hasRewriteTarget ? decodeSegment(rewrittenId) : parts[2];
        const resource = hasRewriteTarget ? rewrittenResource : parts[3];
        if (resource === "config") {
          const body = await readJsonBody(req);
          if (!isPlainObject(body)) throw httpError(400, "invalid_config_body");
          const patch = {};
          for (const field of [
            "capture_interval_minutes",
            "sync_interval_minutes",
            "photo_interval_minutes",
          ]) {
            if (Object.prototype.hasOwnProperty.call(body, field)) {
              const raw = body[field];
              if (raw === null) {
                patch[field] = null;
              } else {
                const value = asInt(raw);
                if (value === null || value < 1 || value > 1440) {
                  throw httpError(400, `invalid_${field}`);
                }
                patch[field] = value;
              }
            }
          }
          if (Object.prototype.hasOwnProperty.call(body, "photos_enabled")) {
            const raw = body.photos_enabled;
            patch.photos_enabled = raw === null ? null : Boolean(raw);
          }
          if (Object.prototype.hasOwnProperty.call(body, "photo_camera")) {
            const raw = body.photo_camera;
            if (raw === null) {
              patch.photo_camera = null;
            } else if (raw === "both" || raw === "back" || raw === "front") {
              patch.photo_camera = raw;
            } else {
              throw httpError(400, "invalid_photo_camera");
            }
          }
          const updated = await db.updateDeviceConfig(deviceId, patch, now());
          if (updated === null) {
            sendJson(res, 404, { ok: false, error: "device_not_found" });
            return;
          }
          sendJson(res, 200, { ok: true, device_id: deviceId, config: updated });
          return;
        }
      }
      sendJson(res, 404, { ok: false, error: "not_found" });
      return;
    }

    if (method === "POST") {
      if (path === "/api/photos") {
        const h = (name) => req.headers?.[name] ?? req.headers?.[name.toLowerCase()];
        const rawDeviceId = asText(h("x-device-id"))?.trim() ?? "";
        if (!rawDeviceId) {
          throw httpError(400, "Falta X-Device-Id");
        }
        const photoId = asInt(h("x-photo-id"));
        if (photoId === null || photoId <= 0) {
          throw httpError(400, "X-Photo-Id invalido");
        }
        const contentType = String(h("content-type") || "image/jpeg").split(";")[0].trim().toLowerCase();
        if (contentType !== "image/jpeg" && contentType !== "application/octet-stream") {
          throw httpError(415, "Content-Type debe ser image/jpeg");
        }
        const bytes = await readBinaryBody(req, MAX_PHOTO_BODY);
        const receivedAt = now();
        const deviceId = rawDeviceId.slice(0, 128);
        const deviceName = asText(h("x-device-name"))?.trim().slice(0, 80) || null;
        const ts = asInt(h("x-photo-ts")) ?? receivedAt;
        const cameraRaw = asText(h("x-photo-camera"))?.trim().toLowerCase();
        const camera = cameraRaw === "front" ? "front" : "back";
        const width = asInt(h("x-photo-width"));
        const height = asInt(h("x-photo-height"));
        const result = await db.insertPhoto({
          device_id: deviceId,
          device_name: deviceName,
          id: photoId,
          ts,
          camera,
          mime_type: "image/jpeg",
          width,
          height,
          bytes,
          received_at: receivedAt,
        });
        sendJson(res, 200, {
          ok: true,
          device_id: deviceId,
          id: photoId,
          inserted: result.inserted,
          size_bytes: bytes.length,
        });
        return;
      }

      if (path !== "/api/ingest") {
        sendJson(res, 404, { ok: false, error: "not_found" });
        return;
      }
      const body = await readJsonBody(req);
      const payload = parseIngest(body);
      const result = await db.ingest(payload);
      const received = {
        locations: payload.receivedLocations,
        notifications: payload.receivedNotifications,
      };
      const inserted = {
        locations: result.locationsInserted,
        notifications: result.notificationsInserted,
      };
      sendJson(res, 200, {
        ok: true,
        batch_id: payload.batch_id,
        device: {
          device_id: payload.device_id,
          display_name: payload.device_name || payload.device_id,
        },
        received,
        inserted,
        duplicates: {
          locations: received.locations - inserted.locations,
          notifications: received.notifications - inserted.notifications,
        },
        config: result.config ?? null,
      });
      return;
    }

    sendJson(res, 404, { ok: false, error: "not_found" });
  }
}
