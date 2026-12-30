import { createHash, timingSafeEqual } from "node:crypto";

const MAX_BODY = 4 * 1024 * 1024;
const MAX_PHOTO_BODY = 2 * 1024 * 1024;
const DEFAULT_LOCATION_LIMIT = 5000;
const DEFAULT_NOTIFICATION_LIMIT = 2000;
const DEFAULT_PHOTO_LIMIT = 100;
const DEFAULT_USAGE_LIMIT = 5000;
const DEFAULT_CALL_LIMIT = 2000;
const DEFAULT_CONTEXT_LIMIT = 500;
const DEFAULT_CONTACTS_LIMIT = 10000;
const MAX_LIMIT = 10000;
const MAX_PHOTO_LIMIT = 500;
const MAX_CONTACTS = 10000;
const USAGE_TYPES = new Set([
  "activity_resumed",
  "activity_paused",
  "activity_stopped",
  "screen_on",
  "screen_off",
  "keyguard_shown",
  "keyguard_hidden",
]);
const CALL_TYPES = new Set([
  "incoming",
  "outgoing",
  "missed",
  "rejected",
  "blocked",
  "voicemail",
  "other",
]);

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

function parseIngest(body, clientIp = null) {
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
  const rawUsage = body.usage || [];
  const rawContext = body.context || [];
  const rawCalls = body.calls || [];
  const contactsProvided = body.contacts !== undefined && body.contacts !== null;
  const rawContacts = contactsProvided ? body.contacts : [];
  if (
    !Array.isArray(rawLocations) ||
    !Array.isArray(rawNotifications) ||
    !Array.isArray(rawUsage) ||
    !Array.isArray(rawContext) ||
    !Array.isArray(rawCalls) ||
    !Array.isArray(rawContacts)
  ) {
    throw httpError(400, "locations, notifications, usage, context, calls y contacts deben ser listas");
  }
  if (rawContacts.length > MAX_CONTACTS) {
    throw httpError(413, "too_many_contacts");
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

  const usage = [];
  for (const item of rawUsage) {
    if (!isPlainObject(item)) continue;
    const id = asInt(item.id);
    if (id === null) continue;
    const type = asText(item.type)?.trim().toLowerCase() ?? "";
    if (!USAGE_TYPES.has(type)) continue;
    usage.push({
      device_id: deviceId,
      id,
      ts: asInt(item.ts),
      type,
      package_name: asText(item.package),
      app_label: asText(item.app_label),
      class_name: asText(item.class_name),
      received_at: receivedAt,
      payload: item,
    });
  }

  const context = [];
  for (const item of rawContext) {
    if (!isPlainObject(item)) continue;
    const id = asInt(item.id);
    if (id === null) continue;
    context.push({
      device_id: deviceId,
      id,
      ts: asInt(item.ts),
      battery_pct: asInt(item.battery_pct),
      charging: Boolean(item.charging),
      transport: asText(item.transport),
      ssid: asText(item.ssid),
      bssid: asText(item.bssid),
      public_ip: clientIp,
      received_at: receivedAt,
      payload: item,
    });
  }

  const calls = [];
  for (const item of rawCalls) {
    if (!isPlainObject(item)) continue;
    const id = asInt(item.id);
    if (id === null) continue;
    const rawType = asText(item.type)?.trim().toLowerCase() ?? "";
    calls.push({
      device_id: deviceId,
      id,
      ts: asInt(item.ts),
      number: asText(item.number),
      cached_name: asText(item.cached_name),
      type: CALL_TYPES.has(rawType) ? rawType : "other",
      duration_s: asInt(item.duration_s),
      received_at: receivedAt,
      payload: item,
    });
  }

  const contactsSnapshotId =
    (asText(body.contacts_snapshot_id)?.trim() || batchId || `snap-${receivedAt}`).slice(0, 128);
  const contacts = [];
  const seenPhones = new Set();
  if (contactsProvided) {
    for (const item of rawContacts) {
      if (!isPlainObject(item)) continue;
      const phone = (asText(item.phone)?.trim() ?? "").slice(0, 64);
      if (!phone || seenPhones.has(phone)) continue;
      seenPhones.add(phone);
      const name = (asText(item.display_name)?.trim() ?? "").slice(0, 200);
      contacts.push({
        device_id: deviceId,
        phone,
        display_name: name || phone,
        snapshot_id: contactsSnapshotId,
        received_at: receivedAt,
      });
    }
  }

  return {
    device_id: deviceId,
    device_name: deviceName,
    batch_id: batchId,
    received_at: receivedAt,
    receivedLocations: rawLocations.length,
    receivedNotifications: rawNotifications.length,
    receivedUsage: rawUsage.length,
    receivedContext: rawContext.length,
    receivedCalls: rawCalls.length,
    receivedContacts: rawContacts.length,
    locations,
    notifications,
    usage,
    context,
    calls,
    contactsProvided,
    contactsSnapshotId,
    contacts,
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

function parseOptionalInt(raw) {
  if (raw === null || raw === undefined) return null;
  const text = String(raw).trim();
  if (!/^[+-]?\d+$/.test(text)) return null;
  const value = Number(text);
  return Number.isSafeInteger(value) ? value : null;
}

function parsePageOptions(searchParams) {
  const fromRaw = searchParams.get("from");
  const toRaw = searchParams.get("to");
  let from = null;
  let to = null;
  if (fromRaw !== null) {
    from = parseOptionalInt(fromRaw);
    if (from === null) return { error: "invalid_from" };
  }
  if (toRaw !== null) {
    to = parseOptionalInt(toRaw);
    if (to === null) return { error: "invalid_to" };
  }
  if (from !== null && to !== null && from >= to) return { error: "invalid_range" };

  const beforeTsRaw = searchParams.get("before_ts");
  const beforeIdRaw = searchParams.get("before_id");
  const beforeNullRaw = searchParams.get("before_null");
  if (beforeNullRaw !== null && beforeNullRaw !== "0" && beforeNullRaw !== "1") {
    return { error: "invalid_cursor" };
  }
  let cursor = null;
  if (beforeTsRaw !== null || beforeIdRaw !== null || beforeNullRaw !== null) {
    if (beforeNullRaw === "1") {
      if (beforeTsRaw !== null) return { error: "invalid_cursor" };
      const id = parseOptionalInt(beforeIdRaw);
      if (id === null) return { error: "invalid_cursor" };
      cursor = { nullTs: true, id };
    } else {
      if (beforeNullRaw === "0") return { error: "invalid_cursor" };
      const ts = parseOptionalInt(beforeTsRaw);
      const id = parseOptionalInt(beforeIdRaw);
      if (ts === null || id === null) return { error: "invalid_cursor" };
      cursor = { nullTs: false, ts, id };
    }
  }
  return { from, to, cursor };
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

function defaultResourceLimit(resource) {
  if (resource === "locations") return DEFAULT_LOCATION_LIMIT;
  if (resource === "notifications") return DEFAULT_NOTIFICATION_LIMIT;
  if (resource === "photos") return DEFAULT_PHOTO_LIMIT;
  if (resource === "usage") return DEFAULT_USAGE_LIMIT;
  if (resource === "calls") return DEFAULT_CALL_LIMIT;
  if (resource === "context") return DEFAULT_CONTEXT_LIMIT;
  if (resource === "contacts") return DEFAULT_CONTACTS_LIMIT;
  return DEFAULT_LOCATION_LIMIT;
}

function clientIpFromRequest(req) {
  const headers = req.headers ?? {};
  const forwarded = headers["x-forwarded-for"] ?? headers["X-Forwarded-For"];
  if (forwarded) {
    const first = String(forwarded).split(",")[0].trim();
    if (first) return first.slice(0, 64);
  }
  const realIp = headers["x-real-ip"] ?? headers["X-Real-Ip"];
  if (realIp && String(realIp).trim()) return String(realIp).trim().slice(0, 64);
  const socketIp = req.socket?.remoteAddress;
  return socketIp ? String(socketIp).slice(0, 64) : null;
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

    const validResources = new Set([
      "locations",
      "notifications",
      "photos",
      "config",
      "usage",
      "calls",
      "context",
      "contacts",
    ]);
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
        const defaultLimit = defaultResourceLimit(resource);
        const maxLimit = resource === "photos" ? MAX_PHOTO_LIMIT : MAX_LIMIT;
        const limit = parseLimit(url.searchParams.get("limit"), defaultLimit);
        if (limit === null || limit > maxLimit) {
          sendJson(res, 400, { ok: false, error: "invalid_limit" });
          return;
        }
        const pageOptions = { limit, from: null, to: null, cursor: null };
        if (resource !== "contacts") {
          const parsedPage = parsePageOptions(url.searchParams);
          if (parsedPage.error) {
            sendJson(res, 400, { ok: false, error: parsedPage.error });
            return;
          }
          pageOptions.from = parsedPage.from;
          pageOptions.to = parsedPage.to;
          pageOptions.cursor = parsedPage.cursor;
        }
        if (!(await db.deviceExists(deviceId))) {
          sendJson(res, 404, { ok: false, error: "device_not_found" });
          return;
        }
        if (resource === "locations") {
          const page = await db.deviceLocations(deviceId, pageOptions);
          sendJson(res, 200, {
            ok: true,
            device_id: deviceId,
            count: page.rows.length,
            has_more: page.hasMore,
            locations: page.rows,
          });
        } else if (resource === "notifications") {
          const page = await db.deviceNotifications(deviceId, pageOptions);
          sendJson(res, 200, {
            ok: true,
            device_id: deviceId,
            count: page.rows.length,
            has_more: page.hasMore,
            notifications: page.rows,
          });
        } else if (resource === "usage") {
          const page = await db.deviceUsage(deviceId, pageOptions);
          sendJson(res, 200, {
            ok: true,
            device_id: deviceId,
            count: page.rows.length,
            has_more: page.hasMore,
            usage: page.rows,
          });
        } else if (resource === "calls") {
          const page = await db.deviceCalls(deviceId, pageOptions);
          sendJson(res, 200, {
            ok: true,
            device_id: deviceId,
            count: page.rows.length,
            has_more: page.hasMore,
            calls: page.rows,
          });
        } else if (resource === "context") {
          const page = await db.deviceContext(deviceId, pageOptions);
          sendJson(res, 200, {
            ok: true,
            device_id: deviceId,
            count: page.rows.length,
            has_more: page.hasMore,
            context: page.rows,
          });
        } else if (resource === "contacts") {
          const contacts = await db.deviceContacts(deviceId, limit);
          sendJson(res, 200, {
            ok: true,
            device_id: deviceId,
            count: contacts.length,
            contacts,
          });
        } else {
          const page = await db.devicePhotos(deviceId, pageOptions);
          sendJson(res, 200, {
            ok: true,
            device_id: deviceId,
            count: page.rows.length,
            has_more: page.hasMore,
            photos: page.rows,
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
      const payload = parseIngest(body, clientIpFromRequest(req));
      const result = await db.ingest(payload);
      const received = {
        locations: payload.receivedLocations,
        notifications: payload.receivedNotifications,
        usage: payload.receivedUsage,
        context: payload.receivedContext,
        calls: payload.receivedCalls,
        contacts: payload.receivedContacts,
      };
      const inserted = {
        locations: result.locationsInserted,
        notifications: result.notificationsInserted,
        usage: result.usageInserted,
        context: result.contextInserted,
        calls: result.callsInserted,
        contacts: result.contactsInserted,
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
          usage: received.usage - inserted.usage,
          context: received.context - inserted.context,
          calls: received.calls - inserted.calls,
          contacts: received.contacts - inserted.contacts,
        },
        config: result.config ?? null,
      });
      return;
    }

    sendJson(res, 404, { ok: false, error: "not_found" });
  }
}
