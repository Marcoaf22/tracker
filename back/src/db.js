import { createClient } from "@supabase/supabase-js";

function cleanValue(value) {
  return String(value ?? "")
    .trim()
    .replace(/^["']|["']$/g, "");
}

function inspectKey(key) {
  if (!key) return { kind: "missing", role: null, ref: null };
  if (key.startsWith("sb_secret_")) {
    return { kind: "sb_secret", role: "service_role", ref: null };
  }
  if (key.startsWith("sb_publishable_")) {
    return { kind: "sb_publishable", role: "anon", ref: null };
  }
  if (key.startsWith("eyJ")) {
    try {
      const part = key.split(".")[1] ?? "";
      const payload = JSON.parse(
        Buffer.from(part.replace(/-/g, "+").replace(/_/g, "/"), "base64").toString("utf8")
      );
      return {
        kind: `jwt:${payload.role ?? "unknown"}`,
        role: payload.role ?? null,
        ref: payload.ref ?? null,
      };
    } catch {
      return { kind: "jwt:unreadable", role: null, ref: null };
    }
  }
  return { kind: "other", role: null, ref: null };
}

function resolveConfig(env) {
  const url = cleanValue(env.SUPABASE_URL)
    .replace(/\/rest\/v1\/?$/, "")
    .replace(/\/+$/, "");

  const candidates = [
    ["SUPABASE_SERVICE_ROLE_KEY", env.SUPABASE_SERVICE_ROLE_KEY],
    ["SUPABASE_SECRET_KEY", env.SUPABASE_SECRET_KEY],
    ["SUPABASE_SERVICE_KEY", env.SUPABASE_SERVICE_KEY],
  ];
  const configuredVars = candidates
    .filter(([, value]) => cleanValue(value) !== "")
    .map(([name]) => name);
  const chosen = candidates.find(([, value]) => cleanValue(value) !== "");
  const keySource = chosen ? chosen[0] : null;
  const key = chosen ? cleanValue(chosen[1]) : "";

  let urlInfo = { valid: false, host: null, projectRef: null };
  if (url) {
    try {
      const parsed = new URL(url);
      const projectRef = parsed.host.endsWith(".supabase.co")
        ? parsed.host.slice(0, -".supabase.co".length)
        : null;
      urlInfo = { valid: true, host: parsed.host, projectRef };
    } catch {}
  }

  const keyInfo = inspectKey(key);
  const issues = [];
  if (!url) {
    issues.push("falta SUPABASE_URL");
  } else if (!urlInfo.valid) {
    issues.push("SUPABASE_URL no es una URL valida");
  } else if (!url.startsWith("https://")) {
    issues.push("SUPABASE_URL no usa https");
  } else if (!urlInfo.projectRef) {
    issues.push("SUPABASE_URL no apunta a un host *.supabase.co");
  }
  if (!key) {
    issues.push("falta la key: defini SUPABASE_SERVICE_ROLE_KEY (o SUPABASE_SECRET_KEY)");
  } else if (keyInfo.kind === "sb_publishable" || keyInfo.kind === "jwt:anon") {
    issues.push("la key es publica/anon: necesitas la secret/service_role");
  } else if (keyInfo.kind === "jwt:unreadable") {
    issues.push("la key parece un JWT pero no se puede leer (incompleta o corrupta)");
  } else if (keyInfo.kind === "other") {
    issues.push("la key no tiene formato de Supabase (esperado sb_secret_... o eyJ...)");
  }
  if (
    urlInfo.projectRef &&
    keyInfo.ref &&
    urlInfo.projectRef !== keyInfo.ref
  ) {
    issues.push(
      `la key es de otro proyecto (ref ${keyInfo.ref}) que la URL (ref ${urlInfo.projectRef})`
    );
  }
  if (keySource && keySource !== "SUPABASE_SERVICE_ROLE_KEY") {
    issues.push(`usando ${keySource} como key de Supabase`);
  }

  return {
    url,
    key,
    keySource,
    keyInfo,
    urlInfo,
    configuredVars,
    issues,
  };
}

function dbError(operation, error) {
  const wrapped = new Error(`${operation}: ${error?.message ?? error}`);
  wrapped.operation = operation;
  wrapped.code = error?.code;
  wrapped.details = error?.details;
  wrapped.hint = error?.hint;
  wrapped.cause = error;
  return wrapped;
}

function applyPageFilters(query, { tsColumn = "ts", from = null, to = null, cursor = null } = {}) {
  if (from !== null) query = query.gte(tsColumn, from);
  if (to !== null) query = query.lt(tsColumn, to);
  if (cursor) {
    if (cursor.nullTs) {
      query = query.is(tsColumn, null).lt("id", cursor.id);
    } else {
      const ts = cursor.ts;
      const id = cursor.id;
      const conditions = [`${tsColumn}.lt.${ts}`, `and(${tsColumn}.eq.${ts},id.lt.${id})`];
      if (from === null && to === null) conditions.push(`${tsColumn}.is.null`);
      query = query.or(conditions.join(","));
    }
  }
  return query;
}

export function createDb(env = process.env) {
  const config = resolveConfig(env);
  console.log(
    "supabase config:",
    JSON.stringify({
      url: config.url || "(vacia)",
      urlHost: config.urlInfo.host,
      projectRef: config.urlInfo.projectRef,
      configuredVars: config.configuredVars,
      keySource: config.keySource,
      keyKind: config.keyInfo.kind,
      keyRole: config.keyInfo.role,
      keyProjectRef: config.keyInfo.ref,
      keyLength: config.key.length,
      issues: config.issues,
    })
  );
  if (!config.url || !config.key) {
    throw new Error(
      `Config de Supabase incompleta: ${config.issues.join("; ") || "faltan variables"}`
    );
  }
  for (const issue of config.issues) {
    console.warn("supabase config warning:", issue);
  }

  const client = createClient(config.url, config.key, {
    auth: { persistSession: false, autoRefreshToken: false },
  });

  async function insertDevice(deviceId, deviceName, receivedAt) {
    const { error: createError } = await client.from("devices").upsert(
      {
        device_id: deviceId,
        display_name: deviceName ?? deviceId,
        created_at: receivedAt,
        last_seen_at: receivedAt,
      },
      { onConflict: "device_id", ignoreDuplicates: true }
    );
    if (createError) throw dbError("devices.upsert", createError);

    const update = { last_seen_at: receivedAt };
    if (deviceName) update.display_name = deviceName;
    const { error: updateError } = await client
      .from("devices")
      .update(update)
      .eq("device_id", deviceId);
    if (updateError) throw dbError("devices.update", updateError);
  }

  async function insertRows(table, rows) {
    if (rows.length === 0) return 0;
    const { data, error } = await client
      .from(table)
      .upsert(rows, { onConflict: "device_id,id", ignoreDuplicates: true })
      .select("id");
    if (error) throw dbError(`${table}.upsert`, error);
    return Array.isArray(data) ? data.length : 0;
  }

  const PHOTOS_BUCKET = "photos";
  const SIGNED_URL_TTL_SECONDS = 3600;
  let photosBucketReady = false;

  async function ensurePhotosBucket() {
    if (photosBucketReady) return;
    const { error } = await client.storage.createBucket(PHOTOS_BUCKET, {
      public: false,
    });
    if (error) {
      const msg = String(error.message || "").toLowerCase();
      const status = error.statusCode ?? error.status;
      if (!msg.includes("already exists") && status !== 409) {
        throw dbError("storage.photos.createBucket", error);
      }
    }
    photosBucketReady = true;
  }

  async function fetchPage({ table, select, tsColumn, deviceId, options }) {
    const { limit, from = null, to = null, cursor = null } = options;
    let query = client
      .from(table)
      .select(select)
      .eq("device_id", deviceId);
    query = applyPageFilters(query, { tsColumn, from, to, cursor });
    const { data, error } = await query
      .order(tsColumn, { ascending: false, nullsFirst: false })
      .order("id", { ascending: false })
      .limit(limit + 1);
    if (error) throw dbError(`${table}.select`, error);
    const rows = data ?? [];
    const hasMore = rows.length > limit;
    return { rows: hasMore ? rows.slice(0, limit) : rows, hasMore };
  }

  return {
    async getDeviceConfig(deviceId) {
      const { data, error } = await client
        .from("devices")
        .select(
          "capture_interval_minutes, sync_interval_minutes, photo_interval_minutes, photos_enabled, photo_camera, config_updated_at"
        )
        .eq("device_id", deviceId)
        .maybeSingle();
      if (error) throw dbError("devices.config.select", error);
      if (!data) return null;
      return {
        capture_interval_minutes: data.capture_interval_minutes ?? null,
        sync_interval_minutes: data.sync_interval_minutes ?? null,
        photo_interval_minutes: data.photo_interval_minutes ?? null,
        photos_enabled:
          data.photos_enabled === null || data.photos_enabled === undefined
            ? null
            : Boolean(data.photos_enabled),
        photo_camera: data.photo_camera ?? null,
        config_updated_at: data.config_updated_at ?? null,
      };
    },

    async updateDeviceConfig(deviceId, patch, updatedAt) {
      const { data, error } = await client
        .from("devices")
        .update({
          ...patch,
          config_updated_at: updatedAt,
        })
        .eq("device_id", deviceId)
        .select(
          "capture_interval_minutes, sync_interval_minutes, photo_interval_minutes, photos_enabled, photo_camera, config_updated_at"
        )
        .maybeSingle();
      if (error) throw dbError("devices.config.update", error);
      if (!data) return null;
      return {
        capture_interval_minutes: data.capture_interval_minutes ?? null,
        sync_interval_minutes: data.sync_interval_minutes ?? null,
        photo_interval_minutes: data.photo_interval_minutes ?? null,
        photos_enabled:
          data.photos_enabled === null || data.photos_enabled === undefined
            ? null
            : Boolean(data.photos_enabled),
        photo_camera: data.photo_camera ?? null,
        config_updated_at: data.config_updated_at ?? null,
      };
    },

    async ingest(payload) {
      await insertDevice(payload.device_id, payload.device_name, payload.received_at);
      const locationsInserted = await insertRows("locations", payload.locations);
      const notificationsInserted = await insertRows("notifications", payload.notifications);
      const usageInserted = await insertRows("usage_events", payload.usage ?? []);
      const contextInserted = await insertRows("device_context", payload.context ?? []);
      const callsInserted = await insertRows("call_logs", payload.calls ?? []);
      let contactsInserted = 0;
      if (payload.contactsProvided) {
        contactsInserted = await this.replaceDeviceContacts(
          payload.device_id,
          payload.contactsSnapshotId,
          payload.contacts ?? []
        );
      }
      const config = await this.getDeviceConfig(payload.device_id);
      return {
        locationsInserted,
        notificationsInserted,
        usageInserted,
        contextInserted,
        callsInserted,
        contactsInserted,
        config,
      };
    },

    async replaceDeviceContacts(deviceId, snapshotId, rows) {
      if (rows.length > 0) {
        const { error: upsertError } = await client
          .from("contacts")
          .upsert(rows, { onConflict: "device_id,phone" });
        if (upsertError) throw dbError("contacts.upsert", upsertError);
      }
      const { error: deleteError } = await client
        .from("contacts")
        .delete()
        .eq("device_id", deviceId)
        .neq("snapshot_id", snapshotId);
      if (deleteError) throw dbError("contacts.cleanup", deleteError);
      return rows.length;
    },

    async deviceUsage(deviceId, options) {
      const { rows, hasMore } = await fetchPage({
        table: "usage_events",
        select: "id, ts, type, package_name, app_label, class_name",
        tsColumn: "ts",
        deviceId,
        options,
      });
      return {
        hasMore,
        rows: rows.map((row) => ({
          id: row.id,
          ts: row.ts,
          type: row.type,
          package: row.package_name,
          app_label: row.app_label,
          class_name: row.class_name,
        })),
      };
    },

    async deviceCalls(deviceId, options) {
      const { rows, hasMore } = await fetchPage({
        table: "call_logs",
        select: "id, ts, number, cached_name, type, duration_s",
        tsColumn: "ts",
        deviceId,
        options,
      });
      return { hasMore, rows };
    },

    async deviceContext(deviceId, options) {
      const { rows, hasMore } = await fetchPage({
        table: "device_context",
        select: "id, ts, battery_pct, charging, transport, ssid, bssid, public_ip",
        tsColumn: "ts",
        deviceId,
        options,
      });
      return {
        hasMore,
        rows: rows.map((row) => ({
          id: row.id,
          ts: row.ts,
          battery_pct: row.battery_pct,
          charging: Boolean(row.charging),
          transport: row.transport,
          ssid: row.ssid,
          bssid: row.bssid,
          public_ip: row.public_ip,
        })),
      };
    },

    async deviceContacts(deviceId, limit) {
      const { data, error } = await client
        .from("contacts")
        .select("phone, display_name")
        .eq("device_id", deviceId)
        .order("display_name", { ascending: true, nullsFirst: false })
        .order("phone", { ascending: true })
        .limit(limit);
      if (error) throw dbError("contacts.select", error);
      return (data ?? []).map((row) => ({
        phone: row.phone,
        display_name: row.display_name,
      }));
    },

    async insertPhoto(photo) {
      await insertDevice(photo.device_id, photo.device_name, photo.received_at);
      await ensurePhotosBucket();
      const storagePath = `${photo.device_id}/${photo.id}.jpg`;
      const { error: uploadError } = await client.storage
        .from(PHOTOS_BUCKET)
        .upload(storagePath, photo.bytes, {
          contentType: photo.mime_type || "image/jpeg",
          upsert: true,
        });
      if (uploadError) throw dbError("storage.photos.upload", uploadError);

      const { data, error } = await client
        .from("photos")
        .upsert(
          {
            device_id: photo.device_id,
            id: photo.id,
            ts: photo.ts,
            camera: photo.camera,
            storage_path: storagePath,
            mime_type: photo.mime_type || "image/jpeg",
            width: photo.width,
            height: photo.height,
            size_bytes: photo.bytes.length,
            received_at: photo.received_at,
          },
          { onConflict: "device_id,id", ignoreDuplicates: true }
        )
        .select("id");
      if (error) throw dbError("photos.upsert", error);
      return {
        inserted: Array.isArray(data) && data.length > 0,
        storage_path: storagePath,
      };
    },

    async listDevices() {
      const { data, error } = await client
        .from("devices")
        .select("device_id, display_name, created_at, last_seen_at")
        .order("last_seen_at", { ascending: false })
        .order("device_id", { ascending: true });
      if (error) throw dbError("devices.select", error);

      const devices = [];
      for (const device of data ?? []) {
        const deviceId = device.device_id;
        const [locationsCount, notificationsCount, photosCount, latest] = await Promise.all([
          client
            .from("locations")
            .select("id", { count: "exact", head: true })
            .eq("device_id", deviceId),
          client
            .from("notifications")
            .select("id", { count: "exact", head: true })
            .eq("device_id", deviceId),
          client
            .from("photos")
            .select("id", { count: "exact", head: true })
            .eq("device_id", deviceId),
          client
            .from("locations")
            .select("id, ts, lat, lon, accuracy, altitude, speed, provider")
            .eq("device_id", deviceId)
            .order("ts", { ascending: false, nullsFirst: false })
            .order("id", { ascending: false })
            .limit(1)
            .maybeSingle(),
        ]);
        if (locationsCount.error) throw dbError("locations.count", locationsCount.error);
        if (notificationsCount.error) {
          throw dbError("notifications.count", notificationsCount.error);
        }
        if (photosCount.error) throw dbError("photos.count", photosCount.error);
        if (latest.error) throw dbError("locations.latest", latest.error);

        devices.push({
          device_id: deviceId,
          display_name: device.display_name || deviceId,
          created_at: device.created_at,
          last_seen_at: device.last_seen_at,
          locations: locationsCount.count ?? 0,
          notifications: notificationsCount.count ?? 0,
          photos: photosCount.count ?? 0,
          latest_location: latest.data ?? null,
        });
      }
      return devices;
    },

    async deviceExists(deviceId) {
      const { data, error } = await client
        .from("devices")
        .select("device_id")
        .eq("device_id", deviceId)
        .maybeSingle();
      if (error) throw dbError("devices.select", error);
      return data !== null && data !== undefined;
    },

    async deviceLocations(deviceId, options) {
      return fetchPage({
        table: "locations",
        select: "id, ts, lat, lon, accuracy, altitude, speed, provider",
        tsColumn: "ts",
        deviceId,
        options,
      });
    },

    async deviceNotifications(deviceId, options) {
      const { rows, hasMore } = await fetchPage({
        table: "notifications",
        select:
          'id, "key", package_name, app_label, title, "text", big_text, text_lines, sub_text, category, post_time, logged_at, ongoing, received_at',
        tsColumn: "post_time",
        deviceId,
        options,
      });
      return {
        hasMore,
        rows: rows.map((row) => ({
          id: row.id,
          key: row.key,
          package: row.package_name,
          app_label: row.app_label,
          title: row.title,
          text: row.text,
          big_text: row.big_text,
          text_lines: row.text_lines,
          sub_text: row.sub_text,
          category: row.category,
          post_time: row.post_time,
          logged_at: row.logged_at,
          ongoing: Boolean(row.ongoing),
          received_at: row.received_at,
        })),
      };
    },

    async devicePhotos(deviceId, options) {
      const { rows, hasMore } = await fetchPage({
        table: "photos",
        select:
          "id, ts, camera, storage_path, mime_type, width, height, size_bytes, received_at",
        tsColumn: "ts",
        deviceId,
        options,
      });
      if (rows.length === 0) return { hasMore: false, rows: [] };
      const paths = rows.map((row) => row.storage_path);
      const { data: signed, error: signError } = await client.storage
        .from(PHOTOS_BUCKET)
        .createSignedUrls(paths, SIGNED_URL_TTL_SECONDS);
      if (signError) throw dbError("storage.photos.sign", signError);
      const signedByPath = new Map();
      for (const item of signed ?? []) {
        if (item?.path && item?.signedUrl) signedByPath.set(item.path, item.signedUrl);
      }
      return {
        hasMore,
        rows: rows.map((row) => ({
          id: row.id,
          ts: row.ts,
          camera: row.camera,
          mime_type: row.mime_type,
          width: row.width,
          height: row.height,
          size_bytes: row.size_bytes,
          received_at: row.received_at,
          signed_url: signedByPath.get(row.storage_path) ?? null,
        })),
      };
    },
  };
}
